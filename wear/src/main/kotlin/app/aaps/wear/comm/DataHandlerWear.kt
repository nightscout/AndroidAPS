package app.aaps.wear.comm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.wear.activity.ConfirmationActivity
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventWearDataToMobile
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.wear.R
import app.aaps.wear.complications.BgGraphComplication
import app.aaps.wear.complications.BrCobIobComplication
import app.aaps.wear.complications.BrCobIobComplicationExt1
import app.aaps.wear.complications.BrCobIobComplicationExt2
import app.aaps.wear.complications.BrComplication
import app.aaps.wear.complications.BrIobComplication
import app.aaps.wear.complications.BrTtComplication
import app.aaps.wear.complications.CobDetailedComplication
import app.aaps.wear.complications.CobIconComplication
import app.aaps.wear.complications.CobIobComplication
import app.aaps.wear.complications.CwfAmbientBgComplication
import app.aaps.wear.complications.CwfAmbientStatusComplication
import app.aaps.wear.complications.InsulinNowComplication
import app.aaps.wear.complications.IobDetailedComplication
import app.aaps.wear.complications.IobIconComplication
import app.aaps.wear.complications.LongStatusComplication
import app.aaps.wear.complications.LongStatusFlippedComplication
import app.aaps.wear.complications.OverviewCobComplication
import app.aaps.wear.complications.OverviewIobComplication
import app.aaps.wear.complications.ReservoirComplication
import app.aaps.wear.complications.RunningModeComplication
import app.aaps.wear.complications.SgvComplication
import app.aaps.wear.complications.SgvComplicationExt1
import app.aaps.wear.complications.SgvComplicationExt2
import app.aaps.wear.complications.SgvLargeComplication
import app.aaps.wear.complications.TargetComplication
import app.aaps.wear.complications.UploaderBatteryComplication
import app.aaps.wear.complications.circle.GlucoseCircleAmbientComplication
import app.aaps.wear.complications.circle.GlucoseCircleComplication
import app.aaps.wear.data.ComplicationDataRepository
import app.aaps.wear.alarm.PhoneAlarmWatch
import app.aaps.wear.eatreminder.EatReminderWatch
import app.aaps.wear.events.EventWearSendFailed
import app.aaps.wear.interaction.WatchfaceConfigurationActivity
import app.aaps.wear.interaction.actions.AcceptActivity
import app.aaps.wear.interaction.actions.ContactingMasterActivity
import app.aaps.wear.interaction.actions.ProfilePickerActivity
import app.aaps.wear.interaction.actions.ProfileSwitchActivity
import app.aaps.wear.interaction.actions.offersChoice
import app.aaps.wear.interaction.menus.PreferenceMenuActivity
import app.aaps.wear.interaction.utils.MenuListActivity
import app.aaps.wear.tile.ActionsTileService
import app.aaps.wear.tile.BgGraphTileService
import app.aaps.wear.tile.QuickWizardTileService
import app.aaps.wear.tile.RunningModeTileService
import app.aaps.wear.tile.SceneTileService
import app.aaps.wear.tile.TempTargetTileService
import app.aaps.wear.tile.UserActionTileService
import app.aaps.wear.watchfaces.PushedFace
import app.aaps.wear.watchfaces.WatchFacePushHelper
import app.aaps.wear.watchfaces.utils.WatchfaceViewAdapter.Companion.SelectedWatchFace
import com.google.android.gms.wearable.WearableListenerService
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

@SingleIn(AppScope::class)
@Inject
class DataHandlerWear(
    private val context: Context,
    private val rxBus: RxBus,
    private val sp: SP,
    private val preferences: Preferences,
    private val aapsLogger: AAPSLogger,
    private val complicationDataRepository: ComplicationDataRepository,
    private val watchFacePushHelper: WatchFacePushHelper,
    private val eatReminderWatch: EatReminderWatch,
    private val phoneAlarmWatch: PhoneAlarmWatch
) {

    // Coroutine scope for DataStore operations
    private val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Follows a request of the watch until the phone answers it, see [needsAnswerOfPhone]. A slow answer shows the
     * spinner, and no answer shows an error.
     */
    private val phoneAnswerWait = PhoneAnswerWait(
        scope = dataStoreScope,
        slowAfter = PHONE_ANSWER_SLOW,
        timeout = PHONE_ANSWER_TIMEOUT,
        // The answer of the master has the same slow way back to the watch as the first answer of the phone
        workLimit = PHONE_ANSWER_TIMEOUT,
        // The watch still waits: this spinner must not tell "unknown" before the error of the wait
        onSlow = { ContactingMasterActivity.show(context, PHONE_ANSWER_TIMEOUT + PHONE_SPINNER_MARGIN) },
        onTimeout = {
            aapsLogger.debug(LTag.WEAR, "No answer from the phone in $PHONE_ANSWER_TIMEOUT")
            showWatchError(R.string.phone_no_answer)
        }
    )

    /** Removes the bolus progress notification after the last message of a bolus, and never the one of the next bolus. */
    private val bolusProgressDismissal = BolusProgressDismissal(dataStoreScope, BOLUS_PROGRESS_SHOWN_AFTER_END) {
        NotificationManagerCompat.from(context).cancel(DataLayerListenerServiceWear.BOLUS_PROGRESS_NOTIF_ID)
    }

    init {
        setupBus()
    }

    /**
     * Registers a [handler] for one [EventData] subtype arriving from the phone.
     *
     * Mirrors the per-type subscription shape used across [setupBus] and emits a uniform
     * "<Type> received from <node>" debug line so call sites stay one-liners. Handlers that want
     * extra diagnostics append them via [detail] (e.g. dataset/sgv/scene state). Only the debounced
     * batch streams (heart-rate / steps) keep a bespoke subscription.
     */
    private inline fun <reified T : EventData> onEvent(
        crossinline detail: (T) -> String = { "" },
        crossinline handler: (T) -> Unit
    ) {
        // dataStoreScope is Dispatchers.IO, matching observeOn(aapsSchedulers.io). UNDISPATCHED because
        // these subscribe from setupBus() on a replay-0 bus: a scheduled collector could miss anything
        // sent before it started.
        rxBus.toFlow(T::class)
            .collectResilient(dataStoreScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) { event ->
                aapsLogger.debug(LTag.WEAR, "${T::class.java.simpleName} received from ${event.sourceNodeId}${detail(event)}")
                handler(event)
            }
    }

    /**
     * A reading the watch took from the sensor itself (direct-to-watch). It takes the same way to the
     * faces, complications and tiles as a reading from the phone, and goes nowhere else.
     */
    fun showSensorReadings(reading: EventData.SingleBg) {
        dataStoreScope.launch {
            complicationDataRepository.addSensorReading(reading)
            triggerComplicationUpdates()
            TileService.getUpdater(context).requestUpdate(BgGraphTileService::class.java)
            LocalBroadcastManager.getInstance(context).sendBroadcast(Intent(DataLayerListenerServiceWear.INTENT_NEW_DATA))
        }
    }

    /**
     * Shows the confirm screen or the error screen for [action]. The phone sends the action, or the watch makes
     * one itself when the phone does not answer.
     */
    private fun showConfirmAction(action: EventData.ConfirmAction) {
        // A confirm screen that still waits after its ✓ got its answer with this error. A page that only shows
        // data is no such answer.
        if (action.returnCommand is EventData.Error) AcceptActivity.phoneAnswered()
        // The resolving terminal (master-authored lines, or an error) arrived → dismiss the "contacting master"
        // spinner if one is up (prepare round-trip finished), then show the confirm/error screen.
        ContactingMasterActivity.dismiss()
        context.startActivity(Intent(context, AcceptActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtras(
                Bundle().also { bundle ->
                    bundle.putString(DataLayerListenerServiceWear.KEY_TITLE, action.title)
                    bundle.putString(DataLayerListenerServiceWear.KEY_MESSAGE, action.message)
                    bundle.putString(DataLayerListenerServiceWear.KEY_ACTION_DATA, action.returnCommand?.serialize())
                    if (action.lines.isNotEmpty()) {
                        bundle.putStringArray(DataLayerListenerServiceWear.KEY_LINE_ROLES, action.lines.map { l -> l.role }.toTypedArray())
                        bundle.putStringArray(DataLayerListenerServiceWear.KEY_LINE_TEXTS, action.lines.map { l -> l.text }.toTypedArray())
                    }
                    bundle.putBoolean(DataLayerListenerServiceWear.KEY_IS_ERROR, action.returnCommand is EventData.Error)
                    // The ✓ must NOT flash success — it shows the spinner + waits for the real commit terminal
                    // ([RemoteDelivered] / error). False only when the phone sends no terminal for this action.
                    bundle.putBoolean(DataLayerListenerServiceWear.KEY_DEFER_CONFIRM, action.deferConfirm)
                    action.wizardDetail?.let { d ->
                        bundle.putString(DataLayerListenerServiceWear.KEY_WIZARD_DETAIL, Json.encodeToString(EventData.WizardDetail.serializer(), d))
                    }
                }
            )
        })
    }

    /** Shows an error that the watch found itself, on the screen that shows the errors of the phone. */
    private fun showWatchError(messageRes: Int) = showConfirmAction(
        EventData.ConfirmAction(
            title = context.getString(R.string.error),
            message = context.getString(messageRes),
            returnCommand = EventData.Error(System.currentTimeMillis())
        )
    )

    private fun setupBus() {
        onEvent<EventData.ActionPing> {
            rxBus.send(EventWearToMobile(EventData.ActionPong(System.currentTimeMillis(), Build.VERSION.SDK_INT)))
            // The phone pings when it (re)connects, also after its app restarted and lost what the
            // watch last told it. The syncs in between only report a changed status.
            dataStoreScope.launch { watchFacePushHelper.reportStatus() }
        }
        // A request that the phone must answer starts the wait for that answer. The answers below end it.
        rxBus.toFlow(EventWearToMobile::class)
            .collectResilient(dataStoreScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                if (it.payload.needsAnswerOfPhone()) phoneAnswerWait.start()
            }
        // The message did not leave the watch: the wearer gets the error at once, without the time limit
        rxBus.toFlow(EventWearSendFailed::class)
            .collectResilient(dataStoreScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                val payload = it.payload
                when {
                    // The phone never got the request, so no answer can come late
                    payload.needsAnswerOfPhone() -> if (phoneAnswerWait.answered()) showWatchError(R.string.phone_send_failed_request)
                    // Closes the confirm screen that waits, or the spinner
                    payload.isConfirmOfWearer()  -> showWatchError(R.string.phone_send_failed_confirm)
                }
            }
        onEvent<EventData.ConfirmAction> {
            if (phoneAnswerWait.mayShow(it)) showConfirmAction(it)
            // Late: the watch already told the wearer that the phone did not answer, or it took another
            // confirmation for this request. A second screen with a ✓ could give a second dose.
            else aapsLogger.debug(LTag.WEAR, "Dropped a confirmation that the watch did not wait for: ${it.title}")
        }
        onEvent<EventData.ContactingMaster> {
            // The phone is a client and now asks its master, for a request or for a ✓. The spinner has its own
            // time limit. A message that belongs to neither is late: the wearer already got an error for that
            // request, and a spinner now would stay, because the confirmation that follows is dropped.
            val forRequest = phoneAnswerWait.phoneWorks()
            if (forRequest || AcceptActivity.waitsForPhone()) ContactingMasterActivity.show(context)
            else aapsLogger.debug(LTag.WEAR, "Ignored a late ContactingMaster")
        }
        onEvent<EventData.RemoteDelivered> {
            // A deferred commit was APPLIED on the master → close the confirm screen that waits after its ✓, dismiss
            // the spinner + show the success animation.
            AcceptActivity.phoneAnswered()
            ContactingMasterActivity.dismiss()
            context.startActivity(
                Intent(context, ConfirmationActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(ConfirmationActivity.EXTRA_ANIMATION_TYPE, ConfirmationActivity.SUCCESS_ANIMATION)
                    putExtra(ConfirmationActivity.EXTRA_MESSAGE, context.getString(R.string.wizard_confirmation_sent))
                }
            )
        }
        onEvent<EventData.CancelNotification> {
            (context.getSystemService(WearableListenerService.NOTIFICATION_SERVICE) as NotificationManager).cancel(DataLayerListenerServiceWear.CHANGE_NOTIF_ID)
        }
        onEvent<EventData.AlarmRinging>(detail = { " ${it.title}: ${it.status}" }) { phoneAlarmWatch.show(it) }
        onEvent<EventData.AlarmStopped> { phoneAlarmWatch.clear() }
        onEvent<EventData.OpenLoopRequest> { handleOpenLoopRequest(it) }
        onEvent<EventData.OpenSettings> {
            // The phone's button. With the Custom watch face installed through Watch Face Push it
            // opens the settings of that face: the switches for what the dial shows are there.
            // Else it opens the main settings menu, from which every screen is reachable. A watch
            // that runs a code-based face opens the settings of that face with a long press on it.
            val intent =
                if (watchFacePushHelper.isSupported() && watchFacePushHelper.selectedFace == PushedFace.CWF)
                    Intent(context, WatchfaceConfigurationActivity::class.java)
                        .putExtra(context.getString(R.string.key_selected_watchface), SelectedWatchFace.CUSTOM.ordinal)
                else Intent(context, PreferenceMenuActivity::class.java)
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        onEvent<EventData.ActionProfileSwitchOpenActivity> { event ->
            // New data for the picker that is open. The picker takes it from the bus itself. A second picker here
            // could open on top of the confirmation of the phone.
            if (event.use == EventData.ActionProfileSwitchSendInitialData.Use.REFRESH) return@onEvent
            phoneAnswerWait.answered()
            ContactingMasterActivity.dismiss()
            // With more than one profile the wearer picks the profile first. With one profile, or with an older
            // phone that sends no list, the dialog opens directly for the profile that runs now.
            val intent =
                if (event.offersChoice()) Intent(context, ProfilePickerActivity::class.java)
                    .putExtra(ProfilePickerActivity.EXTRA_DATA, event.serialize())
                    // A picker that a menu opened stays open after a choice, as the other pickers do
                    .putExtra(MenuListActivity.EXTRA_OPENED_FROM_MENU, event.use == EventData.ActionProfileSwitchSendInitialData.Use.OPEN_FROM_MENU)
                    // A picker that the wearer left with the home key stays in its own task. Without this flag
                    // the system shows that one again and drops this intent, with its data and its mark for
                    // "a menu opened it": a picker from the menu then stayed open for the tile too.
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
                else ProfileSwitchActivity.intent(context, event.percentage, event.timeShift, profileName = null)
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        onEvent<EventData.BolusProgress> { handleBolusProgress(it) }
        onEvent<EventData.Status>(detail = { " dataset=${it.dataset} iob=${it.iobSum} cob=${it.cob}" }) {
            // The Cancel button of the temp target tile can be used only while a temp target runs. Only the
            // own dataset counts; the tile cannot cancel a temp target on an external instance.
            if (it.dataset == 0) {
                val tempTargetActive = it.tempTargetDuration >= 0
                if (tempTargetActive != sp.getBoolean(R.string.key_temp_target_active, false)) {
                    sp.putBoolean(R.string.key_temp_target_active, tempTargetActive)
                    TileService.getUpdater(context).requestUpdate(TempTargetTileService::class.java)
                }
                // Whether the running scene set the temp target: the watch then sends its Cancel to the scene
                // picker and not to the phone, see `isOwnedByRunningScene`. No tile shows it.
                if (it.tempTargetFromScene != sp.getBoolean(R.string.key_temp_target_from_scene, false))
                    sp.putBoolean(R.string.key_temp_target_from_scene, it.tempTargetFromScene)
                // The "time to eat" timer: the graph draws its end, the watch rings at it
                if (eatReminderWatch.onStatus(it.eatReminderEndsAt)) TileService.getUpdater(context).requestUpdate(BgGraphTileService::class.java)
            }
            // Store in DataStore - supports all datasets (0, 1, 2)
            dataStoreScope.launch {
                complicationDataRepository.updateStatusData(it)

                // The one complication refresh of a sync, AFTER the DataStore write. Status is the last
                // data message of a resend and SingleBg is only ever sent inside one, so refreshing here
                // covers both; refreshing on SingleBg too rebuilt all 23 complications twice per sync.
                triggerComplicationUpdates()
            }
            LocalBroadcastManager.getInstance(context).sendBroadcast(Intent(DataLayerListenerServiceWear.INTENT_NEW_DATA))
        }
        onEvent<EventData.SingleBg>(detail = { " dataset=${it.dataset} sgv=${it.sgvString} arrow=${it.slopeArrow}" }) {
            // Store in DataStore - supports all datasets (0, 1, 2)
            dataStoreScope.launch {
                complicationDataRepository.updateBgData(it)
                // Complications are refreshed once, on Status (see above); the graph tile draws from
                // the BG data alone, so it refreshes here.
                TileService.getUpdater(context).requestUpdate(BgGraphTileService::class.java)
            }

            LocalBroadcastManager.getInstance(context).sendBroadcast(Intent(DataLayerListenerServiceWear.INTENT_NEW_DATA))
        }
        onEvent<EventData.GraphData> {
            // Store in DataStore
            dataStoreScope.launch {
                complicationDataRepository.updateGraphData(it)
            }
            LocalBroadcastManager.getInstance(context).sendBroadcast(Intent(DataLayerListenerServiceWear.INTENT_NEW_DATA))
        }
        onEvent<EventData.TreatmentData> {
            // Store in DataStore
            dataStoreScope.launch {
                complicationDataRepository.updateTreatmentData(it)
            }
            LocalBroadcastManager.getInstance(context).sendBroadcast(Intent(DataLayerListenerServiceWear.INTENT_NEW_DATA))
        }
        onEvent<EventData.Preferences> {
            if (it.wearControl != preferences.get(BooleanKey.WearControl)) {
                preferences.put(BooleanKey.WearControl, it.wearControl)
                // Every TileBase tile renders the disabled state itself, but only when asked to render.
                // A tile missing here keeps its cached buttons until its own data changes.
                TileService.getUpdater(context).requestUpdate(ActionsTileService::class.java)
                TileService.getUpdater(context).requestUpdate(TempTargetTileService::class.java)
                TileService.getUpdater(context).requestUpdate(QuickWizardTileService::class.java)
                TileService.getUpdater(context).requestUpdate(RunningModeTileService::class.java)
                TileService.getUpdater(context).requestUpdate(SceneTileService::class.java)
                TileService.getUpdater(context).requestUpdate(UserActionTileService::class.java)
            }
            sp.putBoolean(R.string.key_units_mgdl, it.unitsMgdl)
            sp.putInt(R.string.key_bolus_wizard_percentage, it.bolusPercentage)
            sp.putInt(R.string.key_treatments_safety_max_carbs, it.maxCarbs)
            sp.putDouble(R.string.key_treatments_safety_max_bolus, it.maxBolus)
            preferences.put(DoubleKey.OverviewInsulinButtonIncrement1, it.insulinButtonIncrement1)
            preferences.put(DoubleKey.OverviewInsulinButtonIncrement2, it.insulinButtonIncrement2)
            preferences.put(IntKey.OverviewCarbsButtonIncrement1, it.carbsButtonIncrement1)
            preferences.put(IntKey.OverviewCarbsButtonIncrement2, it.carbsButtonIncrement2)
            // Read by the watch's own alarms, see DoNotDisturbRule
            preferences.put(BooleanKey.AlertOverrideDoNotDisturb, it.alertOverrideDnd)
            // The Watch Face Push face the wearer chose on the phone. Stored whatever the watch
            // can do with it, so a watch updated to Wear OS 6 later installs the chosen face on
            // its next start; swapped now when the watch can. Either way the phone is told what
            // the watch has, which is what lets its screen show the choice only where it applies.
            // These preferences come with every sync, so the reply goes out only when the status
            // changed; the phone's ping (connect, app restart) and an install always get one.
            val faceChanged = watchFacePushHelper.selectFace(it.pushedWatchface)
            dataStoreScope.launch {
                if (faceChanged) watchFacePushHelper.installOrUpdate()
                else watchFacePushHelper.reportStatusIfChanged()
            }
        }
        onEvent<EventData.QuickWizard> {
            val serialized = it.serialize()
            if (serialized != sp.getString(R.string.key_quick_wizard_data, "")) {
                sp.putString(R.string.key_quick_wizard_data, serialized)
                TileService.getUpdater(context).requestUpdate(QuickWizardTileService::class.java)
            }
        }
        onEvent<EventData.UserAction> {
            val serialized = it.serialize()
            if (serialized != sp.getString(R.string.key_user_action_data, "")) {
                sp.putString(R.string.key_user_action_data, serialized)
                TileService.getUpdater(context).requestUpdate(UserActionTileService::class.java)
            }
        }
        onEvent<EventData.SceneList> {
            val serialized = it.serialize()
            if (serialized != sp.getString(R.string.key_scene_data, "")) {
                sp.putString(R.string.key_scene_data, serialized)
                TileService.getUpdater(context).requestUpdate(SceneTileService::class.java)
            }
        }
        // Read by the temp target picker when it opens. No tile shows these presets.
        onEvent<EventData.TempTargetPresetList> {
            val serialized = it.serialize()
            if (serialized != sp.getString(R.string.key_temp_target_presets, "")) {
                sp.putString(R.string.key_temp_target_presets, serialized)
                // The temp target tile can show a preset of this list by its name
                TileService.getUpdater(context).requestUpdate(TempTargetTileService::class.java)
            }
        }
        onEvent<EventData.ActiveSceneState>(detail = { " active=${it.active}" }) {
            val serialized = it.serialize()
            if (serialized != sp.getString(R.string.key_active_scene_state, "")) {
                sp.putString(R.string.key_active_scene_state, serialized)
                TileService.getUpdater(context).requestUpdate(SceneTileService::class.java)
            }
        }
        onEvent<EventData.RunningModeList> {
            val serialized = it.serialize()
            if (serialized != sp.getString(R.string.key_running_mode_data, "")) {
                sp.putString(R.string.key_running_mode_data, serialized)
                TileService.getUpdater(context).requestUpdate(RunningModeTileService::class.java)
            }
        }
        onEvent<EventData.ActionSetCustomWatchface> {
            dataStoreScope.launch {
                complicationDataRepository.storeCustomWatchface(it.customWatchfaceData)
                complicationDataRepository.getSimplifiedCustomWatchface()?.let { cwf ->
                    rxBus.send(EventWearDataToMobile(EventData.ActionGetCustomWatchface(EventData.ActionSetCustomWatchface(cwf), false)))
                }
            }
        }
        onEvent<EventData.ActionUpdateCustomWatchface> {
            dataStoreScope.launch {
                complicationDataRepository.updateCustomWatchfaceMetadata(it.customWatchfaceData.metadata)
                complicationDataRepository.getSimplifiedCustomWatchface()?.let { cwf ->
                    rxBus.send(EventWearDataToMobile(EventData.ActionGetCustomWatchface(EventData.ActionSetCustomWatchface(cwf), false)))
                }
            }
        }
        onEvent<EventData.ActionrequestSetDefaultWatchface> {
            dataStoreScope.launch {
                complicationDataRepository.setDefaultWatchface()
                complicationDataRepository.getCustomWatchface()?.let { cwf ->
                    rxBus.send(EventWearDataToMobile(EventData.ActionGetCustomWatchface(EventData.ActionSetCustomWatchface(cwf), false)))
                }
            }
        }
        onEvent<EventData.ActionrequestCustomWatchface>(detail = { " export=${it.exportFile}" }) {
            dataStoreScope.launch {
                complicationDataRepository.getSimplifiedCustomWatchface(it.exportFile)?.let { cwf ->
                    rxBus.send(EventWearDataToMobile(EventData.ActionGetCustomWatchface(EventData.ActionSetCustomWatchface(cwf), it.exportFile)))
                }
            }
        }
    }

    private fun handleBolusProgress(bolusProgress: EventData.BolusProgress) {
        // First of all, before the notification is made and shown: this ends the wait of the bolus before this one,
        // so that wait cannot remove the notification of this bolus. The last message of a bolus (100 %) starts the wait.
        val startsBolus = bolusProgressDismissal.onMessage(last = bolusProgress.percent == 100)
        // The vibration comes from the channel (see createBolusProgressChannels)
        val vibrate = sp.getBoolean("vibrateOnBolus", true)

        createBolusProgressChannels()
        val cancelIntent = Intent(context, DataLayerListenerServiceWear::class.java)
        cancelIntent.action = DataLayerListenerServiceWear.INTENT_CANCEL_BOLUS
        val cancelPendingIntent = PendingIntent.getService(context, 0, cancelIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notificationBuilder: NotificationCompat.Builder =
            NotificationCompat.Builder(
                context,
                if (vibrate) DataLayerListenerServiceWear.AAPS_NOTIFY_CHANNEL_ID_BOLUS_PROGRESS else DataLayerListenerServiceWear.AAPS_NOTIFY_CHANNEL_ID_BOLUS_PROGRESS_SILENT
            )
                .setSmallIcon(R.drawable.ic_icon)
                .setContentTitle(context.getString(R.string.bolus_progress))
                .setContentText("${bolusProgress.percent}% - ${bolusProgress.status}")
                .setSubText(context.getString(R.string.press_to_cancel))
                .setContentIntent(cancelPendingIntent)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                // One alert for each bolus. The first message of a bolus alerts also when the notification of the
                // bolus before it is still there.
                .setOnlyAlertOnce(!startsBolus)
                .addAction(R.drawable.ic_cancel, context.getString(R.string.cancel_bolus), cancelPendingIntent)
        val notificationManager = NotificationManagerCompat.from(context)
        notificationManager.notify(DataLayerListenerServiceWear.BOLUS_PROGRESS_NOTIF_ID, notificationBuilder.build())
        notificationManager.cancel(DataLayerListenerServiceWear.CONFIRM_NOTIF_ID) // multiple watch setup
    }

    private fun createBolusProgressChannels() {
        createNotificationChannel(
            longArrayOf(0, 50, 1000),
            DataLayerListenerServiceWear.AAPS_NOTIFY_CHANNEL_ID_BOLUS_PROGRESS,
            context.getString(R.string.bolus_progress_channel_name),
            context.getString(R.string.bolus_progress_channel_description),
            NotificationManager.IMPORTANCE_HIGH
        )
        createNotificationChannel(
            longArrayOf(0),
            DataLayerListenerServiceWear.AAPS_NOTIFY_CHANNEL_ID_BOLUS_PROGRESS_SILENT,
            context.getString(R.string.bolus_progress_silent_channel_name),
            context.getString(R.string.bolus_progress_silent_channel_description),
            NotificationManager.IMPORTANCE_LOW
        )
    }

    private fun createNotificationChannel(vibratePattern: LongArray, channelID: String, name: CharSequence, description: String, importance: Int) {
        val channel = NotificationChannel(channelID, name, importance)
        channel.description = description
        channel.enableVibration(true)
        channel.vibrationPattern = vibratePattern

        // Register the channel with the system; you can't change the importance
        // or other notification behaviors after this
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    private fun handleOpenLoopRequest(command: EventData.OpenLoopRequest) {
        // The vibration pattern must be on the channel: a pattern set on the notification is ignored. The
        // old channel had the default pattern, and an app cannot change an existing channel, so this one
        // has a new id (#5217).
        context.getSystemService(NotificationManager::class.java)
            .deleteNotificationChannel(DataLayerListenerServiceWear.AAPS_NOTIFY_CHANNEL_ID_OPEN_LOOP_OLD)
        createNotificationChannel(
            longArrayOf(1000, 1000, 1000, 1000, 1000),
            DataLayerListenerServiceWear.AAPS_NOTIFY_CHANNEL_ID_OPEN_LOOP,
            context.getString(R.string.open_loop_channel_name),
            context.getString(R.string.open_loop_channel_description),
            NotificationManager.IMPORTANCE_HIGH
        )
        var builder = NotificationCompat.Builder(context, DataLayerListenerServiceWear.AAPS_NOTIFY_CHANNEL_ID_OPEN_LOOP)
            .setSmallIcon(R.drawable.notif_icon)
            .setContentTitle(command.title)
            .setContentText(command.message)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        // Creates an explicit intent for an Activity in your app
        val intent = Intent(context, AcceptActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtras(Bundle().also { bundle ->
                bundle.putString(DataLayerListenerServiceWear.KEY_TITLE, command.title)
                bundle.putString(DataLayerListenerServiceWear.KEY_MESSAGE, command.message)
                bundle.putString(DataLayerListenerServiceWear.KEY_ACTION_DATA, command.returnCommand?.serialize())
            })
        }
        val resultPendingIntent = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        builder = builder.setContentIntent(resultPendingIntent)
        val mNotificationManager = context.getSystemService(WearableListenerService.NOTIFICATION_SERVICE) as NotificationManager
        // mId allows you to update the notification later on.
        mNotificationManager.notify(DataLayerListenerServiceWear.CHANGE_NOTIF_ID, builder.build())
    }

    /**
     * Trigger all modern complications to update when new data arrives
     * This ensures complications show fresh data immediately instead of waiting for UPDATE_PERIOD
     *
     * TODO: Migrate to androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
     *       when the full complications migration from old support library to modern AndroidX happens
     */
    private fun triggerComplicationUpdates() {
        val modernComplications = listOf(
            // SGV complications (show glucose values)
            SgvComplication::class.java,
            SgvComplicationExt1::class.java,
            SgvComplicationExt2::class.java,
            SgvLargeComplication::class.java,
            // BG graph image complication (for WFF watchfaces on watches without CWF support)
            BgGraphComplication::class.java,
            // Ambient readouts of the pushed Watch Face Format face. Without these they refresh
            // only on their own 300 second period, and the ambient glucose was seen 4 minutes
            // behind the value drawn in the face itself.
            CwfAmbientBgComplication::class.java,
            CwfAmbientStatusComplication::class.java,
            // Overview face: the BG circle picture, its ambient reading and insulin now
            GlucoseCircleComplication::class.java,
            GlucoseCircleAmbientComplication::class.java,
            InsulinNowComplication::class.java,
            OverviewIobComplication::class.java,
            OverviewCobComplication::class.java,
            // Long status complications (show detailed glucose + status info)
            LongStatusComplication::class.java,
            LongStatusFlippedComplication::class.java,
            // IOB complications
            IobIconComplication::class.java,
            IobDetailedComplication::class.java,
            // COB complications
            CobIconComplication::class.java,
            CobDetailedComplication::class.java,
            CobIobComplication::class.java,
            // Basal rate complications
            BrComplication::class.java,
            BrIobComplication::class.java,
            BrTtComplication::class.java,
            TargetComplication::class.java,
            BrCobIobComplication::class.java,
            BrCobIobComplicationExt1::class.java,
            BrCobIobComplicationExt2::class.java,
            // Battery complication
            UploaderBatteryComplication::class.java,
            ReservoirComplication::class.java,
            // Running mode complication
            RunningModeComplication::class.java
            // Note: WallpaperComplication is abstract, subclasses will auto-update
        )

        for (complicationClass in modernComplications) {
            try {
                val componentName = ComponentName(context, complicationClass)

                val requester = ComplicationDataSourceUpdateRequester.create(context, componentName)
                requester.requestUpdateAll()
            } catch (e: Exception) {
                aapsLogger.error(LTag.WEAR, "Failed to trigger complication update: ${complicationClass.simpleName}", e)
            }
        }
    }
}
