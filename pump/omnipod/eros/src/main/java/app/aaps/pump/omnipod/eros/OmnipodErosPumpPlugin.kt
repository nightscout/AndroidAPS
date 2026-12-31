package app.aaps.pump.omnipod.eros

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.text.TextUtils
import app.aaps.core.data.model.BS
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.time.T.Companion.msecs
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.OwnDatabasePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.OmnipodEros
import app.aaps.core.interfaces.pump.PatchPump
import app.aaps.core.interfaces.pump.PendingPatchChange
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpPluginBase
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpSync.PumpState
import app.aaps.core.interfaces.pump.PumpSync.TemporaryBasalType
import app.aaps.core.interfaces.pump.actions.CustomActionType
import app.aaps.core.interfaces.pump.defs.determineCorrectBasalSize
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventAppExit
import app.aaps.core.interfaces.rx.events.EventAppInitialized
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.rx.events.EventSWRLStatus
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.Round.isSame
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.icons.IcPluginOmnipod
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.utils.DateTimeUtil.getTimeInFutureFromMinutes
import app.aaps.pump.common.defs.TempBasalPair
import app.aaps.pump.common.events.EventRileyLinkDeviceStatusChange
import app.aaps.pump.common.hw.rileylink.RileyLinkUtil
import app.aaps.pump.common.hw.rileylink.defs.RileyLinkPumpDevice
import app.aaps.pump.common.hw.rileylink.defs.RileyLinkPumpInfo
import app.aaps.pump.common.hw.rileylink.keys.RileyLinkLongKey
import app.aaps.pump.common.hw.rileylink.keys.RileylinkBooleanPreferenceKey
import app.aaps.pump.common.hw.rileylink.service.RileyLinkServiceData
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.keys.OmnipodBooleanPreferenceKey
import app.aaps.pump.omnipod.common.keys.OmnipodIntPreferenceKey
import app.aaps.pump.omnipod.common.queue.command.CommandDeactivatePod
import app.aaps.pump.omnipod.common.queue.command.CommandHandleTimeChange
import app.aaps.pump.omnipod.common.queue.command.CommandPlayTestBeep
import app.aaps.pump.omnipod.common.queue.command.CommandResumeDelivery
import app.aaps.pump.omnipod.common.queue.command.CommandSilenceAlerts
import app.aaps.pump.omnipod.common.queue.command.CommandSuspendDelivery
import app.aaps.pump.omnipod.common.queue.command.CommandUpdateAlertConfiguration
import app.aaps.pump.omnipod.eros.data.RLHistoryItemOmnipod
import app.aaps.pump.omnipod.eros.driver.communication.action.service.ExpirationReminderBuilder
import app.aaps.pump.omnipod.eros.driver.communication.message.response.podinfo.PodInfoRecentPulseLog
import app.aaps.pump.omnipod.eros.driver.definition.ActivationProgress
import app.aaps.pump.omnipod.eros.driver.definition.BeepConfigType
import app.aaps.pump.omnipod.eros.driver.definition.OmnipodConstants
import app.aaps.pump.omnipod.eros.driver.manager.ErosPodStateManager
import app.aaps.pump.omnipod.eros.driver.util.TimeUtil
import app.aaps.pump.omnipod.eros.event.EventOmnipodErosActiveAlertsChanged
import app.aaps.pump.omnipod.eros.event.EventOmnipodErosFaultEventChanged
import app.aaps.pump.omnipod.eros.event.EventOmnipodErosPumpValuesChanged
import app.aaps.pump.omnipod.eros.event.EventOmnipodErosTbrChanged
import app.aaps.pump.omnipod.eros.event.EventOmnipodErosUncertainTbrRecovered
import app.aaps.pump.omnipod.eros.extensions.fromJsonString
import app.aaps.pump.omnipod.eros.history.database.ErosHistoryDatabase
import app.aaps.pump.omnipod.eros.keys.ErosBooleanPreferenceKey
import app.aaps.pump.omnipod.eros.keys.ErosLongNonPreferenceKey
import app.aaps.pump.omnipod.eros.keys.ErosStringNonPreferenceKey
import app.aaps.pump.omnipod.eros.manager.AapsOmnipodErosManager
import app.aaps.pump.omnipod.eros.queue.command.CommandGetPodStatus
import app.aaps.pump.omnipod.eros.queue.command.CommandReadPulseLog
import app.aaps.pump.omnipod.eros.rileylink.service.RileyLinkOmnipodService
import app.aaps.pump.omnipod.eros.ui.compose.OmnipodErosComposeContent
import app.aaps.pump.omnipod.eros.util.AapsOmnipodUtil
import app.aaps.pump.omnipod.eros.util.OmnipodAlertUtil
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.joda.time.DateTime
import org.joda.time.Duration
import org.joda.time.Instant
import java.util.Optional
import java.util.function.Supplier
import kotlin.math.roundToInt
import dev.zacsweers.metro.IntKey as MetroIntKey

/** The name of this driver in the user log. */
internal val OmnipodErosLogSource = DriverLogSource("OmnipodEros")

/**
 * Created by andy on 23.04.18.
 *
 * @author Andy Rozman (andy.rozman@gmail.com)
 */
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@PumpDriver
@MetroIntKey(1070)
@SingleIn(AppScope::class)
@Inject
class OmnipodErosPumpPlugin(
    aapsLogger: AAPSLogger,
    override val rh: ResourceHelper,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val rxBus: RxBus,
    private val context: Context,
    private val podStateManager: ErosPodStateManager,
    private val aapsOmnipodErosManager: AapsOmnipodErosManager,
    private val fabricPrivacy: FabricPrivacy,
    private val rileyLinkServiceData: RileyLinkServiceData,
    private val aapsOmnipodUtil: AapsOmnipodUtil,
    private val rileyLinkUtil: RileyLinkUtil,
    private val omnipodAlertUtil: OmnipodAlertUtil,
    private val pumpSync: PumpSync,
    private val uiInteraction: UiInteraction,
    notificationManager: NotificationManager,
    private val erosHistoryDatabase: ErosHistoryDatabase,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val protectionCheck: ProtectionCheck,
    private val blePreCheck: BlePreCheck
) : PumpPluginBase(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .composeContent { plugin ->
            OmnipodErosComposeContent(
                pluginName = rh.gs(R.string.omnipod_eros_name),
                protectionCheck = protectionCheck,
                blePreCheck = blePreCheck,
                pendingPatchChange = (plugin as OmnipodErosPumpPlugin).pendingPatchChange
            )
        }
        .icon(IcPluginOmnipod)
        .pluginName(TextRef.AndroidRes(R.string.omnipod_eros_name))
        .description(TextRef.AndroidRes(R.string.omnipod_eros_pump_description)),
    ownPreferences = ErosBooleanPreferenceKey.entries + ErosLongNonPreferenceKey.entries + ErosStringNonPreferenceKey.entries,
    aapsLogger, rh, preferences, commandQueue, notificationManager
), Pump, RileyLinkPumpDevice, OmnipodEros, OwnDatabasePlugin, PatchPump {

    override val logSources: List<LogSource> = listOf(OmnipodErosLogSource)

    internal val pendingPatchChange = PendingPatchChange()

    override fun requestPatchChange() = pendingPatchChange.request()

    private var scope: CoroutineScope? = null
    private val displayConnectionMessages = false
    private val statusChecker: Runnable

    // variables for handling statuses and history
    private var firstRun = true
    private var hasTimeDateOrTimeZoneChanged = false
    private var lastTimeDateOrTimeZoneUpdate: Instant = Instant.ofEpochSecond(0L)
    private var rileyLinkOmnipodService: RileyLinkOmnipodService? = null
    private var busy = false
    private var timeChangeRetries = 0
    private var nextPodWarningCheck: Long = 0

    // Required by RileyLinkPumpDevice interface.
    // Kind of redundant because we also store last successful and last failed communication in PodStateManager
    /**
     * Get the last communication time with the Pod. In the current implementation, this
     * doesn't have to mean that a command was successfully executed as the Pod could also return an ErrorResponse or PodFaultEvent
     * For getting the last time a command was successfully executed, use PodStateManager.getLastSuccessfulCommunication
     */

    override var lastConnectionTimeMillis: Long = 0
    private val loopHandler = Handler(HandlerThread(this::class.simpleName + "Handler").also { it.start() }.looper)

    private var serviceConnection: ServiceConnection? = null

    private val pumpType = PumpType.OMNIPOD_EROS
    override val pumpDescription = PumpDescription().fillFor(pumpType)

    init {

        this.serviceConnection
        statusChecker = object : Runnable {
            override fun run() {
                if (commandQueue.size() == 0) {
                    if (podStateManager.isPodRunning && !podStateManager.isSuspended) aapsOmnipodErosManager.cancelSuspendedFakeTbrIfExists()
                    else aapsOmnipodErosManager.createSuspendedFakeTbrIfNotExists()

                    if (this@OmnipodErosPumpPlugin.hasTimeDateOrTimeZoneChanged) pluginScope.launch { commandQueue.customCommand(CommandHandleTimeChange(false)) }
                    if (!this@OmnipodErosPumpPlugin.verifyPodAlertConfiguration()) pluginScope.launch { commandQueue.customCommand(CommandUpdateAlertConfiguration()) }
                    if (aapsOmnipodErosManager.isAutomaticallyAcknowledgeAlertsEnabled && podStateManager.isPodActivationCompleted &&
                        !podStateManager.isPodDead && podStateManager.activeAlerts.size() > 0 && !commandQueue.isCustomCommandInQueue(CommandSilenceAlerts::class)
                    ) queueAcknowledgeAlertsCommand()
                } else
                    aapsLogger.debug(LTag.PUMP, "Skipping Pod status check because command queue is not empty")
                updatePodWarningNotifications()
                loopHandler.postDelayed(this, STATUS_CHECK_INTERVAL_MILLIS)
            }
        }
    }

    override suspend fun onStart() {
        super.onStart()

        serviceConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                aapsLogger.debug(LTag.PUMP, "RileyLinkOmnipodService is connected")
                val mLocalBinder = service as RileyLinkOmnipodService.LocalBinder
                rileyLinkOmnipodService = mLocalBinder.serviceInstance
                rileyLinkOmnipodService?.let { rileyLinkOmnipodService ->
                    rileyLinkOmnipodService.verifyConfiguration()
                    Thread {
                        for (@Suppress("unused") i in 0..19) {
                            SystemClock.sleep(5000)

                            aapsLogger.debug(LTag.PUMP, "Starting Omnipod-RileyLink service")
                            if (rileyLinkOmnipodService.setNotInPreInit()) break
                        }
                    }.start()
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                aapsLogger.debug(LTag.PUMP, "RileyLinkOmnipodService is disconnected")
                rileyLinkOmnipodService = null
            }
        }

        loopHandler.postDelayed(statusChecker, STATUS_CHECK_INTERVAL_MILLIS)

        // We can't do this in PodStateManager itself, because JodaTimeAndroid.init() hasn't been called yet
        // When PodStateManager is created, which causes an IllegalArgumentException for DateTimeZones not being recognized
        podStateManager.loadPodState()

        lastConnectionTimeMillis = preferences.get(RileyLinkLongKey.LastGoodDeviceCommunicationTime)

        val intent = Intent(context, RileyLinkOmnipodService::class.java)
        serviceConnection?.let { context.bindService(intent, it, Context.BIND_AUTO_CREATE) }

        // Same scope as the preference observers below: IO, like the io scheduler used before, and
        // cancelled in onStop like the CompositeDisposable was cleared. UNDISPATCHED because RxBus
        // has no replay, so a scheduled collector could miss an event sent before it starts.
        val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = newScope
        rxBus.toFlow(EventAppExit::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { serviceConnection?.let { context.unbindService(it) } }
        rxBus.toFlow(EventOmnipodErosTbrChanged::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { handleCancelledTbr() }
        rxBus.toFlow(EventOmnipodErosUncertainTbrRecovered::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { handleUncertainTbrRecovery() }
        rxBus.toFlow(EventOmnipodErosActiveAlertsChanged::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { handleActivePodAlerts() }
        rxBus.toFlow(EventOmnipodErosFaultEventChanged::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { handlePodFaultEvent() }
        // Pass only to setup wizard
        rxBus.toFlow(EventRileyLinkDeviceStatusChange::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { event ->
                rxBus.send(EventSWRLStatus(rh.gs(event.getStatus())))
            }
        merge(
            preferences.observe(OmnipodBooleanPreferenceKey.BasalBeepsEnabled).drop(1).map {},
            preferences.observe(OmnipodBooleanPreferenceKey.BolusBeepsEnabled).drop(1).map {},
            preferences.observe(OmnipodBooleanPreferenceKey.TbrBeepsEnabled).drop(1).map {},
            preferences.observe(OmnipodBooleanPreferenceKey.SmbBeepsEnabled).drop(1).map {},
            preferences.observe(ErosBooleanPreferenceKey.ShowSuspendDeliveryButton).drop(1).map {},
            preferences.observe(ErosBooleanPreferenceKey.ShowPulseLogButton).drop(1).map {},
            preferences.observe(ErosBooleanPreferenceKey.ShowRileyLinkStatsButton).drop(1).map {},
            preferences.observe(RileylinkBooleanPreferenceKey.ShowReportedBatteryLevel).drop(1).map {},
            preferences.observe(ErosBooleanPreferenceKey.BatteryChangeLogging).drop(1).map {},
            preferences.observe(ErosBooleanPreferenceKey.TimeChangeEnabled).drop(1).map {},
            preferences.observe(ErosBooleanPreferenceKey.SoundUncertainBolusNotification).drop(1).map {},
            preferences.observe(ErosBooleanPreferenceKey.SoundUncertainSmbNotification).drop(1).map {},
            preferences.observe(ErosBooleanPreferenceKey.SoundUncertainTbrNotification).drop(1).map {},
            preferences.observe(ErosBooleanPreferenceKey.AutomaticallyAcknowledgeAlerts).drop(1).map {},
        ).collectResilient(newScope, aapsLogger, LTag.PUMP) { aapsOmnipodErosManager.reloadSettings() }
        merge(
            preferences.observe(OmnipodBooleanPreferenceKey.ExpirationReminder).drop(1).map {},
            preferences.observe(OmnipodIntPreferenceKey.ExpirationAlarmHours).drop(1).map {},
            preferences.observe(OmnipodBooleanPreferenceKey.LowReservoirAlert).drop(1).map {},
            preferences.observe(OmnipodIntPreferenceKey.LowReservoirAlertUnits).drop(1).map {},
        ).collectResilient(newScope, aapsLogger, LTag.PUMP) {
            if (!verifyPodAlertConfiguration()) {
                commandQueue.customCommand(CommandUpdateAlertConfiguration())
            }
        }
        rxBus.toFlow(EventAppInitialized::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) {
                // See if a bolus was active before the app previously exited
                // If so, add it to history
                // Needs to be done after EventAppInitialized because otherwise, TreatmentsPlugin.onStart() hasn't been called yet
                // so it didn't initialize a TreatmentService yet, resulting in a NullPointerException
                if (preferences.getIfExists(ErosStringNonPreferenceKey.ActiveBolus) != null) {
                    val activeBolusString = preferences.get(ErosStringNonPreferenceKey.ActiveBolus)
                    aapsLogger.warn(LTag.PUMP, "Found active bolus in preferences: {}. Adding Treatment.", activeBolusString)
                    try {
                        aapsOmnipodErosManager.addBolusToHistory(DetailedBolusInfo().fromJsonString(activeBolusString))
                    } catch (ex: Exception) {
                        aapsLogger.error(LTag.PUMP, "Failed to add active bolus to history", ex)
                    }
                    preferences.remove(ErosStringNonPreferenceKey.ActiveBolus)
                }
            }
    }

    override fun isRileyLinkReady(): Boolean = rileyLinkServiceData.rileyLinkServiceState.isReady()

    private fun handleCancelledTbr() {
        val tbr = runBlocking { pumpSync.expectedPumpState() }.temporaryBasal
        if (!podStateManager.isTempBasalRunning && tbr != null && !aapsOmnipodErosManager.hasSuspendedFakeTbr()) {
            aapsOmnipodErosManager.reportCancelledTbr()
        }
    }

    private fun handleUncertainTbrRecovery() {
        val tempBasal = runBlocking { pumpSync.expectedPumpState() }.temporaryBasal

        if (podStateManager.isTempBasalRunning && tempBasal == null) {
            if (podStateManager.hasTempBasal()) {
                aapsLogger.warn(LTag.PUMP, "Registering TBR that AAPS was unaware of")
                val pumpId = aapsOmnipodErosManager.addTbrSuccessToHistory(
                    podStateManager.tempBasalStartTime.millis,
                    TempBasalPair(podStateManager.tempBasalAmount, false, podStateManager.tempBasalDuration.standardMinutes.toInt())
                )

                runBlocking {
                    pumpSync.syncTemporaryBasalWithPumpId(
                        podStateManager.tempBasalStartTime.millis,
                        PumpRate(podStateManager.tempBasalAmount),
                        podStateManager.tempBasalDuration.millis,
                        true,
                        TemporaryBasalType.NORMAL,
                        pumpId,
                        PumpType.OMNIPOD_EROS,
                        serialNumber()
                    )
                }
            } else {
                // Not sure what's going on. Notify the user
                aapsLogger.error(LTag.PUMP, "Unknown TBR in both Pod state and AAPS")
                notificationManager.post(NotificationId.OMNIPOD_UNKNOWN_TBR, TextRef.AndroidRes(R.string.omnipod_eros_error_tbr_running_but_aaps_not_aware), sound = AlarmSound.BOLUS_ERROR)
            }
        } else if (!podStateManager.isTempBasalRunning && tempBasal != null) {
            aapsLogger.warn(LTag.PUMP, "Removing AAPS TBR that actually hadn't succeeded")
            runBlocking { pumpSync.invalidateTemporaryBasal(tempBasal.id, OmnipodErosLogSource, tempBasal.timestamp) }
        }

        notificationManager.dismiss(NotificationId.OMNIPOD_TBR_ALERTS)
    }

    private fun handleActivePodAlerts() {
        if (podStateManager.isPodActivationCompleted && !podStateManager.isPodDead) {
            val activeAlerts = podStateManager.activeAlerts
            if (activeAlerts.size() > 0) {
                val alerts = TextUtils.join(", ", aapsOmnipodUtil.getTranslatedActiveAlerts(podStateManager))
                val notificationText = rh.gq(R.plurals.omnipod_eros_pod_alerts, activeAlerts.size(), alerts)
                notificationManager.post(NotificationId.OMNIPOD_POD_ALERTS, notificationText)
                runBlocking { pumpSync.insertAnnouncement(notificationText, null, PumpType.OMNIPOD_EROS, serialNumber()) }

                if (aapsOmnipodErosManager.isAutomaticallyAcknowledgeAlertsEnabled && !commandQueue.isCustomCommandInQueue(CommandSilenceAlerts::class)) {
                    queueAcknowledgeAlertsCommand()
                }
            }
        }
    }

    private fun handlePodFaultEvent() {
        if (podStateManager.isPodFaulted) {
            val notificationText = rh.gs(app.aaps.pump.omnipod.common.R.string.omnipod_common_pod_status_pod_fault_description, podStateManager.faultEventCode.value, podStateManager.faultEventCode.name)
            runBlocking { pumpSync.insertAnnouncement(notificationText, null, PumpType.OMNIPOD_EROS, serialNumber()) }
        }
    }

    override suspend fun onStop() {
        super.onStop()
        aapsLogger.debug(LTag.PUMP, "OmnipodPumpPlugin.onStop()")
        scope?.cancel()
        scope = null
        // statusChecker re-posts itself every STATUS_CHECK_INTERVAL_MILLIS, so without this the chain
        // kept running after the plugin stopped - reading pod status and touching the service this same
        // method has just unbound. The looper is deliberately NOT quit: loopHandler is created once with
        // the plugin, so a later onStart posts to this same handler and a dead looper would swallow it.
        loopHandler.removeCallbacksAndMessages(null)
        serviceConnection?.let { context.unbindService(it) }
        serviceConnection = null
        // onServiceDisconnected is not called after unbindService, so drop the reference here.
        // Otherwise the destroyed service stays alive after a pump switch or config change.
        rileyLinkOmnipodService = null
    }

    private fun queueAcknowledgeAlertsCommand() {
        pluginScope.launch {
            val result = commandQueue.customCommand(CommandSilenceAlerts())
            aapsLogger.debug(LTag.PUMP, "Acknowledge alerts result: {} ({})", result.success, result.comment)
        }
    }

    private fun updatePodWarningNotifications() {
        if (System.currentTimeMillis() > this.nextPodWarningCheck) {
            if (!podStateManager.isPodRunning) {
                notificationManager.post(NotificationId.OMNIPOD_POD_NOT_ATTACHED, TextRef.AndroidRes(R.string.omnipod_eros_error_pod_not_attached))
            } else {
                notificationManager.dismiss(NotificationId.OMNIPOD_POD_NOT_ATTACHED)

                if (podStateManager.isSuspended) {
                    notificationManager.post(NotificationId.OMNIPOD_POD_SUSPENDED, TextRef.AndroidRes(R.string.omnipod_eros_error_pod_suspended))
                } else {
                    notificationManager.dismiss(NotificationId.OMNIPOD_POD_SUSPENDED)

                    if (podStateManager.timeDeviatesMoreThan(OmnipodConstants.TIME_DEVIATION_THRESHOLD)) {
                        notificationManager.post(NotificationId.OMNIPOD_TIME_OUT_OF_SYNC, TextRef.AndroidRes(R.string.omnipod_eros_error_time_out_of_sync))
                    } else {
                        notificationManager.dismiss(NotificationId.OMNIPOD_TIME_OUT_OF_SYNC)
                    }
                }
            }

            this.nextPodWarningCheck = getTimeInFutureFromMinutes(15)
        }
    }

    override fun isInitialized(): Boolean = isConnected() && podStateManager.isPodActivationCompleted
    override fun isConnected(): Boolean = rileyLinkOmnipodService?.isInitialized == true
    override fun isConnecting(): Boolean = rileyLinkOmnipodService?.isInitialized != true

    override fun isHandshakeInProgress(): Boolean {
        if (displayConnectionMessages) {
            aapsLogger.debug(LTag.PUMP, "isHandshakeInProgress [OmnipodPumpPlugin] - default (empty) implementation.")
        }
        return false
    }

    override fun isBusy(): Boolean {
        val progress = podStateManager.getActivationProgress()
        return busy || rileyLinkOmnipodService == null ||
            (progress != ActivationProgress.NONE && !progress.isCompleted())
    }

    override fun setBusy(busy: Boolean) {
        this.busy = busy
    }

    override fun isSuspended(): Boolean = !podStateManager.isPodRunning || podStateManager.isSuspended

    override fun triggerPumpConfigurationChangedEvent() {
        rxBus.send(EventRileyLinkDeviceStatusChange())
    }

    override val rileyLinkService: RileyLinkOmnipodService? get() = rileyLinkOmnipodService

    override val pumpInfo: RileyLinkPumpInfo
        get() =
            RileyLinkPumpInfo(rh.gs(R.string.omnipod_eros_frequency), "Eros", if (podStateManager.isPodInitialized) podStateManager.address.toString() else "-")

    // Required by RileyLinkPumpDevice interface.
    // Kind of redundant because we also store last successful and last failed communication in PodStateManager
    /**
     * Set the last communication time with the Pod to now. In the current implementation, this
     * doesn't have to mean that a command was successfully executed as the Pod could also return an ErrorResponse or PodFaultEvent
     * For setting the last time a command was successfully executed, use PodStateManager.setLastSuccessfulCommunication
     */
    override fun setLastCommunicationToNow() {
        lastConnectionTimeMillis = System.currentTimeMillis()
    }

    /**
     * We don't do periodical status requests because that could drain the Pod's battery
     * The only actual status requests we send to the Pod here are on startup (in [initializeAfterRileyLinkConnection()][.initializeAfterRileyLinkConnection]),
     * When explicitly requested through SMS commands
     * And when the basal and/or temp basal status is uncertain
     * When the user explicitly requested it by clicking the Refresh button on the Omnipod tab (which is executed through [.executeCustomCommand])
     */
    override suspend fun getPumpStatus(reason: String) {
        if (firstRun) {
            initializeAfterRileyLinkConnection()
            firstRun = false
        } else {
            if ("SMS" == reason) {
                aapsLogger.info(LTag.PUMP, "Acknowledged AAPS getPumpStatus request it was requested through an SMS")
                getPodStatus()
            } else if (podStateManager.isPodRunning && (!podStateManager.isBasalCertain() || !podStateManager.isTempBasalCertain())) {
                aapsLogger.info(LTag.PUMP, "Acknowledged AAPS getPumpStatus request because basal and/or temp basal is uncertain")
                getPodStatus()
            }
        }
    }

    private fun getPodStatus(): PumpEnactResult {
        return executeCommand(OmnipodCommandType.GET_POD_STATUS) { aapsOmnipodErosManager.getPodStatus() }!!
    }

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        // No pod yet — deferred, not a genuine error; the profile is applied when a pod is activated (see
        // isThisProfileSet). success=true keeps it out of the central failure alarm; enacted=false => no OK.
        if (!podStateManager.hasPodState()) return pumpEnactResultProvider().enacted(false).success(true).comment("Null pod state")
        val result: PumpEnactResult = executeCommand(OmnipodCommandType.SET_BASAL_PROFILE) { aapsOmnipodErosManager.setBasalProfile(profile) }!!

        aapsLogger.info(LTag.PUMP, "Basal Profile was set: " + result.success)

        return result
    }

    override fun isThisProfileSet(profile: PumpProfile): Boolean =
        if (!podStateManager.isPodActivationCompleted) {
            // When no Pod is active, return true here in order to prevent AAPS from setting a profile
            // When we activate a new Pod, we just use ProfileFunction to set the currently active profile
            true
        } else podStateManager.basalSchedule == AapsOmnipodErosManager.mapProfileToBasalSchedule(profile)

    /**
     * The 24 hourly rates the pod runs: its schedule, each rate rounded to the nearest 0.05 U/h (#2454). An hour is the
     * insulin of its two half hours. null without an activated pod, or while the pod may not have the schedule
     * (an uncertain set): the profile counts as it was sent.
     */
    override fun deliveredBasal(): List<Profile.ProfileValue>? {
        if (!podStateManager.isPodActivationCompleted || !podStateManager.isBasalCertain) return null
        val schedule = podStateManager.basalSchedule ?: return null
        fun hundredthsAt(minutes: Long) = (schedule.rateAt(Duration.standardMinutes(minutes)) * 100).roundToInt()
        return (0 until 24).map { hour ->
            Profile.ProfileValue(hour * SECONDS_PER_HOUR, (hundredthsAt(hour * 60L) + hundredthsAt(hour * 60L + 30)) / 200.0)
        }
    }

    private val _lastBolusTime = MutableStateFlow<Long?>(null)
    override val lastBolusTime: StateFlow<Long?> = _lastBolusTime
    private val _lastBolusAmount = MutableStateFlow<PumpInsulin?>(null)
    override val lastBolusAmount: StateFlow<PumpInsulin?> = _lastBolusAmount
    private val _lastDataTime = MutableStateFlow(0L)
    override val lastDataTime: StateFlow<Long> = _lastDataTime

    override val baseBasalRate: PumpRate
        get() = PumpRate(
            if (!podStateManager.isPodRunning) 0.0
            else model().determineCorrectBasalSize(podStateManager.basalSchedule?.rateAt(TimeUtil.toDuration(DateTime.now())) ?: 0.0)
        )

    // Null until the first command after an app start: that is no empty reservoir (#5768)
    private val _reservoirLevel = MutableStateFlow<PumpInsulin?>(null)
    override val reservoirLevel: StateFlow<PumpInsulin?> = _reservoirLevel

    private val _batteryLevel = MutableStateFlow<Int?>(null)
    override val batteryLevel: StateFlow<Int?> = _batteryLevel

    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        if (detailedBolusInfo.insulin == 0.0 || detailedBolusInfo.carbs > 0) {
            throw IllegalArgumentException(detailedBolusInfo.toString(), Exception())
        }
        return deliverBolus(detailedBolusInfo)
    }

    override fun stopBolusDelivering() {
        executeCommand<PumpEnactResult?>(OmnipodCommandType.CANCEL_BOLUS) { aapsOmnipodErosManager.cancelBolus() }
    }

    // if enforceNew is true, current temp basal is cancelled and new TBR set (duration is prolonged),
    // if false and the same rate is requested enacted=false and success=true is returned and TBR is not changed
    override suspend fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, enforceNew: Boolean, tbrType: TemporaryBasalType): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute: rate: {}, duration={}", absoluteRate, durationInMinutes)

        if (durationInMinutes <= 0 || durationInMinutes % OmnipodConstants.BASAL_STEP_DURATION.standardMinutes != 0L) {
            return pumpEnactResultProvider().success(false).comment(rh.gs(R.string.omnipod_eros_error_set_temp_basal_failed_validation, OmnipodConstants.BASAL_STEP_DURATION.standardMinutes))
        }

        // read current TBR
        val tbrCurrent = readTBR()

        if (tbrCurrent != null) {
            aapsLogger.info(
                LTag.PUMP, "setTempBasalAbsolute: Current Basal: duration: {} min, rate={}",
                msecs(tbrCurrent.duration).mins(), tbrCurrent.rate
            )
        }

        if (tbrCurrent != null && !enforceNew) {
            if (isSame(tbrCurrent.rate, absoluteRate)) {
                aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute - No enforceNew and same rate. Exiting.")
                return pumpEnactResultProvider().success(true).enacted(false)
            }
        }

        val result: PumpEnactResult =
            executeCommand(OmnipodCommandType.SET_TEMPORARY_BASAL) { aapsOmnipodErosManager.setTemporaryBasal(TempBasalPair(absoluteRate, false, durationInMinutes)) }!!

        aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute - setTBR. Response: " + result.success)

        if (result.success) {
            preferences.inc(ErosLongNonPreferenceKey.TbrsSet)
        }

        return result
    }

    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        val tbrCurrent = readTBR()

        if (tbrCurrent == null) {
            aapsLogger.info(LTag.PUMP, "cancelTempBasal - TBR already cancelled.")
            return pumpEnactResultProvider().success(true).enacted(false)
        }

        return executeCommand<PumpEnactResult?>(OmnipodCommandType.CANCEL_TEMPORARY_BASAL) { aapsOmnipodErosManager.cancelTemporaryBasal() }!!
    }

    override fun manufacturer(): ManufacturerType = pumpType.manufacturer()
    override fun model(): PumpType = pumpType
    override fun serialNumber(): String = if (podStateManager.isPodInitialized) podStateManager.address.toString() else "-"

    override fun executeCustomAction(customActionType: CustomActionType) {
        aapsLogger.warn(LTag.PUMP, "Unknown custom action: $customActionType")
    }

    override fun executeCustomCommand(customCommand: CustomCommand): PumpEnactResult? {
        if (!podStateManager.hasPodState()) return pumpEnactResultProvider().enacted(false).success(false).comment("Null pod state")
        if (customCommand is CommandSilenceAlerts) {
            return executeCommand<PumpEnactResult?>(OmnipodCommandType.ACKNOWLEDGE_ALERTS) { aapsOmnipodErosManager.acknowledgeAlerts() }
        }
        if (customCommand is CommandGetPodStatus) {
            return getPodStatus()
        }
        if (customCommand is CommandReadPulseLog) {
            return retrievePulseLog()
        }
        if (customCommand is CommandSuspendDelivery) {
            return executeCommand<PumpEnactResult?>(OmnipodCommandType.SUSPEND_DELIVERY) { aapsOmnipodErosManager.suspendDelivery() }
        }
        if (customCommand is CommandResumeDelivery) {
            return executeCommand<PumpEnactResult?>(OmnipodCommandType.RESUME_DELIVERY) { aapsOmnipodErosManager.setBasalProfile(runBlocking { pumpSync.expectedPumpState() }.profile) }
        }
        if (customCommand is CommandDeactivatePod) {
            return executeCommand<PumpEnactResult?>(OmnipodCommandType.DEACTIVATE_POD) { aapsOmnipodErosManager.deactivatePod() }
        }
        if (customCommand is CommandHandleTimeChange) {
            return handleTimeChange(customCommand.requestedByUser)
        }
        if (customCommand is CommandUpdateAlertConfiguration) {
            return updateAlertConfiguration()
        }
        if (customCommand is CommandPlayTestBeep) {
            return executeCommand<PumpEnactResult?>(OmnipodCommandType.PLAY_TEST_BEEP) { aapsOmnipodErosManager.playTestBeep(BeepConfigType.BEEEP) }
        }

        aapsLogger.warn(LTag.PUMP, "Unsupported custom command: " + customCommand.javaClass.getName())
        return pumpEnactResultProvider().success(false).enacted(false).comment(rh.gs(app.aaps.pump.omnipod.common.R.string.omnipod_common_error_unsupported_custom_command, customCommand.javaClass.getName()))
    }

    private fun retrievePulseLog(): PumpEnactResult {
        var result: PodInfoRecentPulseLog
        try {
            result = executeCommand(OmnipodCommandType.READ_POD_PULSE_LOG) { aapsOmnipodErosManager.readPulseLog() }!!
        } catch (ex: Exception) {
            return pumpEnactResultProvider().success(false).enacted(false).comment(aapsOmnipodErosManager.translateException(ex))
        }

        uiInteraction.runAlarm(
            "omnipod-eros-pulse-log",
            rh.gs(app.aaps.core.ui.R.string.label_with_colon, rh.gs(R.string.omnipod_eros_pod_management_pulse_log_value)) + "\n" + result.toString(),
            rh.gs(R.string.omnipod_eros_pod_management_pulse_log),
            null
        )
        return pumpEnactResultProvider().success(true).enacted(false)
    }

    private fun updateAlertConfiguration(): PumpEnactResult {
        val expirationReminderTimeBeforeShutdown = omnipodAlertUtil.getExpirationReminderTimeBeforeShutdown()
        val lowReservoirAlertUnits = omnipodAlertUtil.getLowReservoirAlertUnits()

        val alertConfigurations = ExpirationReminderBuilder(podStateManager) //
            .expirationAdvisory(
                expirationReminderTimeBeforeShutdown != null,
                Optional.ofNullable<Duration?>(expirationReminderTimeBeforeShutdown).orElse(Duration.ZERO)
            )
            .lowReservoir(lowReservoirAlertUnits != null, Optional.ofNullable<Int>(lowReservoirAlertUnits).orElse(0))
            .build()

        val result: PumpEnactResult = executeCommand(OmnipodCommandType.CONFIGURE_ALERTS) { aapsOmnipodErosManager.configureAlerts(alertConfigurations) }!!

        if (result.success) {
            aapsLogger.info(LTag.PUMP, "Successfully configured alerts in Pod")

            podStateManager.expirationAlertTimeBeforeShutdown = expirationReminderTimeBeforeShutdown
            podStateManager.lowReservoirAlertUnits = lowReservoirAlertUnits

            notificationManager.post(
                NotificationId.OMNIPOD_POD_ALERTS_UPDATED,
                TextRef.AndroidRes(R.string.omnipod_eros_confirmation_expiration_alerts_updated),
                validMinutes = 60)
        } else {
            aapsLogger.warn(LTag.PUMP, "Failed to configure alerts in Pod")
        }

        return result
    }

    private fun handleTimeChange(requestedByUser: Boolean): PumpEnactResult {
        aapsLogger.debug(LTag.PUMP, "Setting time, requestedByUser={}", requestedByUser)
        val result: PumpEnactResult =
            if (requestedByUser || aapsOmnipodErosManager.isTimeChangeEventEnabled) {
                executeCommand(OmnipodCommandType.SET_TIME) { aapsOmnipodErosManager.setTime(!requestedByUser) }!!
            } else {
                // Even if automatically changing the time is disabled, we still want to at least do a GetStatus request,
                // in order to update the Pod's activation time, which we need for calculating the time on the Pod
                getPodStatus()
            }

        if (result.success) {
            this.hasTimeDateOrTimeZoneChanged = false
            timeChangeRetries = 0

            if (!requestedByUser && aapsOmnipodErosManager.isTimeChangeEventEnabled) {
                notificationManager.post(
                    NotificationId.TIME_OR_TIMEZONE_CHANGE,
                    TextRef.AndroidRes(app.aaps.pump.omnipod.common.R.string.omnipod_common_confirmation_time_on_pod_updated),
                    validMinutes = 60)
            }
        } else {
            if (!requestedByUser) {
                timeChangeRetries++

                if (timeChangeRetries > 3) {
                    if (aapsOmnipodErosManager.isTimeChangeEventEnabled) {
                        notificationManager.post(
                            NotificationId.TIME_OR_TIMEZONE_CHANGE,
                            TextRef.AndroidRes(R.string.omnipod_eros_error_automatic_time_or_timezone_change_failed),
                            validMinutes = 60)
                    }
                    this.hasTimeDateOrTimeZoneChanged = false
                    timeChangeRetries = 0
                }
            }
        }

        return result
    }

    override suspend fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) {
        aapsLogger.info(LTag.PUMP, "Time, Date and/or TimeZone changed. [changeType=" + timeChangeType.name + ", eventHandlingEnabled=" + aapsOmnipodErosManager.isTimeChangeEventEnabled + "]")

        val now = Instant.now()
        if (timeChangeType == TimeChangeType.TimeChanged && now.isBefore(lastTimeDateOrTimeZoneUpdate.plus(Duration.standardDays(1L)))) {
            aapsLogger.info(LTag.PUMP, "Ignoring time change because not a TZ or DST time change and the last one happened less than 24 hours ago.")
            return
        }
        if (!podStateManager.isPodRunning) {
            aapsLogger.info(LTag.PUMP, "Ignoring time change because no Pod is active")
            return
        }

        aapsLogger.info(LTag.PUMP, "DST and/or TimeZone changed event will be consumed by driver")
        lastTimeDateOrTimeZoneUpdate = now
        hasTimeDateOrTimeZoneChanged = true
    }

    override fun isUnreachableAlertTimeoutExceeded(unreachableTimeoutMilliseconds: Long): Boolean {
        // We have a separate notification for when no Pod is active, see doPodCheck()
        if (podStateManager.isPodActivationCompleted && podStateManager.lastSuccessfulCommunication != null) {
            val currentTimeMillis = System.currentTimeMillis()

            if (podStateManager.lastSuccessfulCommunication.millis + unreachableTimeoutMilliseconds < currentTimeMillis) {
                // We exceeded the user defined alert threshold. However, as we don't send periodical status requests to the Pod to prevent draining it's battery,
                // Exceeding the threshold alone is not a reason to trigger an alert: it could very well be that we just didn't need to send any commands for a while
                // Below return statement covers these cases in which we will trigger an alert:
                // - Sending the last command to the Pod failed
                // - The Pod is suspended
                // - RileyLink is in an error state
                // - RileyLink has been connecting for over RILEY_LINK_CONNECT_TIMEOUT
                return (podStateManager.lastFailedCommunication != null && podStateManager.lastSuccessfulCommunication.isBefore(podStateManager.lastFailedCommunication)) ||
                    podStateManager.isSuspended ||
                    rileyLinkServiceData.rileyLinkServiceState.isError() ||  // The below clause is a hack for working around the RL service state forever staying in connecting state on startup if the RL is switched off / unreachable
                    (rileyLinkServiceData.rileyLinkServiceState.isConnecting() && rileyLinkServiceData.lastServiceStateChange + RILEY_LINK_CONNECT_TIMEOUT_MILLIS < currentTimeMillis)
            }
        }

        return false
    }

    override val isFakingTempsByExtendedBoluses: Boolean = false
    override fun canHandleDST(): Boolean = false
    override fun finishHandshaking() {
        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, "finishHandshaking [OmnipodPumpPlugin] - default (empty) implementation.")
    }

    override fun connect(reason: String) {
        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, "connect (reason={}) [PumpPluginAbstract] - default (empty) implementation.$reason")
    }

    override fun waitForDisconnectionInSeconds(): Int = 0

    override fun disconnect(reason: String) {
        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, "disconnect (reason={}) [PumpPluginAbstract] - default (empty) implementation.$reason")
    }

    override fun stopConnecting() {
        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, "stopConnecting [PumpPluginAbstract] - default (empty) implementation.")
    }

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: TemporaryBasalType): PumpEnactResult =
        error("Pump doesn't support percent basal rate")

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult {
        aapsLogger.debug(LTag.PUMP, "setExtendedBolus [OmnipodPumpPlugin] - Not implemented.")
        return getOperationNotSupportedWithCustomText(app.aaps.pump.common.R.string.pump_operation_not_supported_by_pump_driver)
    }

    override suspend fun cancelExtendedBolus(): PumpEnactResult {
        aapsLogger.debug(LTag.PUMP, "cancelExtendedBolus [OmnipodPumpPlugin] - Not implemented.")
        return getOperationNotSupportedWithCustomText(app.aaps.pump.common.R.string.pump_operation_not_supported_by_pump_driver)
    }

    override suspend fun loadTDDs(): PumpEnactResult {
        aapsLogger.debug(LTag.PUMP, "loadTDDs [OmnipodPumpPlugin] - Not implemented.")
        return getOperationNotSupportedWithCustomText(app.aaps.pump.common.R.string.pump_operation_not_supported_by_pump_driver)
    }

    // The pod has no battery level; the RileyLink's is shown when the user asked for it.
    override fun reportsBatteryLevel(): Boolean = aapsOmnipodErosManager.isShowRileyLinkBatteryLevel

    override fun isBatteryChangeLoggingEnabled(): Boolean = aapsOmnipodErosManager.isBatteryChangeLoggingEnabled

    private fun initializeAfterRileyLinkConnection() {
        if (podStateManager.getActivationProgress().isAtLeast(ActivationProgress.PAIRING_COMPLETED)) {
            var success = false
            var i = 0
            while (STARTUP_STATUS_REQUEST_TRIES > i) {
                val result = getPodStatus()
                if (result.success) {
                    success = true
                    aapsLogger.debug(LTag.PUMP, "Successfully retrieved Pod status on startup")
                    break
                }
                i++
            }
            if (!success) {
                aapsLogger.warn(LTag.PUMP, "Failed to retrieve Pod status on startup")
                notificationManager.post(NotificationId.OMNIPOD_STARTUP_STATUS_REFRESH_FAILED, TextRef.AndroidRes(R.string.omnipod_eros_error_failed_to_refresh_status_on_startup))
            }
        } else {
            aapsLogger.debug(LTag.PUMP, "Not retrieving Pod status on startup: no Pod running")
        }

        fabricPrivacy.logCustom("OmnipodPumpInit")
    }

    private fun deliverBolus(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        val result: PumpEnactResult = executeCommand(OmnipodCommandType.SET_BOLUS) { aapsOmnipodErosManager.bolus(detailedBolusInfo) }!!

        if (result.success) {
            if (detailedBolusInfo.bolusType == BS.Type.SMB)
                preferences.inc(ErosLongNonPreferenceKey.SmbsDelivered)
            else
                preferences.inc(ErosLongNonPreferenceKey.BolusesDelivered)
        }

        return result
    }

    private fun <T> executeCommand(commandType: OmnipodCommandType, supplier: Supplier<T?>): T? {
        try {
            aapsLogger.debug(LTag.PUMP, "Executing command: {}", commandType)

            rileyLinkUtil.rileyLinkHistory.add(RLHistoryItemOmnipod(commandType))

            return supplier.get()
        } finally {
            syncPumpFlows()
            rxBus.send(EventRefreshOverview("Omnipod command: " + commandType.name, false))
            rxBus.send(EventOmnipodErosPumpValuesChanged())
        }
    }

    private fun syncPumpFlows() {
        _lastDataTime.value = if (podStateManager.isPodInitialized) podStateManager.lastSuccessfulCommunication.millis else 0
        _reservoirLevel.value = PumpInsulin(
            if (!podStateManager.isPodRunning) 0.0
            else podStateManager.reservoirLevel ?: RESERVOIR_OVER_50_UNITS_DEFAULT
        )
        _batteryLevel.value = if (aapsOmnipodErosManager.isShowRileyLinkBatteryLevel) rileyLinkServiceData.batteryLevel else null
    }

    private fun verifyPodAlertConfiguration(): Boolean {
        if (podStateManager.isPodRunning) {
            val expirationReminderHoursBeforeShutdown = omnipodAlertUtil.getExpirationReminderTimeBeforeShutdown()
            val lowReservoirAlertUnits = omnipodAlertUtil.getLowReservoirAlertUnits()

            if (expirationReminderHoursBeforeShutdown != podStateManager.expirationAlertTimeBeforeShutdown || lowReservoirAlertUnits != podStateManager.lowReservoirAlertUnits) {
                aapsLogger.warn(
                    LTag.PUMP, "Configured alerts in Pod don't match AAPS settings: expirationReminderHoursBeforeShutdown = {} (AAPS) vs {} Pod, " +
                        "lowReservoirAlertUnits = {} (AAPS) vs {} (Pod)", expirationReminderHoursBeforeShutdown, podStateManager.expirationAlertTimeBeforeShutdown,
                    lowReservoirAlertUnits, podStateManager.lowReservoirAlertUnits
                )
                return false
            }
        }
        return true
    }

    private fun readTBR(): PumpState.TemporaryBasal? {
        return runBlocking { pumpSync.expectedPumpState() }.temporaryBasal
    }

    // `comment` stopped taking a resource id while this module was out of the build - it takes a String
    // or a TextRef now. Resolved through `rh` here, the same way OmnipodDashPumpPlugin does it.
    private fun getOperationNotSupportedWithCustomText(resourceId: Int): PumpEnactResult {
        return pumpEnactResultProvider().success(false).enacted(false).comment(rh.gs(resourceId))
    }

    override fun clearAllTables() {
        erosHistoryDatabase.clearAllTables()
    }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "omnipod_eros_settings",
        titleResId = R.string.omnipod_eros_name,
        items = listOf(
            // RileyLink subscreen
            PreferenceSubScreenDef(
                key = "omnipod_eros_riley_link",
                titleResId = R.string.omnipod_eros_preferences_category_riley_link,
                items = listOf(
                    RileylinkBooleanPreferenceKey.OrangeUseScanning,
                    RileylinkBooleanPreferenceKey.ShowReportedBatteryLevel,
                    ErosBooleanPreferenceKey.BatteryChangeLogging
                )
            ),
            // Beeps subscreen
            PreferenceSubScreenDef(
                key = "omnipod_eros_beeps",
                titleResId = app.aaps.pump.omnipod.common.R.string.omnipod_common_preferences_category_confirmation_beeps,
                items = listOf(
                    OmnipodBooleanPreferenceKey.BolusBeepsEnabled,
                    OmnipodBooleanPreferenceKey.BasalBeepsEnabled,
                    OmnipodBooleanPreferenceKey.SmbBeepsEnabled,
                    OmnipodBooleanPreferenceKey.TbrBeepsEnabled
                )
            ),
            // Alerts subscreen
            PreferenceSubScreenDef(
                key = "omnipod_eros_alerts",
                titleResId = app.aaps.pump.omnipod.common.R.string.omnipod_common_preferences_category_alerts,
                items = listOf(
                    OmnipodBooleanPreferenceKey.ExpirationReminder,
                    OmnipodIntPreferenceKey.ExpirationAlarmHours,
                    OmnipodBooleanPreferenceKey.LowReservoirAlert,
                    OmnipodIntPreferenceKey.LowReservoirAlertUnits,
                    ErosBooleanPreferenceKey.AutomaticallyAcknowledgeAlerts
                )
            ),
            // Notifications subscreen
            PreferenceSubScreenDef(
                key = "omnipod_eros_notifications",
                titleResId = R.string.omnipod_eros_preferences_category_notifications,
                items = listOf(
                    ErosBooleanPreferenceKey.SoundUncertainTbrNotification,
                    ErosBooleanPreferenceKey.SoundUncertainSmbNotification,
                    ErosBooleanPreferenceKey.SoundUncertainBolusNotification
                )
            ),
            // Other subscreen
            PreferenceSubScreenDef(
                key = "omnipod_eros_other",
                titleResId = R.string.omnipod_eros_preferences_category_other,
                items = listOf(
                    ErosBooleanPreferenceKey.ShowSuspendDeliveryButton,
                    ErosBooleanPreferenceKey.ShowPulseLogButton,
                    ErosBooleanPreferenceKey.ShowRileyLinkStatsButton,
                    ErosBooleanPreferenceKey.TimeChangeEnabled
                )
            )
        ),
        icon = pluginDescription.icon
    )

    companion object {

        const val STARTUP_STATUS_REQUEST_TRIES: Int = 2
        const val RESERVOIR_OVER_50_UNITS_DEFAULT: Double = 75.0
        private const val RILEY_LINK_CONNECT_TIMEOUT_MILLIS = 3 * 60 * 1000L // 3 minutes
        private const val STATUS_CHECK_INTERVAL_MILLIS = 60 * 1000L // 1 minute
        private const val SECONDS_PER_HOUR = 3600
    }
}
