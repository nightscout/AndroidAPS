package app.aaps.pump.omnipod.dash

import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.VisibleForTesting
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.TE
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.PluginConstraints
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.OwnDatabasePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.OmnipodDash
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpPluginBase
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.interfaces.queue.Command
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.AapsSchedulers
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventProfileChangeRequested
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.icons.IcPluginOmnipod
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.core.utils.DateTimeUtil
import app.aaps.pump.omnipod.common.EventOmnipodDashPumpValuesChanged
import app.aaps.pump.omnipod.common.alerts.OmnipodAlerts
import app.aaps.pump.omnipod.common.alerts.PodAlertState
import app.aaps.pump.omnipod.common.bledriver.comm.session.StopConnecting
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertConfiguration
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertTrigger
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepRepetitionType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants.Companion.POD_EXPIRATION_IMMINENT_ALERT_HOURS_REMAINING
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandConfirmed
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.keys.DashBooleanPreferenceKey
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.pump.omnipod.common.keys.OmnipodBooleanPreferenceKey
import app.aaps.pump.omnipod.common.keys.OmnipodIntPreferenceKey
import app.aaps.pump.omnipod.common.queue.command.CommandDeactivatePod
import app.aaps.pump.omnipod.common.queue.command.CommandDeliverBasalCorrection
import app.aaps.pump.omnipod.common.queue.command.CommandDisableSuspendAlerts
import app.aaps.pump.omnipod.common.queue.command.CommandHandleTimeChange
import app.aaps.pump.omnipod.common.queue.command.CommandInitializePod
import app.aaps.pump.omnipod.common.queue.command.CommandInsertCannula
import app.aaps.pump.omnipod.common.queue.command.CommandPlayTestBeep
import app.aaps.pump.omnipod.common.queue.command.CommandResumeDelivery
import app.aaps.pump.omnipod.common.queue.command.CommandSilenceAlerts
import app.aaps.pump.omnipod.common.queue.command.CommandSuspendDelivery
import app.aaps.pump.omnipod.common.queue.command.CommandUpdateAlertConfiguration
import app.aaps.pump.omnipod.common.util.mapProfileToBasalProgram
import app.aaps.pump.omnipod.common.util.OmnipodTimeChange
import app.aaps.pump.omnipod.common.util.PodTimeZone
import app.aaps.pump.omnipod.dash.di.OmnipodDashCentral
import app.aaps.pump.omnipod.dash.driver.OmnipodDashManager
import app.aaps.pump.omnipod.dash.history.DashHistory
import app.aaps.pump.omnipod.common.history.data.BasalValuesRecord
import app.aaps.pump.omnipod.common.history.data.BolusRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import app.aaps.pump.omnipod.common.history.data.TempBasalRecord
import app.aaps.pump.omnipod.dash.history.database.DashHistoryDatabase
import app.aaps.pump.omnipod.dash.ui.compose.DashPodFaultTexts
import app.aaps.pump.omnipod.dash.ui.compose.OmnipodDashComposeContent
import app.aaps.pump.omnipod.dash.util.Constants
import app.aaps.pump.omnipod.dash.util.I8n
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.core.Single
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.rx3.asObservable
import kotlinx.coroutines.rx3.await
import kotlinx.coroutines.rx3.rxCompletable
import kotlinx.coroutines.rx3.rxSingle
import java.time.Duration
import kotlin.concurrent.thread
import kotlin.math.ceil
import kotlin.time.Duration.Companion.hours
import app.aaps.pump.omnipod.common.R as CommonR

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@PumpDriver
@IntKey(1080)
@SingleIn(AppScope::class)
@Inject
class OmnipodDashPumpPlugin(
    aapsLogger: AAPSLogger,
    override val rh: ResourceHelper,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val omnipodManager: OmnipodDashManager,
    private val podStateManager: OmnipodDashPodStateManager,
    private val history: DashHistory,
    private val pumpSync: PumpSync,
    private val rxBus: RxBus,
    private val aapsSchedulers: AapsSchedulers,
    private val omnipodAlerts: OmnipodAlerts,
    notificationManager: NotificationManager,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val bolusProgressData: BolusProgressData,
    private val dashHistoryDatabase: DashHistoryDatabase,
    private val protectionCheck: ProtectionCheck,
    private val bleReadyCheck: BleReadyCheck,
    @OmnipodDashCentral private val central: BleCentral
) : PumpPluginBase(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .composeContent { _ ->
            OmnipodDashComposeContent(
                pluginName = rh.gs(R.string.omnipod_dash_name),
                protectionCheck = protectionCheck,
                bleReadyCheck = bleReadyCheck,
                central = central
            )
        }
        .icon(IcPluginOmnipod)
        .pluginName(TextRef.AndroidRes(R.string.omnipod_dash_name))
        .description(TextRef.AndroidRes(R.string.omnipod_dash_pump_description)),
    ownPreferences = OmnipodBooleanPreferenceKey.entries + OmnipodIntPreferenceKey.entries + DashBooleanPreferenceKey.entries +
        DashStringNonPreferenceKey.entries,
    aapsLogger, rh, preferences, commandQueue, notificationManager
),
    Pump, OmnipodDash, OwnDatabasePlugin, PluginConstraints {

    @Volatile var bolusCanceled = false
    @Volatile var bolusDeliveryInProgress = false

    private var handler: Handler? = null
    private var statusChecker: Runnable
    private var nextPodWarningCheck: Long = 0
    @Volatile var stopConnecting: StopConnecting? = null
    private val timeChangeHandler = OmnipodTimeChange()
    private var scope: CoroutineScope? = null

    /** How many times in a row the alert settings were sent again by `sendAlertSettingsAgainWhenSettledLate`. */
    @Volatile private var alertSettingsSentAgain = 0

    companion object {

        private const val BOLUS_RETRY_INTERVAL_MS = 2000.toLong()
        private const val BOLUS_RETRIES = 5 // number of retries for cancel/get bolus status
        private const val MAX_ALERT_SETTINGS_SENT_AGAIN = 3
        private const val STATUS_CHECK_INTERVAL_MS = (60L * 1000)
        private const val RESERVOIR_OVER_50_UNITS_DEFAULT = 75.0

        private val pumpDescription = PumpDescription().fillFor(PumpType.OMNIPOD_DASH)
    }

    init {
        statusChecker = Runnable {
            refreshStatusOnUnacknowledgedCommands()
            updatePodWarnings()
            scope?.launch { checkTimeChange() }
            aapsLogger.info(LTag.PUMP, "statusChecker")

            try {
                createFakeTBRWhenNoActivePod()
                    .subscribeOn(aapsSchedulers.io)
                    .blockingAwait()
            } catch (e: Exception) {
                aapsLogger.warn(LTag.PUMP, "Error on createFakeTBRWhenNoActivePod=$e")
            }
            handler?.postDelayed(statusChecker, STATUS_CHECK_INTERVAL_MS)
        }
    }

    private fun createFakeTBRWhenNoActivePod(): Completable = rxCompletable(Dispatchers.IO) {
        if (!podStateManager.isPodRunning) {
            val expectedState = pumpSync.expectedPumpState()
            val tbr = expectedState.temporaryBasal
            if (tbr == null || tbr.rate != 0.0) {
                aapsLogger.info(LTag.PUMP, "createFakeTBRWhenNoActivePod")
                pumpSync.syncTemporaryBasalWithPumpId(
                    timestamp = System.currentTimeMillis(),
                    rate = PumpRate(0.0),
                    duration = T.mins(PodConstants.MAX_POD_LIFETIME.inWholeMinutes).msecs(),
                    isAbsolute = true,
                    type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
                    pumpId = System.currentTimeMillis(), // we don't use this, just make sure it's unique
                    pumpType = PumpType.OMNIPOD_DASH,
                    pumpSerial = Constants.PUMP_SERIAL_FOR_FAKE_TBR // switching the serialNumber here would need a
                    // call to connectNewPump. If we do that, then we will have a TBR started by the "n/a" pump and
                    // cancelled by "4241". This did not work ok.
                )
            }
        }
    }

    /**
     * Drops the pod from AAPS: after a deactivation, and when the user discards a pod that does not answer. A removed
     * pod gives nothing, so the 0 U/h record starts now and not at the next check, up to a minute later. The bond of
     * the pod goes too, before the reset clears the address it needs.
     */
    fun removePod() {
        omnipodManager.removeBond()
        podStateManager.reset()
        omnipodAlerts.podRemoved()
        pluginScope.launch {
            try {
                createFakeTBRWhenNoActivePod().await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.warn(LTag.PUMP, "Error on createFakeTBRWhenNoActivePod=$e")
            }
        }
    }

    private fun updatePodWarnings() {
        if (System.currentTimeMillis() > nextPodWarningCheck) {
            if (!podStateManager.isPodRunning) {
                notificationManager.post(
                    NotificationId.OMNIPOD_POD_NOT_ATTACHED,
                    TextRef.AndroidRes(app.aaps.pump.omnipod.common.R.string.omnipod_common_pod_status_no_active_pod))
            } else {
                notificationManager.dismiss(NotificationId.OMNIPOD_POD_NOT_ATTACHED)
                // A suspended pod is a pump alert now (OmnipodAlerts), not a card
                if (!podStateManager.isSuspended && !podStateManager.sameTimeZone) {
                    notificationManager.post(
                        NotificationId.OMNIPOD_TIME_OUT_OF_SYNC,
                        TextRef.AndroidRes(R.string.timezone_on_pod_is_different_from_the_timezone),
                        level = NotificationLevel.NORMAL)
                }
            }
            nextPodWarningCheck = DateTimeUtil.getTimeInFutureFromMinutes(15)
        }
    }

    private fun refreshStatusOnUnacknowledgedCommands() {
        if (podStateManager.isPodRunning &&
            podStateManager.activeCommand != null &&
            commandQueue.size() == 0 &&
            commandQueue.performing() == null
        ) {
            pluginScope.launch { commandQueue.readStatus(rh.gs(R.string.unconfirmed_command)) }
        }
    }

    override fun isInitialized(): Boolean {
        return podStateManager.isPodRunning
    }

    override fun isSuspended(): Boolean {
        return podStateManager.isSuspended
    }

    // The activation runs as commands of the queue, so the queue needs no holding back for it: a busy pump here
    // would keep the queue from ever running the activation.
    override fun isBusy(): Boolean = false

    /** Between the two parts of the activation, while the user puts the pod on. */
    private fun isActivationBetweenParts(): Boolean =
        podStateManager.activationProgress != ActivationProgress.NOT_STARTED &&
            podStateManager.activationProgress.isBefore(ActivationProgress.COMPLETED)

    override fun isConnected(): Boolean {

        return !podStateManager.isPodRunning ||
            podStateManager.bluetoothConnectionState == OmnipodDashPodStateManager.BluetoothConnectionState.CONNECTED
    }

    override fun isConnecting(): Boolean {
        return stopConnecting != null
    }

    override fun isHandshakeInProgress(): Boolean {
        return stopConnecting != null &&
            podStateManager.bluetoothConnectionState == OmnipodDashPodStateManager.BluetoothConnectionState.CONNECTED
    }

    override fun finishHandshaking() {
    }

    override fun connect(reason: String) {
        aapsLogger.info(LTag.PUMP, "connect reason=$reason")
        podStateManager.bluetoothConnectionState = OmnipodDashPodStateManager.BluetoothConnectionState.CONNECTING
        synchronized(this) {
            stopConnecting?.let {
                aapsLogger.warn(LTag.PUMP, "Already connecting: $stopConnecting")
                return
            }
            val stop = StopConnecting()
            stopConnecting = stop
        }
        thread(
            start = true,
            name = "ConnectionThread",
        ) {
            try {
                stopConnecting?.let {
                    omnipodManager.connect(it).asObservable().ignoreElements()
                        .doOnComplete { podStateManager.incrementSuccessfulConnectionAttemptsAfterRetries() }
                        .blockingAwait()
                }
            } catch (e: Exception) {
                aapsLogger.info(LTag.PUMPCOMM, "connect error=$e")
            } finally {
                synchronized(this) {
                    stopConnecting = null
                }
            }
        }
    }

    override fun disconnect(reason: String) {
        aapsLogger.info(LTag.PUMP, "disconnect reason=$reason")
        if (omnipodManager.isActivationRunning || isActivationBetweenParts()) {
            // The pod keeps its link until the activation is done: the queue is empty between the two parts, and
            // closing the link there broke the pairing (#5219).
            aapsLogger.info(LTag.PUMP, "disconnect ignored, pod activation is running")
            return
        }
        stopConnecting?.stop()
        omnipodManager.disconnect(false)
    }

    override fun stopConnecting() {
        aapsLogger.info(LTag.PUMP, "stopConnecting")
        podStateManager.incrementFailedConnectionsAfterRetries()
        stopConnecting?.stop()
        omnipodManager.disconnect(true)
    }

    override suspend fun getPumpStatus(reason: String) {
        aapsLogger.debug(LTag.PUMP, "getPumpStatus reason=$reason")
        if (reason != "REQUESTED BY USER" && !podStateManager.isActivationCompleted) {
            // prevent races on BLE when the pod is not activated
            return
        }

        try {
            getPodStatus()
                .doOnComplete {
                    aapsLogger.info(LTag.PUMP, "getPumpStatus executed with success")
                    if (!podStateManager.isActivationCompleted) {
                        val msg = podStateManager.recoverActivationFromPodStatus()
                        msg?.let {
                            // TODO: show dialog with "try again, the pod is busy now"
                            aapsLogger.info(LTag.PUMP, "recoverActivationFromPodStatus msg=$msg")
                        }
                    }
                }.blockingAwait()
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "Error in getPumpStatus", e)
        }
        syncPumpFlows()
    }

    private fun getPodStatus(): Completable = Completable.concat(
        listOf(
            omnipodManager
                .getStatus(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE).asObservable()
                .ignoreElements(),
            whenCommandOpen { rxCompletable(Dispatchers.IO) { history.updateFromState(podStateManager) } },
            whenCommandOpen { confirmActiveCommand() },
            verifyPumpState(),
            checkPodKaput(),
        )
    )

    /**
     * Runs [step] only when a command waits for its confirmation.
     *
     * Most status reads have no open command, and then there is nothing to update. The steps that update the open
     * command log a missing command as an error, because after a programming command it is one.
     */
    private fun whenCommandOpen(step: () -> Completable): Completable = Completable.defer {
        if (podStateManager.activeCommand == null) Completable.complete() else step()
    }

    /** @param onDenied called when the pod answered and did not take the command */
    private fun confirmActiveCommand(onDenied: () -> Unit = {}): Completable =
        Maybe.defer<CommandConfirmed> { podStateManager.updateActiveCommand()?.let { Maybe.just(it) } ?: Maybe.empty() }
            .flatMapCompletable { confirmation ->
                if (!confirmation.success) onDenied()
                rxCompletable(Dispatchers.IO) { handleCommandConfirmation(confirmation) }
            }

    private fun checkPodKaput(): Completable = rxCompletable(Dispatchers.IO) {
        if (podStateManager.isPodKaput) {
            val tbr = pumpSync.expectedPumpState().temporaryBasal
            if (tbr == null || tbr.rate != 0.0) {
                pumpSync.syncTemporaryBasalWithPumpId(
                    timestamp = System.currentTimeMillis(),
                    rate = PumpRate(0.0),
                    duration = T.mins(PodConstants.MAX_POD_LIFETIME.inWholeMinutes).msecs(),
                    isAbsolute = true,
                    type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
                    pumpId = System.currentTimeMillis(), // we don't use this, just make sure it's unique
                    pumpType = PumpType.OMNIPOD_DASH,
                    pumpSerial = serialNumber()
                )
            }
            podStateManager.lastBolus?.run {
                if (!deliveryComplete) {
                    val deliveredUnits = markComplete()
                    deliveryComplete = true
                    bolusType.toBolusInfoBolusType()?.let { bolusInfoType ->
                        val bolusHistoryEntry = history.getById(historyId)
                        val sync = pumpSync.syncBolusWithPumpId(
                            timestamp = bolusHistoryEntry.createdAt,
                            amount = PumpInsulin(deliveredUnits),
                            pumpId = bolusHistoryEntry.pumpId(),
                            pumpType = PumpType.OMNIPOD_DASH,
                            pumpSerial = serialNumber(),
                            type = bolusInfoType
                        )
                        aapsLogger.info(LTag.PUMP, "syncBolusWithPumpId on CANCEL_BOLUS returned: $sync")
                    } ?: aapsLogger.info(LTag.PUMP, "Pod kaput interrupted $bolusType bolus, not synced (no BS.Type equivalent)")
                }
            }
            // The fault itself is a pump alert (updateAlerts). The alert core writes its announcement.
        }
    }

    /** The text of the pod's alarm for the user, or null when the pod reported none. */
    private fun podFaultText(): String? = podStateManager.alarmType?.let {
        rh.gs(CommonR.string.omnipod_common_pod_status_pod_fault_description, it.code, it.toString()) +
            (podStateManager.pdmRef?.let { ref -> "\n" + rh.gs(CommonR.string.omnipod_common_pdm_ref, ref) } ?: "")
    }

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        if (!podStateManager.isActivationCompleted) {
            // Pod not activated yet — deferred, not an actual write. enacted=false => no PROFILE_SET_OK.
            return pumpEnactResultProvider().success(true).enacted(false)
        }
        aapsLogger.debug(LTag.PUMP, "setNewBasalProfile profile=$profile")
        // Here and not in the private write: the time change runs that write too, and queues its own read once it ends
        return setNewBasalProfile(profile, OmnipodCommandType.SET_BASAL_PROFILE).also { queueStatusReadWhenLeftStopped() }
    }

    private fun setNewBasalProfile(profile: Profile, historyType: OmnipodCommandType): PumpEnactResult {
        var deliverySuspended = false
        val basalProgram = mapProfileToBasalProgram(profile, PumpType.OMNIPOD_DASH)
        return executeProgrammingCommand(
            pre = suspendDeliveryIfActive().doOnComplete {
                if (podStateManager.activeCommand == null) {
                    // suspend delivery is confirmed
                    deliverySuspended = true
                }
            },
            historyEntry = rxSingle(Dispatchers.IO) {
                history.createRecord(
                    commandType = historyType,
                    basalProfileRecord = BasalValuesRecord(profile.getBasalValues().toList())
                )
            },
            activeCommandEntry = { historyId ->
                podStateManager.createActiveCommand(historyId, basalProgram = basalProgram)
            },
            command = omnipodManager.setBasalProgram(basalProgram, hasBasalBeepEnabled()).asObservable().ignoreElements(),
            post = failWhenUnconfirmed(deliverySuspended),
            // mark as failed even if it worked OK and try again vs. mark ok and deny later
        ).toPumpEnactResultImpl()
    }

    /**
     * A profile write, time change or resume that failed can leave the pod stopped. The status read in that command
     * came while it still ran, so "delivery suspended" was not raised: see [OmnipodAlerts.suspendedNotRaised]. One more
     * read, queued here, runs after the command and judges the stop. Not when a read for an unconfirmed command is
     * queued already (`queueStatusReadWhenUnconfirmed`).
     *
     * Internal (rather than private) to allow unit testing within this module.
     */
    internal fun queueStatusReadWhenLeftStopped() {
        if (podStateManager.isActivationCompleted && !podStateManager.isPodKaput && podStateManager.activeCommand == null &&
            omnipodAlerts.suspendedNotRaised(podStateManager.deliveryStatus == DeliveryStatus.SUSPENDED)
        ) {
            // Queue-worker deadlock guard - don't unwrap the .launch. See CommandQueue kdoc.
            pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.readStatus(rh.gs(CommonR.string.omnipod_common_pod_left_stopped)) }
        }
    }

    private fun failWhenUnconfirmed(deliverySuspended: Boolean): Completable = Completable.defer {
        if (podStateManager.activeCommand != null) {
            // CoreAlert.PROFILE_UPDATE_FAILED is raised centrally (onProfileChanged) from success=false; carry the specific
            // reason in the exception so result.comment surfaces it there.
            Completable.error(
                java.lang.IllegalStateException(
                    if (deliverySuspended) rh.gs(R.string.failed_to_set_the_new_basal_profile)
                    else rh.gs(R.string.setting_basal_profile_might_have_failed)
                )
            )
        } else {
            // PROFILE_SET_OK posted centrally (onProfileChanged) on success && enacted.
            Completable.complete()
        }
    }

    private fun suspendDeliveryIfActive(): Completable = Completable.defer {
        if (podStateManager.deliveryStatus == DeliveryStatus.SUSPENDED)
            Completable.complete()
        else
            executeProgrammingCommand(
                historyEntry = rxSingle(Dispatchers.IO) { history.createRecord(OmnipodCommandType.SUSPEND_DELIVERY) },
                command = omnipodManager.suspendDelivery(hasBasalBeepEnabled()).asObservable()
                    .filter { podEvent -> podEvent.isCommandSent() }
                    .concatMapCompletable {
                        rxCompletable(Dispatchers.IO) {
                            pumpSyncTempBasal(
                                0.0,
                                PodConstants.MAX_POD_LIFETIME.inWholeMinutes,
                                PumpSync.TemporaryBasalType.PUMP_SUSPEND
                            )
                        }
                    }
            ).doOnComplete {
                notifyUnconfirmed(TextRef.AndroidRes(R.string.suspend_delivery_is_unconfirmed))
            }
    }

    override suspend fun onStart() {
        super.onStart()
        podStateManager.onStart()
        // Own handler. PumpPluginBase used to create one for every pump, but this is the only driver
        // that posted to it, so it lives here now and is torn down in onStop below.
        handler = Handler(HandlerThread(this::class.simpleName + "Handler").also { it.start() }.looper)
        handler?.postDelayed(statusChecker, STATUS_CHECK_INTERVAL_MS)
        val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = newScope
        newScope.launch { checkTimeChange() }
        merge(
            preferences.observe(OmnipodBooleanPreferenceKey.ExpirationReminder).drop(1).map {},
            preferences.observe(OmnipodIntPreferenceKey.ExpirationReminderHours).drop(1).map {},
            preferences.observe(OmnipodBooleanPreferenceKey.ExpirationAlarm).drop(1).map {},
            preferences.observe(OmnipodIntPreferenceKey.ExpirationAlarmHours).drop(1).map {},
            preferences.observe(OmnipodBooleanPreferenceKey.LowReservoirAlert).drop(1).map {},
            preferences.observe(OmnipodIntPreferenceKey.LowReservoirAlertUnits).drop(1).map {},
        ).collectResilient(newScope, aapsLogger, LTag.PUMP) {
            alertSettingsSentAgain = 0
            commandQueue.customCommand(CommandUpdateAlertConfiguration())
        }
        // A settings import writes the stored pod without stopping a driver that stays enabled.
        preferences.observe(DashStringNonPreferenceKey.PodState).drop(1)
            .collectResilient(newScope, aapsLogger, LTag.PUMP) { reloadPodWrittenFromOutside() }
        // Each answer of the pod changes the pod state: its faults and alert slots are alerts, and the reservoir, the
        // last bolus and the time of the last answer are what the overview and KeepAlive read. Without this they stayed
        // old until the next status read: after a bolus the overview showed "50+ U" for a pod that had reported 45.20 U,
        // and KeepAlive took the status as outdated (a real pod, 2026-12-10).
        rxBus.toFlow(EventOmnipodDashPumpValuesChanged::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP) { syncPumpFlows() }
        // Raises again what the stored pod still holds, with the stored start times (A4)
        syncPumpFlows()
    }

    override suspend fun onStop() {
        super.onStop()
        scope?.cancel()
        scope = null
        handler?.removeCallbacksAndMessages(null)
        handler?.looper?.quit()
        handler = null
        // The next start trusts nothing of this run: not the link with its session, and not the pod state in memory.
        // First the check for a state stored from outside, so that nothing below writes the old pod over it.
        podStateManager.reloadIfChangedOutside()
        forgetLink()
        podStateManager.onStop()
        nextPodWarningCheck = 0
        bolusCanceled = false
        timeChangeHandler.reset()
        // No alert of a driver that does not run. The next start raises again what the pod still holds.
        omnipodAlerts.resolveAll()
    }

    private fun forgetLink() {
        stopConnecting?.stop()
        omnipodManager.closeLink()
        podStateManager.bluetoothConnectionState = OmnipodDashPodStateManager.BluetoothConnectionState.DISCONNECTED
    }

    private fun reloadPodWrittenFromOutside() {
        if (!podStateManager.reloadIfChangedOutside()) return
        // The link and its session belong to the pod that was stored before.
        forgetLink()
        podStateManager.onStart()
        nextPodWarningCheck = 0
        syncPumpFlows()
    }

    private fun deliverBasalCorrection(): PumpEnactResult {
        if (!podStateManager.needsBasalCorrection()) {
            aapsLogger.info(LTag.PUMP, "Basal correction no longer appropriate")
            return pumpEnactResultProvider().success(true).enacted(false).comment("Basal correction no longer appropriate")
        }

        // Set cooldown to prevent duplicate corrections
        podStateManager.lastBasalCorrectionTime = System.currentTimeMillis()

        val requestedInsulinAmount = PodConstants.POD_PULSE_BOLUS_UNITS

        // Same staleness guard as deliverTreatment: refresh the reservoir from the current pod state so a freshly
        // activated pod (whose _reservoirLevel may still be the 0.0 init) isn't wrongly skipped.
        syncPumpFlows()
        val availableInsulin = reservoirLevel.value.cU
        if (requestedInsulinAmount > availableInsulin) {
            aapsLogger.info(LTag.PUMP, "Basal correction skipped: not enough insulin in reservoir ($requestedInsulinAmount > $availableInsulin)")
            return pumpEnactResultProvider().success(false).enacted(false).comment("Not enough insulin in reservoir")
        }
        if (podStateManager.deliveryStatus?.bolusDeliveringActive() == true) {
            aapsLogger.info(LTag.PUMP, "Basal correction skipped: bolus already in progress")
            return pumpEnactResultProvider().success(false).enacted(false).comment("Bolus already in progress")
        }
        try {
            bolusDeliveryInProgress = true
            podStateManager.basalCorrectionInProgress = true
            aapsLogger.info(LTag.PUMP, "Delivering basal correction")

            val bolusType = BolusType.BASAL_CORRECTION
            var bolusHistoryId: Long? = null
            return executeProgrammingCommand(
                historyEntry = rxSingle(Dispatchers.IO) {
                    history.createRecord(
                        commandType = OmnipodCommandType.SET_BOLUS,
                        bolusRecord = BolusRecord(
                            requestedInsulinAmount,
                            bolusType
                        )
                    )
                },
                activeCommandEntry = { historyId ->
                    bolusHistoryId = historyId
                    podStateManager.createActiveCommand(
                        historyId,
                        requestedBolus = requestedInsulinAmount
                    )
                },
                command = omnipodManager.bolus(
                    requestedInsulinAmount,
                    confirmationBeeps = false,
                    completionBeeps = false
                ).asObservable().filter { podEvent -> podEvent.isCommandSent() }
                    .ignoreElements(),
                post = waitForBolusDeliveryToComplete(requestedInsulinAmount, bolusType) { bolusHistoryId }
                    .doOnSuccess { delivered ->
                        aapsLogger.info(LTag.PUMP, "Basal correction delivered: $delivered U")
                    }
                    .ignoreElement()
            ).doOnError { e ->
                aapsLogger.error(LTag.PUMP, "Basal correction delivery failed", e)
            }.toPumpEnactResultImpl()
        } finally {
            // A Stop that came during the correction was for it. It must not stop the next bolus.
            bolusCanceled = false
            bolusDeliveryInProgress = false
            podStateManager.basalCorrectionInProgress = false
        }
    }

    private fun observeDeliverySuspended(): Completable = Completable.defer {
        if (podStateManager.deliveryStatus == DeliveryStatus.SUSPENDED)
            Completable.complete()
        else {
            Completable.error(java.lang.IllegalStateException("Expected suspended delivery"))
        }
    }

    override fun isThisProfileSet(profile: PumpProfile): Boolean {
        if (!podStateManager.isActivationCompleted) {
            // prevent setBasal requests
            return true
        }
        // A pod that has a fault or is deactivated takes no basal any more. Answering "not set" here made the
        // keep-alive try a profile write every 5 minutes, which the pod refuses, and so a second alarm "Profile not
        // set in the pump" came on top of the fault. A deactivation whose answer was lost leaves the pod DEACTIVATED
        // and suspended, with the same result.
        if (podStateManager.isPodKaput) return true
        if (podStateManager.isSuspended) {
            // set new basal profile failed midway
            return false
        }
        val running = podStateManager.basalProgram
        val equal = (mapProfileToBasalProgram(profile, PumpType.OMNIPOD_DASH) == running)
        aapsLogger.info(LTag.PUMP, "set: $equal. profile=$profile, running=$running")
        return equal
    }

    /**
     * The 24 hourly rates the pod runs: the program it confirmed, each rate rounded to the nearest 0.05 U/h (#2454).
     * null without an activated pod or a confirmed program: the profile counts as it was sent.
     */
    override fun deliveredBasal(): List<Profile.ProfileValue>? =
        if (!podStateManager.isActivationCompleted) null
        else podStateManager.basalProgram?.hourlyRates()?.mapIndexed { hour, rate -> Profile.ProfileValue(T.hours(hour.toLong()).secs().toInt(), rate) }

    private val _lastDataTime = MutableStateFlow(0L)
    override val lastDataTime: StateFlow<Long> = _lastDataTime

    private val _lastBolusTime = MutableStateFlow<Long?>(null)
    override val lastBolusTime: StateFlow<Long?> = _lastBolusTime

    private val _lastBolusAmount = MutableStateFlow<PumpInsulin?>(null)
    override val lastBolusAmount: StateFlow<PumpInsulin?> = _lastBolusAmount

    override val baseBasalRate: PumpRate
        get() {
            val date = System.currentTimeMillis()
            val ret = podStateManager.basalProgram?.rateAt(date, podStateManager.timeZoneOffset) ?: 0.0
            aapsLogger.info(LTag.PUMP, "baseBasalRate: $ret at $date}")
            return PumpRate(
                if (podStateManager.alarmType != null) {
                    0.0
                } else
                    ret
            )
        }

    private val _reservoirLevel = MutableStateFlow(PumpInsulin(0.0))
    override val reservoirLevel: StateFlow<PumpInsulin> = _reservoirLevel

    // Omnipod Dash doesn't report its battery level
    override val batteryLevel: StateFlow<Int?> = MutableStateFlow(null)

    /**
     * Tells [OmnipodAlerts] what the pod reports now: its fault, its alert slots and whether it is suspended. Also ends
     * "delivery not confirmed" once no command waits for its confirmation any more.
     *
     * A fault first found while the pod is being deactivated does not ring: the user is already changing the pod. It
     * is still written to the history, because it tells why insulin stopped before the pod change.
     */
    private fun updateAlerts() {
        val deactivating = commandQueue.isCustomCommandInQueue(CommandDeactivatePod::class)
        val unannouncedFault = omnipodAlerts.update(
            PodAlertState(
                podId = podStateManager.uniqueId,
                activationComplete = podStateManager.isActivationCompleted,
                fault = if (podStateManager.podStatus == PodStatus.ALARM) podStateManager.alarmType ?: AlarmType.UNKNOWN else null,
                faultRef = podStateManager.pdmRef,
                activeSlots = podStateManager.activeAlerts ?: emptySet(),
                suspended = podStateManager.deliveryStatus == DeliveryStatus.SUSPENDED,
                deliveryChangeRunning = commandQueue.isRunning(Command.CommandType.BASAL_PROFILE) ||
                    commandQueue.isCustomCommandRunning(CommandHandleTimeChange::class) ||
                    commandQueue.isCustomCommandRunning(CommandResumeDelivery::class) ||
                    deactivating ||
                    podStateManager.timeChangeInProgress,
                deactivating = deactivating
            ),
            DashPodFaultTexts
        ) { slots -> commandQueue.customCommand(CommandSilenceAlerts(slots)).success }
        if (unannouncedFault != null) {
            val text = podFaultText() ?: unannouncedFault.toString()
            val serial = serialNumber()
            pluginScope.launch {
                try {
                    pumpSync.insertAnnouncement(error = text, pumpId = System.currentTimeMillis(), pumpType = PumpType.OMNIPOD_DASH, pumpSerial = serial)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    aapsLogger.error(LTag.PUMP, "Dash could not write the announcement of the fault found during deactivation", e)
                }
            }
        }
        if (podStateManager.activeCommand == null) omnipodAlerts.deliveryNotConfirmed(false)
    }

    private fun syncPumpFlows() {
        updateAlerts()
        _lastDataTime.value = podStateManager.lastUpdatedSystem
        _lastBolusTime.value = podStateManager.lastBolus?.startTime
        _lastBolusAmount.value = podStateManager.lastBolus?.requestedUnits?.let { PumpInsulin(it) }
        _reservoirLevel.value = if (podStateManager.activationProgress.isBefore(ActivationProgress.COMPLETED)) {
            PumpInsulin(0.0)
        } else {
            PumpInsulin(
                podStateManager.pulsesRemaining?.let {
                    it * PodConstants.POD_PULSE_BOLUS_UNITS
                } ?: RESERVOIR_OVER_50_UNITS_DEFAULT
            )
        }
    }

    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        // Insulin value must be greater than 0
        require(detailedBolusInfo.carbs == 0.0) { detailedBolusInfo.toString() }
        require(detailedBolusInfo.insulin > 0) { detailedBolusInfo.toString() }

        try {
            bolusDeliveryInProgress = true
            aapsLogger.info(LTag.PUMP, "Delivering treatment: $detailedBolusInfo $bolusCanceled")
            // Recompute the reservoir from the current pod state before the gate below. _reservoirLevel is otherwise
            // refreshed from another thread, after each answer of the pod, so right after a pod activation it can still
            // be its 0.0 init and the gate would falsely reject every bolus as "not enough insulin". podStateManager is
            // the source of truth here (a full pod → pulsesRemaining null → the 75.0 fallback in syncPumpFlows).
            syncPumpFlows()
            val requestedBolusAmount = detailedBolusInfo.insulin
            if (requestedBolusAmount > reservoirLevel.value.cU) {
                return pumpEnactResultProvider()
                    .success(false)
                    .enacted(false)
                    .bolusDelivered(0.0)
                    .comment(rh.gs(R.string.omnipod_dash_not_enough_insulin))
            }
            if (podStateManager.deliveryStatus?.bolusDeliveringActive() == true) {
                return pumpEnactResultProvider()
                    .success(false)
                    .enacted(false)
                    .bolusDelivered(0.0)
                    .comment(rh.gs(R.string.omnipod_dash_bolus_already_in_progress))
            }

            var deliveredBolusAmount = 0.0
            // The history entry of this bolus command. The pod state keeps the last bolus under the same id.
            var bolusHistoryId: Long? = null

            val bolusType = BolusType.fromBolusInfoBolusType(detailedBolusInfo.bolusType)
            val beepsConfigurationKey = if (bolusType == BolusType.SMB)
                OmnipodBooleanPreferenceKey.SmbBeepsEnabled
            else
                OmnipodBooleanPreferenceKey.BolusBeepsEnabled
            val bolusBeeps = preferences.get(beepsConfigurationKey)
            aapsLogger.info(
                LTag.PUMP,
                "deliverTreatment: requestedBolusAmount=$requestedBolusAmount"
            )
            val ret = executeProgrammingCommand(
                pre = observeDeliveryNotCanceled(),
                historyEntry = rxSingle(Dispatchers.IO) {
                    history.createRecord(
                        commandType = OmnipodCommandType.SET_BOLUS,
                        bolusRecord = BolusRecord(
                            requestedBolusAmount,
                            bolusType
                        )
                    )
                },
                activeCommandEntry = { historyId ->
                    bolusHistoryId = historyId
                    podStateManager.createActiveCommand(
                        historyId,
                        requestedBolus = requestedBolusAmount
                    )
                },
                command = omnipodManager.bolus(
                    detailedBolusInfo.insulin,
                    bolusBeeps,
                    bolusBeeps
                ).asObservable().filter { podEvent -> podEvent.isCommandSent() }
                    .concatMapCompletable { rxCompletable(Dispatchers.IO) { pumpSyncBolusStart(requestedBolusAmount, detailedBolusInfo.bolusType) } },
                post = waitForBolusDeliveryToComplete(requestedBolusAmount, bolusType) { bolusHistoryId }
                    .map {
                        deliveredBolusAmount = it
                        aapsLogger.info(LTag.PUMP, "deliverTreatment: deliveredBolusAmount=$deliveredBolusAmount")
                    }
                    .ignoreElement()
            ).doFinally {
                if (bolusType == BolusType.SMB) {
                    notifyUnconfirmed(
                        TextRef.AndroidRes(
                            R.string.smb_delivery_status_uncertain,
                            listOf(rh.gs(app.aaps.core.interfaces.R.string.format_insulin_units, requestedBolusAmount))
                        )
                    )
                } else {
                    notifyUnconfirmed(TextRef.AndroidRes(R.string.bolus_delivery_status_uncertain))
                }
            }.toSingle {
                // A pod in alarm that gave less than asked stopped the bolus on its own. What it gave is counted, but
                // the bolus is not a success. A bolus given in full before the alarm still is.
                val podStoppedBolus = podStateManager.isPodKaput &&
                    deliveredBolusAmount < requestedBolusAmount - PodConstants.POD_PULSE_BOLUS_UNITS / 2
                pumpEnactResultProvider().success(!podStoppedBolus).enacted(true).bolusDelivered(deliveredBolusAmount).also {
                    if (podStoppedBolus) it.comment(podFaultText() ?: "")
                }
            }.onErrorReturn { error ->
                // success if canceled
                pumpEnactResultProvider().success(bolusCanceled).enacted(false).also {
                    // The user is told why: without a reason the alarm has only the general bolus error text.
                    if (error is CommandNotTakenException) it.comment(rh.gs(R.string.omnipod_dash_bolus_not_taken))
                }
            }
                .blockingGet()
            aapsLogger.info(
                LTag.PUMP,
                "deliverTreatment result: $ret. " +
                    "deliveredBolusAmount=$deliveredBolusAmount. " +
                    "ret bolus=${ret.bolusDelivered}" +
                    "bolusCanceled=$bolusCanceled"
            )
            return ret
        } finally {
            bolusCanceled = false
            bolusDeliveryInProgress = false
        }
    }

    private fun observeDeliveryNotCanceled(): Completable = Completable.defer {
        if (bolusCanceled) {
            Completable.error(java.lang.IllegalStateException("Bolus canceled"))
        } else {
            Completable.complete()
        }
    }

    private fun updateBolusProgressDialog(msg: String, percent: Int) {
        bolusProgressData.updateProgress(percent, TextRef.Literal(msg))
    }

    /**
     * The pod answered, and it did not take the command: a pod with a fault, also one that AAPS has not seen yet, or a
     * command that never got to the pod. Nothing on the pod changed, and for a bolus no insulin was given. The message
     * is for the user.
     */
    private class CommandNotTakenException(message: String) : IllegalStateException(message)

    /**
     * @param bolusHistoryId the history entry of the bolus command that was sent. It is read late, because the entry is
     * made when the command runs.
     */
    private fun waitForBolusDeliveryToComplete(
        requestedBolusAmount: Double,
        bolusType: BolusType,
        bolusHistoryId: () -> Long?
    ): Single<Double> = Single.defer {

        if (bolusCanceled && podStateManager.activeCommand != null) {
            var errorGettingStatus: Throwable? = null
            for (tries in 1..BOLUS_RETRIES) {
                try {
                    getPodStatus().blockingAwait()
                    break
                } catch (err: Throwable) {
                    errorGettingStatus = err
                    aapsLogger.debug(LTag.PUMP, "waitForBolusDeliveryToComplete errorGettingStatus=$errorGettingStatus")
                    Thread.sleep(BOLUS_RETRY_INTERVAL_MS) // retry every 2 sec
                }
            }
            if (errorGettingStatus != null) {
                // requestedBolusAmount will be updated later, via pumpSync
                // This state is: cancellation requested and getPodStatus failed 5 times.
                return@defer Single.just(requestedBolusAmount)
            }
        }

        val estimatedDeliveryTimeSeconds = estimateBolusDeliverySeconds(requestedBolusAmount)
        aapsLogger.info(LTag.PUMP, "estimatedDeliveryTimeSeconds: $estimatedDeliveryTimeSeconds")
        var waited = 0
        while (waited < estimatedDeliveryTimeSeconds && !bolusCanceled) {
            waited += 1
            Thread.sleep(1000)
            if (bolusType == BolusType.SMB) {
                continue
            }
            bolusProgressData.updateProgress(
                delivered = PumpInsulin(
                    Round.roundTo(
                        (waited.toFloat() / estimatedDeliveryTimeSeconds) * requestedBolusAmount,
                        PodConstants.POD_PULSE_BOLUS_UNITS
                    )
                )
            )
        }

        (1..BOLUS_RETRIES).forEach { tryNumber ->
            updateBolusProgressDialog(rh.gs(R.string.checking_delivery_status), 100)

            val cmd = if (bolusCanceled)
                cancelBolus()
            else
                getPodStatus()

            var errorGettingStatus: Throwable? = null
            try {
                cmd.blockingAwait()
            } catch (e: Exception) {
                errorGettingStatus = e
                aapsLogger.debug(LTag.PUMP, "waitForBolusDeliveryToComplete errorGettingStatus=$errorGettingStatus")
                Thread.sleep(BOLUS_RETRY_INTERVAL_MS) // retry every 2 sec
            }
            if (errorGettingStatus != null) {
                return@forEach
            }
            val bolusDeliveringActive = podStateManager.deliveryStatus?.bolusDeliveringActive() == true

            if (bolusDeliveringActive) {
                // delivery not complete yet
                val remainingUnits = podStateManager.lastBolus!!.bolusUnitsRemaining
                bolusProgressData.updateProgress(delivered = PumpInsulin(requestedBolusAmount - remainingUnits))

                val sleepMillis = if (bolusCanceled)
                    BOLUS_RETRY_INTERVAL_MS
                else
                    estimateBolusDeliverySeconds(remainingUnits) * 1000L
                Thread.sleep(sleepMillis)
            } else {
                // delivery is complete. If pod is Kaput, we are handling this in getPodStatus
                // Only the record of this bolus counts: the last bolus in the pod state can be an earlier one.
                val bolus = podStateManager.lastBolus?.takeIf { it.historyId == bolusHistoryId() }
                val deliveredUnits = bolus?.deliveredUnits()
                if (deliveredUnits != null) return@defer Single.just(deliveredUnits)
                if (bolus == null && podStateManager.activeCommand == null) {
                    // The pod answered, the command waits for no answer any more, and there is no record of this
                    // bolus: the pod never took the command.
                    return@defer Single.error<Double>(CommandNotTakenException(rh.gs(R.string.omnipod_dash_bolus_not_taken)))
                }
                // The command is not confirmed yet, or the record of this bolus has no amount yet (it was made with a
                // count of the pod that could not be used, see createLastBolus). The next read settles it.
            }
        }
        Single.just(requestedBolusAmount) // will be updated later!
    }

    private fun cancelBolus(): Completable {
        val bolusBeeps = preferences.get(OmnipodBooleanPreferenceKey.BolusBeepsEnabled)
        return executeProgrammingCommand(
            historyEntry = rxSingle(Dispatchers.IO) { history.createRecord(commandType = OmnipodCommandType.CANCEL_BOLUS) },
            command = omnipodManager.stopBolus(bolusBeeps).asObservable().ignoreElements(),
            checkNoActiveCommand = false,
            // The answer says what the pod gave, also when it did not take the stop: a pod with a fault has ended the bolus
            failWhenNotTaken = false
        )
    }

    private fun estimateBolusDeliverySeconds(requestedBolusAmount: Double): Long {
        return ceil(requestedBolusAmount / PodConstants.POD_PULSE_BOLUS_UNITS).toLong() * 2 + 3
    }

    // Takes BS.Type, not BolusType: a BASAL_CORRECTION has no BS.Type and must never be synced as a
    // bolus, and a null type here would be stored as NORMAL.
    private suspend fun pumpSyncBolusStart(
        requestedBolusAmount: Double,
        bolusType: BS.Type
    ): Boolean {
        require(requestedBolusAmount > 0) { "requestedBolusAmount has to be positive" }

        val activeCommand = podStateManager.activeCommand
        if (activeCommand == null) {
            throw IllegalArgumentException(
                "No active command or illegal podEvent: " +
                    "activeCommand=$activeCommand"
            )
        }
        val historyEntry = history.getById(activeCommand.historyId)
        val ret = pumpSync.syncBolusWithPumpId(
            timestamp = historyEntry.createdAt,
            amount = PumpInsulin(requestedBolusAmount),
            type = bolusType,
            pumpId = historyEntry.pumpId(),
            pumpType = PumpType.OMNIPOD_DASH,
            pumpSerial = serialNumber()
        )
        aapsLogger.debug(LTag.PUMP, "pumpSyncBolusStart: $ret")
        return ret
    }

    override fun stopBolusDelivering() {
        aapsLogger.info(LTag.PUMP, "stopBolusDelivering called")
        if (bolusDeliveryInProgress) {
            bolusCanceled = true
        }
    }

    override suspend fun setTempBasalAbsolute(
        absoluteRate: Double,
        durationInMinutes: Int,
        enforceNew: Boolean,
        tbrType: PumpSync.TemporaryBasalType
    ): PumpEnactResult {
        val tempBasalBeeps = hasTempBasalBeepEnabled()
        aapsLogger.info(
            LTag.PUMP,
            "setTempBasalAbsolute: " +
                "duration=$durationInMinutes min :: " +
                "rate=$absoluteRate U/h :: " +
                "enforce=$enforceNew ::" +
                "tbrType=$tbrType"
        )

        val ret = executeProgrammingCommand(
            pre = observeNoActiveTempBasal(),
            historyEntry = rxSingle(Dispatchers.IO) {
                history.createRecord(
                    commandType = OmnipodCommandType.SET_TEMPORARY_BASAL,
                    tempBasalRecord = TempBasalRecord(duration = durationInMinutes, rate = absoluteRate)
                )
            },
            activeCommandEntry = { historyId ->
                podStateManager.createActiveCommand(
                    historyId,
                    tempBasal = OmnipodDashPodStateManager.TempBasal(
                        startTime = System.currentTimeMillis(),
                        rate = absoluteRate,
                        durationInMinutes = durationInMinutes.toShort(),
                    )
                )
            },
            command = omnipodManager.setTempBasal(
                absoluteRate,
                durationInMinutes.toShort(),
                tempBasalBeeps
            ).asObservable()
                .filter { podEvent -> podEvent.isCommandSent() }
                .concatMapCompletable { rxCompletable(Dispatchers.IO) { pumpSyncTempBasal(absoluteRate, durationInMinutes.toLong(), tbrType) } },
        ).doOnComplete {
            notifyUnconfirmed(TextRef.AndroidRes(R.string.setting_temp_basal_might_have_basal_failed))
        }.andThen(failTempBasalWhenUnconfirmed()).toPumpEnactResultImpl()

        if (ret.success && ret.enacted) {
            ret.isPercent(false).absolute(absoluteRate).duration(durationInMinutes)
        }
        aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute: result=$ret")
        return ret
    }

    /**
     * The pod did not confirm the temp basal, so the driver does not know if it runs. That is not a success: the next
     * status read finds out, and the caller may try again. The same rule as for a basal profile, see [failWhenUnconfirmed].
     */
    private fun failTempBasalWhenUnconfirmed(): Completable =
        failWhenNotConfirmed(rh.gs(R.string.setting_temp_basal_might_have_basal_failed))

    /**
     * Ends a command with a failure when the pod did not confirm it. A command with no answer is not a success: the
     * driver does not know if the pod ran it. The status read that is queued for it finds out.
     *
     * @param message what the result tells the caller
     */
    private fun failWhenNotConfirmed(message: String): Completable = Completable.defer {
        if (podStateManager.activeCommand != null) {
            Completable.error(IllegalStateException(message))
        } else {
            Completable.complete()
        }
    }

    private suspend fun pumpSyncTempBasal(
        absoluteRate: Double,
        durationInMinutes: Long,
        tbrType: PumpSync.TemporaryBasalType
    ): Boolean {
        val activeCommand = podStateManager.activeCommand
        if (activeCommand == null) {
            throw IllegalArgumentException(
                "No active command: " +
                    "activeCommand=$activeCommand"
            )
        }
        val historyEntry = history.getById(activeCommand.historyId)
        aapsLogger.debug(
            LTag.PUMP,
            "pumpSyncTempBasal: absoluteRate=$absoluteRate, durationInMinutes=$durationInMinutes pumpId=${historyEntry.pumpId()}"
        )
        val ret = pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = historyEntry.createdAt,
            rate = PumpRate(absoluteRate),
            duration = T.mins(durationInMinutes).msecs(),
            isAbsolute = true,
            type = tbrType,
            pumpId = historyEntry.pumpId(),
            pumpType = PumpType.OMNIPOD_DASH,
            pumpSerial = serialNumber()
        )
        if (tbrType == PumpSync.TemporaryBasalType.PUMP_SUSPEND) {
            podStateManager.updateBasalExpected(historyEntry.createdAt)
            podStateManager.tempBasal = OmnipodDashPodStateManager.TempBasal(
                historyEntry.createdAt, absoluteRate, durationInMinutes.toShort()
            )
        }
        aapsLogger.debug(LTag.PUMP, "pumpSyncTempBasal: $ret")
        return ret
    }

    private fun observeNoActiveTempBasal(): Completable {
        return Completable.defer {
            if (podStateManager.deliveryStatus?.tempBasalActive() == false) {
                // TODO: what happens if we try to cancel nonexistent temp basal?
                aapsLogger.info(LTag.PUMP, "No temporary basal to cancel")
                Completable.complete()
            } else {
                // enforceNew == true
                aapsLogger.info(LTag.PUMP, "Canceling existing temp basal")
                executeProgrammingCommand(
                    historyEntry = rxSingle(Dispatchers.IO) { history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL) },
                    command = omnipodManager.stopTempBasal(hasTempBasalBeepEnabled()).asObservable().ignoreElements(),
                    // The new temp basal decides: a temp basal that ended by itself meanwhile needs no cancel
                    failWhenNotTaken = false
                ).doOnComplete {
                    notifyUnconfirmed(TextRef.AndroidRes(R.string.cancelling_temp_basal_might_have_failed))
                }
            }
        }
    }

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult =
        error("Pump doesn't support percent basal rate")

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult {
        // TODO i18n
        return pumpEnactResultProvider().success(false).enacted(false)
            .comment("Omnipod Dash driver does not support extended boluses")
    }

    private fun hasTempBasalBeepEnabled(): Boolean =
        preferences.get(OmnipodBooleanPreferenceKey.TbrBeepsEnabled)

    private fun hasBasalBeepEnabled(): Boolean =
        preferences.get(OmnipodBooleanPreferenceKey.BasalBeepsEnabled)

    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        if (!podStateManager.tempBasalActive &&
            pumpSync.expectedPumpState().temporaryBasal == null
        ) {
            // nothing to cancel
            return pumpEnactResultProvider().success(true).enacted(false)
        }

        return executeProgrammingCommand(
            historyEntry = rxSingle(Dispatchers.IO) { history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL) },
            command = omnipodManager.stopTempBasal(hasTempBasalBeepEnabled()).asObservable().ignoreElements(),
        ).doOnComplete {
            notifyUnconfirmed(TextRef.AndroidRes(R.string.cancel_temp_basal_result_is_uncertain))
        }.andThen(failWhenNotConfirmed(rh.gs(R.string.cancel_temp_basal_result_is_uncertain))).toPumpEnactResultImpl()
    }

    /**
     * The pod did not confirm the command that just ran: "delivery not confirmed" rings until a status read confirms
     * or denies it ([updateAlerts] ends it when no command waits any more).
     */
    private fun notifyUnconfirmed(text: TextRef) {
        if (podStateManager.activeCommand != null) {
            aapsLogger.debug(LTag.PUMP, "Unconfirmed command: ${podStateManager.activeCommand}")
            omnipodAlerts.deliveryNotConfirmed(true, text)
        }
    }

    private fun Completable.toPumpEnactResultImpl(): PumpEnactResult {
        return this.toSingleDefault(pumpEnactResultProvider().success(true).enacted(true))
            .doOnError { throwable ->
                aapsLogger.error(LTag.PUMP, "toPumpEnactResult, error executing command: $throwable")
            }
            // Carry the failure reason (e.g. failWhenUnconfirmed's specific string) into comment so the central
            // CoreAlert.PROFILE_UPDATE_FAILED handler surfaces it instead of the generic fallback.
            .onErrorReturn { throwable -> pumpEnactResultProvider().success(false).enacted(false).comment(throwable.message ?: "") }
            .blockingGet()
    }

    override suspend fun cancelExtendedBolus(): PumpEnactResult {
        // TODO i18n
        return pumpEnactResultProvider().success(false).enacted(false)
            .comment("Omnipod Dash driver does not support extended boluses")
    }

    override val pumpDescription: PumpDescription = Companion.pumpDescription
    override fun manufacturer(): ManufacturerType = ManufacturerType.Insulet
    override fun model(): PumpType = pumpDescription.pumpType
    override fun serialNumber(): String = podStateManager.uniqueId?.toString() ?: Constants.PUMP_SERIAL_FOR_FAKE_TBR
    override val isFakingTempsByExtendedBoluses: Boolean = false

    override suspend fun loadTDDs(): PumpEnactResult =
        pumpEnactResultProvider().success(false).enacted(false)
            .comment("Omnipod Dash driver does not support TDD")

    override fun canHandleDST(): Boolean = !isInitialized() || podStateManager.timeZoneOffset != null

    override fun isLoopInvocationAllowed(value: Constraint<Boolean>): Constraint<Boolean> {
        if (isInitialized() && (timeCorrectionNeeded() || timeChangeHandler.isInProgress())) {
            value.set(false, rh.gs(CommonR.string.omnipod_common_loop_waiting_for_time_update), this)
        }
        return value
    }
    override fun executeCustomCommand(customCommand: CustomCommand): PumpEnactResult {
        return when (customCommand) {
            is CommandSilenceAlerts            ->
                silenceAlerts(customCommand.alertTypes)

            is CommandResumeDelivery           ->
                runBlocking { resumeDelivery() }.also { queueStatusReadWhenLeftStopped() }

            is CommandDeactivatePod            ->
                deactivatePod()

            is CommandInitializePod            ->
                initializePod()

            is CommandInsertCannula            ->
                insertCannula()

            is CommandHandleTimeChange         ->
                runBlocking { handleTimeChange(customCommand.requestedByUser) }.also { queueStatusReadWhenLeftStopped() }

            is CommandUpdateAlertConfiguration ->
                updateAlertConfiguration()

            is CommandPlayTestBeep             ->
                playTestBeep()

            is CommandDisableSuspendAlerts     ->
                disableSuspendAlerts()

            is CommandDeliverBasalCorrection   ->
                deliverBasalCorrection()

            else                               -> {
                aapsLogger.warn(LTag.PUMP, "Unsupported custom command: " + customCommand.javaClass.name)
                pumpEnactResultProvider().success(false).enacted(false).comment(
                    rh.gs(
                        TextRef.AndroidRes(app.aaps.pump.omnipod.common.R.string.omnipod_common_error_unsupported_custom_command),
                        customCommand.javaClass.name
                    )
                )
            }
        }
    }

    /** Silences [alertTypes] on the pod, or every active slot when null. A slot the pod does not hold is left out. */
    private fun silenceAlerts(alertTypes: Set<AlertType>?): PumpEnactResult {
        val active = podStateManager.activeAlerts ?: emptySet()
        return (alertTypes?.intersect(active) ?: active).takeIf { it.isNotEmpty() }?.let {
            executeProgrammingCommand(
                historyEntry = rxSingle(Dispatchers.IO) { history.createRecord(commandType = OmnipodCommandType.ACKNOWLEDGE_ALERTS) },
                command = omnipodManager.silenceAlerts(it).asObservable().ignoreElements(),
                post = failWhenNotConfirmed(rh.gs(R.string.command_not_confirmed)),
            ).toPumpEnactResultImpl()
        } ?: pumpEnactResultProvider().success(false).enacted(false).comment("No active alerts") // TODO i18n
    }

    private fun disableSuspendAlerts(): PumpEnactResult {
        val alerts = listOf(
            AlertConfiguration(
                AlertType.SUSPEND_ENDED,
                enabled = false,
                durationInMinutes = 0,
                autoOff = false,
                AlertTrigger.TimerTrigger(
                    0
                ),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.EVERY_MINUTE_AND_EVERY_15_MIN
            ),
        )
        val ret = executeProgrammingCommand(
            historyEntry = rxSingle(Dispatchers.IO) { history.createRecord(OmnipodCommandType.CONFIGURE_ALERTS) },
            command = omnipodManager.programAlerts(alerts).asObservable().ignoreElements(),
            post = failWhenNotConfirmed(rh.gs(R.string.command_not_confirmed)),
        ).toPumpEnactResultImpl()
        if (ret.success && ret.enacted) {
            podStateManager.suspendAlertsEnabled = false
        }
        return ret
    }

    private suspend fun resumeDelivery(): PumpEnactResult {
        return pumpSync.expectedPumpState().profile?.let {
            executeProgrammingCommand(
                pre = observeDeliverySuspended(),
                historyEntry = rxSingle(Dispatchers.IO) { history.createRecord(OmnipodCommandType.RESUME_DELIVERY, basalProfileRecord = BasalValuesRecord(it.getBasalValues().toList())) },
                command = omnipodManager.setBasalProgram(mapProfileToBasalProgram(it, PumpType.OMNIPOD_DASH), hasBasalBeepEnabled()).asObservable()
                    .ignoreElements(),
                post = failWhenNotConfirmed(rh.gs(R.string.unconfirmed_resumedelivery_command_please_refresh_pod_status)),
            ).doFinally {
                notifyUnconfirmed(TextRef.AndroidRes(R.string.unconfirmed_resumedelivery_command_please_refresh_pod_status))
            }.toPumpEnactResultImpl()
        } ?: pumpEnactResultProvider().success(false).enacted(false).comment("No profile active") // TODO i18n
    }

    /**
     * The error as the pod link gave it. RxJava's blockingAwait puts a checked exception into a RuntimeException of its
     * own, and the text for the user is chosen by the type of the error.
     */
    private fun Throwable.withoutRxWrapper(): Throwable =
        cause.takeIf { this::class == RuntimeException::class } ?: this

    /** The first part of the activation: pair the pod and prime it. Run by the queue, for the wizard. */
    private fun initializePod(): PumpEnactResult {
        val lowReservoirAlertEnabled = preferences.get(OmnipodBooleanPreferenceKey.LowReservoirAlert)
        val lowReservoirAlertUnits = preferences.get(OmnipodIntPreferenceKey.LowReservoirAlertUnits)
        val lowReservoirAlertTrigger = if (lowReservoirAlertEnabled) {
            AlertTrigger.ReservoirVolumeTrigger((lowReservoirAlertUnits * 10).toShort())
        } else
            null
        return try {
            omnipodManager.activatePodPart1(lowReservoirAlertTrigger).asObservable()
                .ignoreElements()
                .andThen(Completable.fromAction { podStateManager.updateLowReservoirAlertSettings(lowReservoirAlertEnabled, lowReservoirAlertUnits) })
                .andThen(
                    rxSingle(Dispatchers.IO) {
                        history.createRecord(
                            OmnipodCommandType.INITIALIZE_POD,
                            initialResult = InitialResult.SENT,
                            resolveResult = ResolvedResult.SUCCESS,
                            resolvedAt = System.currentTimeMillis(),
                        )
                    }.ignoreElement()
                )
                .blockingAwait()
            aapsLogger.debug(LTag.PUMP, "Pod activation part 1 completed")
            pumpEnactResultProvider().success(true).enacted(true)
        } catch (throwable: Exception) {
            aapsLogger.error(LTag.PUMP, "Error in Pod activation part 1", throwable)
            pumpEnactResultProvider().success(false).enacted(false).comment(I8n.textFromException(throwable.withoutRxWrapper(), rh))
        }
    }

    /**
     * The second part of the activation: set the basal program and insert the cannula. Run by the queue, for the
     * wizard. When it is done the pod is the pump AAPS counts from.
     */
    private fun insertCannula(): PumpEnactResult {
        val expirationReminderEnabled = preferences.get(OmnipodBooleanPreferenceKey.ExpirationReminder)
        val expirationReminderHours = preferences.get(OmnipodIntPreferenceKey.ExpirationReminderHours)
        val expirationReminderHoursBeforeShutdown = if (expirationReminderEnabled) expirationReminderHours.toLong() else null
        val expirationAlarmEnabled = preferences.get(OmnipodBooleanPreferenceKey.ExpirationAlarm)
        val expirationAlarmHours = preferences.get(OmnipodIntPreferenceKey.ExpirationAlarmHours)
        val expirationAlarmHoursBeforeShutdown = if (expirationAlarmEnabled) expirationAlarmHours.toLong() else null

        return try {
            val profile = runBlocking { pumpSync.expectedPumpState() }.profile
                ?: throw IllegalStateException("No profile set")
            val basalProgram = mapProfileToBasalProgram(profile, PumpType.OMNIPOD_DASH)
            aapsLogger.debug(LTag.PUMPCOMM, "Mapped profile to basal program. profile=$profile, basalProgram=$basalProgram")
            omnipodManager.activatePodPart2(basalProgram, expirationReminderHoursBeforeShutdown, expirationAlarmHoursBeforeShutdown).asObservable()
                .ignoreElements()
                .andThen(Completable.fromAction { podStateManager.updateExpirationAlertSettings(expirationReminderEnabled, expirationReminderHours, expirationAlarmEnabled, expirationAlarmHours) })
                .andThen(
                    rxSingle(Dispatchers.IO) {
                        history.createRecord(
                            OmnipodCommandType.INSERT_CANNULA,
                            basalProfileRecord = BasalValuesRecord(profile.getBasalValues().toList()),
                            initialResult = InitialResult.SENT,
                            resolveResult = ResolvedResult.SUCCESS,
                            resolvedAt = System.currentTimeMillis(),
                        )
                    }.ignoreElement()
                )
                .blockingAwait()
            aapsLogger.debug(LTag.PUMP, "Pod activation part 2 completed")
            podStateManager.basalProgram = basalProgram
            runBlocking {
                pumpSync.syncStopTemporaryBasalWithPumpId(
                    timestamp = System.currentTimeMillis(),
                    endPumpId = System.currentTimeMillis(),
                    pumpType = PumpType.OMNIPOD_DASH,
                    pumpSerial = Constants.PUMP_SERIAL_FOR_FAKE_TBR
                )
                pumpSync.connectNewPump()
                pumpSync.insertTherapyEventIfNewWithTimestamp(
                    timestamp = System.currentTimeMillis(),
                    type = TE.Type.CANNULA_CHANGE,
                    pumpType = PumpType.OMNIPOD_DASH,
                    pumpSerial = podStateManager.uniqueId?.toString() ?: "n/a"
                )
                pumpSync.insertTherapyEventIfNewWithTimestamp(
                    timestamp = System.currentTimeMillis(),
                    type = TE.Type.INSULIN_CHANGE,
                    pumpType = PumpType.OMNIPOD_DASH,
                    pumpSerial = podStateManager.uniqueId?.toString() ?: "n/a"
                )
            }
            notificationManager.dismiss(NotificationId.OMNIPOD_POD_NOT_ATTACHED)
            // The pod is active now. A status read takes the reservoir away from its 0.0 start value at once;
            // without it the value stays wrong, also for the bolus and basal checks that read it, until the loop
            // reads the pod. Queued here, before this command ends.
            // Queue-worker deadlock guard — don't unwrap the .launch. See CommandQueue kdoc.
            pluginScope.launch(start = CoroutineStart.UNDISPATCHED) {
                commandQueue.readStatus(rh.gs(CommonR.string.omnipod_common_pod_activation_wizard_pod_activated_title))
            }
            pumpEnactResultProvider().success(true).enacted(true)
        } catch (throwable: Exception) {
            aapsLogger.error(LTag.PUMP, "Error in Pod activation part 2", throwable)
            pumpEnactResultProvider().success(false).enacted(false).comment(I8n.textFromException(throwable.withoutRxWrapper(), rh))
        }
    }

    private fun deactivatePod(): PumpEnactResult {
        var success = true
        val ret = executeProgrammingCommand(
            historyEntry = rxSingle(Dispatchers.IO) { history.createRecord(OmnipodCommandType.DEACTIVATE_POD) },
            command = omnipodManager.deactivatePod().asObservable().ignoreElements(),
            checkNoActiveCommand = false,
            // No status read first: a pod with a fault answers it with its alarm, and the deactivation must still go out.
            avoidSequenceClash = false,
            // A pod with a fault can answer with its alarm only. It has stopped for good, and the user takes it off.
            failWhenNotTaken = false
        ).doOnComplete {
            if (podStateManager.activeCommand != null) {
                success = false
            } else {
                removePod()
            }
        }.toPumpEnactResultImpl()
        if (!success) {
            ret.success(false)
        }
        return ret
    }

    private suspend fun handleTimeChange(requestedByUser: Boolean): PumpEnactResult {
        if (!requestedByUser) {
            getPodStatus().await()
            if (!timeCorrectionNeeded() || !canCorrectTime()) {
                aapsLogger.info(LTag.PUMP, "Deferring automatic pod time update")
                return pumpEnactResultProvider().success(true).enacted(false)
            }
        }
        return pumpSync.expectedPumpState().profile?.let {
            // Persisted before suspending, so a crash mid-correction can still resume it after restart
            // even though the pod now looks suspended. Any active temp basal is lost here, the same way
            // the Medtrum driver accepts one may be cancelled by its own time update: the loop sets a
            // new one next cycle, this driver does not reconstruct the old one.
            podStateManager.timeChangeInProgress = true
            setNewBasalProfile(it, OmnipodCommandType.SET_TIME)
        } ?: pumpEnactResultProvider().success(false).enacted(false).comment("No profile active")
    }

    private fun updateAlertConfiguration(): PumpEnactResult {

        val expirationReminderEnabled = preferences.get(OmnipodBooleanPreferenceKey.ExpirationReminder)
        val expirationReminderHours = preferences.get(OmnipodIntPreferenceKey.ExpirationReminderHours)
        val expirationAlarmEnabled = preferences.get(OmnipodBooleanPreferenceKey.ExpirationAlarm)
        val expirationAlarmHours = preferences.get(OmnipodIntPreferenceKey.ExpirationAlarmHours)
        val lowReservoirAlertEnabled = preferences.get(OmnipodBooleanPreferenceKey.LowReservoirAlert)
        val lowReservoirAlertUnits = preferences.get(OmnipodIntPreferenceKey.LowReservoirAlertUnits)

        when {
            podStateManager.sameAlertSettings(
                expirationReminderEnabled,
                expirationReminderHours,
                expirationAlarmEnabled,
                expirationAlarmHours,
                lowReservoirAlertEnabled,
                lowReservoirAlertUnits
            )                             -> {
                aapsLogger.debug(LTag.PUMP, "Ignoring updateAlertConfiguration because the settings did not change")
                return pumpEnactResultProvider().success(true).enacted(false)
            }

            !podStateManager.isPodRunning -> {
                aapsLogger.debug(LTag.PUMP, "Ignoring updateAlertConfiguration because there is no active pod")
                return pumpEnactResultProvider().success(true).enacted(false)
            }
        }

        val alerts = alertConfigurations(
            podLifeLeft = Duration.ofMillis(podStateManager.expiry!! - System.currentTimeMillis()),
            expirationReminderEnabled = expirationReminderEnabled,
            expirationReminderHours = expirationReminderHours,
            expirationAlarmEnabled = expirationAlarmEnabled,
            expirationAlarmHours = expirationAlarmHours,
            lowReservoirAlertEnabled = lowReservoirAlertEnabled,
            lowReservoirAlertUnits = lowReservoirAlertUnits
        )

        return executeProgrammingCommand(
            historyEntry = rxSingle(Dispatchers.IO) { history.createRecord(OmnipodCommandType.CONFIGURE_ALERTS) },
            command = omnipodManager.programAlerts(alerts).asObservable().ignoreElements(),
            // The settings are stored as the pod's only when the pod confirmed them. Stored without that, they would
            // count as written, and the command would never be sent again.
            post = failWhenNotConfirmed(rh.gs(R.string.command_not_confirmed)).andThen(
                Completable.fromAction {
                    podStateManager.updateExpirationAlertSettings(
                        expirationReminderEnabled,
                        expirationReminderHours,
                        expirationAlarmEnabled,
                        expirationAlarmHours
                    )
                }
            ).andThen(
                Completable.fromAction {
                    podStateManager.updateLowReservoirAlertSettings(
                        lowReservoirAlertEnabled,
                        lowReservoirAlertUnits
                    )
                }
            ).doOnComplete { alertSettingsSentAgain = 0 }
        ).toPumpEnactResultImpl()
    }

    /**
     * Sends the alert settings once more after a status read settled an alert command.
     *
     * The settings are stored as the pod's only when the pod confirms them inside the command that sends them. A
     * command that a status read settles later stores nothing, whether the pod took it or not. Sent again, the command
     * does nothing when the pod already has the settings the user chose. The count stops the driver from asking a pod
     * without end when it never takes the command. A change of a setting sends the settings anyway, and starts the
     * count again.
     */
    private fun sendAlertSettingsAgainWhenSettledLate() {
        val confirmedInsideItsCommand = commandQueue.isCustomCommandRunning(CommandUpdateAlertConfiguration::class) ||
            commandQueue.isCustomCommandRunning(CommandDisableSuspendAlerts::class)
        if (confirmedInsideItsCommand) return
        if (alertSettingsSentAgain >= MAX_ALERT_SETTINGS_SENT_AGAIN) {
            aapsLogger.warn(LTag.PUMP, "The alert settings were sent again $alertSettingsSentAgain times, not sending them again")
            return
        }
        alertSettingsSentAgain++
        // Queue-worker deadlock guard — don't unwrap the .launch. See CommandQueue kdoc.
        // UNDISPATCHED: the command is in the queue before this one ends.
        pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.customCommand(CommandUpdateAlertConfiguration()) }
    }

    /**
     * The alerts of the pod as the settings ask for them, for a pod that has [podLifeLeft] to run.
     *
     * An alert whose time is over cannot be set: its timer would be a negative number. It goes to the pod as off,
     * and the other alerts of the same command are still saved. The low reservoir alert does not depend on the time.
     */
    @VisibleForTesting
    internal fun alertConfigurations(
        podLifeLeft: Duration,
        expirationReminderEnabled: Boolean,
        expirationReminderHours: Int,
        expirationAlarmEnabled: Boolean,
        expirationAlarmHours: Int,
        lowReservoirAlertEnabled: Boolean,
        lowReservoirAlertUnits: Int
    ): List<AlertConfiguration> {
        val expiryReminderDelay = podLifeLeft.minus(Duration.ofHours(expirationReminderHours.toLong()))
        // expiry Alarm Delay, add 8 hours (grace period)
        val expiryAlarmDelay = podLifeLeft.minus(Duration.ofHours(expirationAlarmHours.toLong())).plus(Duration.ofHours(8))
        val expiryImminentDelay = podLifeLeft.minus(Duration.ofHours(POD_EXPIRATION_IMMINENT_ALERT_HOURS_REMAINING)).plus(Duration.ofHours(8))
        val reminderActive = expirationReminderEnabled && !expiryReminderDelay.isNegative
        val alarmActive = expirationAlarmEnabled && !expiryAlarmDelay.isNegative
        val imminentActive = expirationAlarmEnabled && !expiryImminentDelay.isNegative
        if (expirationReminderEnabled != reminderActive || expirationAlarmEnabled != (alarmActive && imminentActive)) {
            aapsLogger.warn(
                LTag.PUMPBTCOMM,
                "updateAlertConfiguration: the time is over for expiryAlertDuration=$expiryReminderDelay expiryAlarmDuration=$expiryAlarmDelay expiryImminentDuration=$expiryImminentDelay"
            )
        }
        return listOf(
            AlertConfiguration(
                AlertType.LOW_RESERVOIR,
                enabled = lowReservoirAlertEnabled,
                durationInMinutes = 0,
                autoOff = false,
                AlertTrigger.ReservoirVolumeTrigger((lowReservoirAlertUnits * 10).toShort()),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.XXX
            ),
            AlertConfiguration(
                AlertType.USER_SET_EXPIRATION,
                enabled = reminderActive,
                durationInMinutes = 0,
                autoOff = false,
                AlertTrigger.TimerTrigger(if (reminderActive) expiryReminderDelay.toMinutes().toShort() else 0),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.EVERY_MINUTE_AND_EVERY_15_MIN
            ),
            AlertConfiguration(
                AlertType.EXPIRATION,
                enabled = alarmActive,
                durationInMinutes = (expirationAlarmHours - 1).toLong().hours.inWholeMinutes.toShort(),
                autoOff = false,
                AlertTrigger.TimerTrigger(if (alarmActive) expiryAlarmDelay.toMinutes().toShort() else 0),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.XXX3
            ),
            AlertConfiguration(
                AlertType.EXPIRATION_IMMINENT,
                enabled = imminentActive,
                durationInMinutes = 0,
                autoOff = false,
                AlertTrigger.TimerTrigger(if (imminentActive) expiryImminentDelay.toMinutes().toShort() else 0),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.XXX3
            )
        )
    }

    private fun playTestBeep(): PumpEnactResult {
        return executeProgrammingCommand(
            historyEntry = rxSingle(Dispatchers.IO) { history.createRecord(OmnipodCommandType.PLAY_TEST_BEEP) },
            command = omnipodManager.playBeep(BeepType.LONG_SINGLE_BEEP).asObservable().ignoreElements(),
            // A beep the pod did not confirm, or refused, is not a success: the screen then says that it failed.
            post = failWhenNotConfirmed(rh.gs(R.string.command_not_confirmed)),
        ).toPumpEnactResultImpl()
    }

    override suspend fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) {
        aapsLogger.info(LTag.PUMP, "Checking pod time after ${timeChangeType.name}")
        checkTimeChange()
    }

    private fun timeCorrectionNeeded(): Boolean = OmnipodTimeChange.needsCorrection(
        podStateManager.timeZoneOffset, PodTimeZone.now().offset, podStateManager.timeChangeInProgress
    )

    private fun canCorrectTime(): Boolean = OmnipodTimeChange.canProgram(
        isInitialized(),
        podStateManager.isSuspended,
        bolusDeliveryInProgress || podStateManager.deliveryStatus?.bolusDeliveringActive() == true ||
            podStateManager.lastBolus?.deliveryComplete == false,
        podStateManager.activeCommand != null,
        podStateManager.timeChangeInProgress
    )

    @VisibleForTesting
    internal suspend fun checkTimeChange() {
        if (!timeCorrectionNeeded()) {
            // Also covers a manual command having fixed it outside this polling loop.
            omnipodAlerts.timeDifference(false)
            return
        }
        if (!canCorrectTime() || omnipodManager.isActivationRunning ||
            commandQueue.isCustomCommandInQueue(CommandHandleTimeChange::class) ||
            commandQueue.isCustomCommandInQueue(CommandSuspendDelivery::class) ||
            commandQueue.isCustomCommandInQueue(CommandDeactivatePod::class) ||
            !timeChangeHandler.tryStart(System.nanoTime() / 1000000)
        ) return
        try {
            val result = commandQueue.customCommand(CommandHandleTimeChange(false))
            if (!result.success) {
                notifyTimeChangeFailure(result.comment)
            } else if (!timeCorrectionNeeded()) {
                omnipodAlerts.timeDifference(false)
                notificationManager.post(
                    NotificationId.TIME_OR_TIMEZONE_CHANGE,
                    TextRef.AndroidRes(CommonR.string.omnipod_common_confirmation_time_on_pod_updated),
                    validMinutes = 60
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notifyTimeChangeFailure(e.message)
        } finally {
            timeChangeHandler.finish(System.nanoTime() / 1000000)
        }
    }

    private fun notifyTimeChangeFailure(reason: String?) {
        aapsLogger.error(LTag.PUMP, "Automatic Dash time update failed: $reason")
        // One condition alert: raising it again on each retry does not ring again. It ends when the time is right.
        omnipodAlerts.timeDifference(true)
    }

    /**
     * Runs a programming command: sends it, reads from the answer if the pod took it, and then runs [post].
     *
     * @param failWhenNotTaken the command fails with a [CommandNotTakenException] when the pod answered and did not take
     * it, and [post] does not run. Without this a pod with a new fault would report a success for what it refused: the
     * command is not open any more, so it does not count as unconfirmed.
     */
    private fun executeProgrammingCommand(
        pre: Completable = Completable.complete(),
        historyEntry: Single<Long>,
        activeCommandEntry: (historyId: Long) -> OmnipodDashPodStateManager.ActiveCommand =
            { historyId -> podStateManager.createActiveCommand(historyId) },
        command: Completable,
        post: Completable = Completable.complete(),
        checkNoActiveCommand: Boolean = true,
        avoidSequenceClash: Boolean = true,
        failWhenNotTaken: Boolean = true
    ): Completable {
        var denied = false
        return Completable.concat(
            listOf(
                pre,
                if (checkNoActiveCommand)
                    Completable.fromAction { podStateManager.requireNoActiveCommand() }
                else
                    Completable.complete(),
                if (avoidSequenceClash) avoidSequenceClash() else Completable.complete(),
                historyEntry
                    .map { activeCommandEntry(it) }
                    .ignoreElement(),
                command.doOnError {
                    podStateManager.activeCommand?.sendError = it
                    aapsLogger.error(LTag.PUMP, "Error executing command", it)
                }.onErrorComplete(),
                // No check for an open command here: the command made one just before, so a missing one is an error.
                rxCompletable(Dispatchers.IO) { history.updateFromState(podStateManager) },
                confirmActiveCommand(onDenied = { denied = true }),
                verifyPumpState(),
                queueStatusReadWhenUnconfirmed(),
                checkPodKaput(),
                refreshOverview(),
                Completable.defer {
                    if (denied && failWhenNotTaken) Completable.error(CommandNotTakenException(podFaultText() ?: rh.gs(R.string.command_not_taken)))
                    else Completable.complete()
                },
                post,
            )
        )
    }

    /**
     * Reads the status first when the next command would have the sequence number of the last programming command
     * the pod took.
     *
     * The pod gives only 4 bits of that number, and each message and each answer moves the number of the driver by
     * one. So after some status reads the next command has the number the pod already gives. If the pod then does not
     * get that command, its status still gives the number, and the lost command looks taken. A status read moves
     * the number of the driver by two, so the command gets another number.
     *
     * The read comes before the command is made (`createActiveCommand`): a status answer that comes after that
     * moment counts as the answer about the command, see `getCommandConfirmationFromState`.
     */
    private fun avoidSequenceClash(): Completable = Completable.defer {
        val last = podStateManager.sequenceNumberOfLastProgrammingCommand
        if (last == null || (podStateManager.messageSequenceNumber.toInt() and 0x0f) != (last.toInt() and 0x0f)) {
            Completable.complete()
        } else {
            aapsLogger.info(LTag.PUMPCOMM, "The next command would have the sequence number $last of the last programming command: a status read first")
            omnipodManager.getStatus(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE).asObservable().ignoreElements()
        }
    }

    /**
     * A command the pod did not confirm is checked by a status read. The read is queued here, before this command
     * ends, so the queue is not empty in between. The check every minute stays for a pod that is out of reach longer.
     */
    private fun queueStatusReadWhenUnconfirmed(): Completable = Completable.defer {
        if (podStateManager.isPodRunning && podStateManager.activeCommand != null) {
            // Queue-worker deadlock guard — don't unwrap the .launch. See CommandQueue kdoc.
            pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.readStatus(rh.gs(R.string.unconfirmed_command)) }
        }
        Completable.complete()
    }

    private fun refreshOverview(): Completable = Completable.defer {
        rxBus.send(EventRefreshOverview("Dash command", false))
        Completable.complete()
    }

    @VisibleForTesting
    internal suspend fun handleCommandConfirmation(confirmation: CommandConfirmed) {
        val command = confirmation.command
        val historyEntry = history.getById(command.historyId)
        aapsLogger.debug(LTag.PUMPCOMM, "handling command confirmation: $confirmation ${historyEntry.commandType}")
        when (historyEntry.commandType) {
            OmnipodCommandType.CANCEL_TEMPORARY_BASAL -> {
                // Cancelling a temp basal does not resume delivery; keep the reported zero basal while suspended.
                if (confirmation.success && !podStateManager.isSuspended) {
                    val ret = pumpSync.syncStopTemporaryBasalWithPumpId(
                        historyEntry.createdAt,
                        historyEntry.pumpId(),
                        PumpType.OMNIPOD_DASH,
                        serialNumber()
                    )
                    aapsLogger.info(LTag.PUMP, "syncStopTemporaryBasalWithPumpId ret=$ret pumpId=${historyEntry.pumpId()}")
                    podStateManager.tempBasal = null

                    // Evaluate basal drift correction after confirmed temp basal cancel.
                    if (podStateManager.needsBasalCorrection()) {
                        // Queue-worker deadlock guard — don't unwrap the .launch. See CommandQueue kdoc.
                        // UNDISPATCHED: the command is in the queue before this one ends.
                        pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.customCommand(CommandDeliverBasalCorrection()) }
                    }
                }
            }

            OmnipodCommandType.RESUME_DELIVERY        -> {
                // We can't invalidate this command,
                // and this is why it is pumpSync-ed at this point
                if (confirmation.success) {
                    confirmBasalProgramTime(command)
                    pumpSync.syncStopTemporaryBasalWithPumpId(
                        historyEntry.createdAt,
                        historyEntry.pumpId(),
                        PumpType.OMNIPOD_DASH,
                        serialNumber()
                    )
                    podStateManager.tempBasal = null
                    notificationManager.dismiss(NotificationId.OMNIPOD_TIME_OUT_OF_SYNC)
                    // Queue-worker deadlock guard — don't unwrap the .launch. See CommandQueue kdoc.
                        // UNDISPATCHED: the command is in the queue before this one ends.
                    pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.customCommand(CommandDisableSuspendAlerts(rh)) }
                }
            }

            // Setting the time is the same pod command as a profile change: suspend, then a new basal program.
            // The suspend also starts a "pump suspended" temp basal and the pod's "delivery suspended" alert
            // (20 min), so both must be ended here too. Without SET_TIME the pod beeped about 20 min after
            // every time change while basal was running again (#2982).
            OmnipodCommandType.SET_BASAL_PROFILE,
            OmnipodCommandType.SET_TIME               -> {
                if (confirmation.success) {
                    confirmBasalProgramTime(command)
                    podStateManager.basalProgram = command.basalProgram
                    if (podStateManager.basalProgram == null) {
                        aapsLogger.warn(LTag.PUMP, "Saving null basal profile")
                    }
                    if (historyEntry.commandType == OmnipodCommandType.SET_BASAL_PROFILE && !commandQueue.isRunning(Command.CommandType.BASAL_PROFILE)) {
                        // we are late-confirming this command. before that, we answered with success:false
                        rxBus.send(EventProfileChangeRequested())
                    }
                    pumpSync.syncStopTemporaryBasalWithPumpId(
                        historyEntry.createdAt,
                        historyEntry.pumpId(),
                        PumpType.OMNIPOD_DASH,
                        serialNumber()
                    )
                    // The confirmed basal program resumes delivery, so clear the zero basal kept during suspension.
                    podStateManager.tempBasal = null
                    notificationManager.dismiss(NotificationId.OMNIPOD_TIME_OUT_OF_SYNC)
                    // Queue-worker deadlock guard — don't unwrap the .launch. See CommandQueue kdoc.
                        // UNDISPATCHED: the command is in the queue before this one ends.
                    pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.customCommand(CommandDisableSuspendAlerts(rh)) }
                }
            }

            OmnipodCommandType.SET_TEMPORARY_BASAL    -> {
                // This treatment was synced before sending the command
                if (!confirmation.success) {
                    aapsLogger.info(LTag.PUMPCOMM, "temporary basal denied. PumpId: ${historyEntry.pumpId()}")
                    pumpSync.invalidateTemporaryBasalWithPumpId(
                        historyEntry.pumpId(),
                        PumpType.OMNIPOD_DASH,
                        serialNumber()
                    )
                } else {
                    podStateManager.tempBasal = command.tempBasal

                    // Evaluate basal drift correction after confirmed temp basal set.
                    if (!commandQueue.isCustomCommandInQueue(CommandDeliverBasalCorrection::class) &&
                        podStateManager.needsBasalCorrection()
                    ) {
                        // Queue-worker deadlock guard — don't unwrap the .launch. See CommandQueue kdoc.
                        // UNDISPATCHED: the command is in the queue before this one ends.
                        pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.customCommand(CommandDeliverBasalCorrection()) }
                    }
                }
            }

            OmnipodCommandType.CONFIGURE_ALERTS       -> sendAlertSettingsAgainWhenSettledLate()

            OmnipodCommandType.SUSPEND_DELIVERY       -> {
                if (!confirmation.success) {
                    pumpSync.invalidateTemporaryBasalWithPumpId(
                        historyEntry.pumpId(),
                        PumpType.OMNIPOD_DASH,
                        serialNumber()
                    )
                    podStateManager.tempBasal = null
                }
            }

            OmnipodCommandType.SET_BOLUS              -> {
                if (confirmation.success) {
                    if (command.requestedBolus == null) {
                        aapsLogger.error(LTag.PUMP, "Requested bolus not found: $command")
                    }
                    val record = historyEntry.record
                    if (record !is BolusRecord) {
                        aapsLogger.error(
                            LTag.PUMP,
                            "Expected SET_BOLUS history record to be a BolusRecord, found " +
                                "$record"
                        )
                    }
                    record as BolusRecord

                    podStateManager.createLastBolus(
                        record.amount,
                        command.historyId,
                        record.bolusType
                    )
                } else {
                    // A basal correction is never announced to AAPS as a started bolus (no pumpSyncBolusStart),
                    // so do not report its denial as one either.
                    val record = historyEntry.record as? BolusRecord
                    if (record?.bolusType?.toBolusInfoBolusType() != null) {
                        pumpSync.syncBolusWithPumpId(
                            timestamp = historyEntry.createdAt,
                            amount = PumpInsulin(0.0),
                            pumpId = historyEntry.pumpId(),
                            pumpType = PumpType.OMNIPOD_DASH,
                            pumpSerial = serialNumber(),
                            type = null // denied before delivery
                        )
                    }
                }
            }

            OmnipodCommandType.CANCEL_BOLUS           -> {
                if (confirmation.success) {
                    podStateManager.lastBolus?.run {
                        val deliveredUnits = markComplete()
                        if (deliveredUnits < 0) {
                            aapsLogger.error(LTag.PUMP, "Negative delivered units!!! $deliveredUnits")
                            return
                        }
                        bolusType.toBolusInfoBolusType()?.let { bolusInfoType ->
                            val bolusHistoryEntry = history.getById(historyId)
                            val sync = pumpSync.syncBolusWithPumpId(
                                timestamp = bolusHistoryEntry.createdAt,
                                amount = PumpInsulin(deliveredUnits),
                                pumpId = bolusHistoryEntry.pumpId(),
                                pumpType = PumpType.OMNIPOD_DASH,
                                pumpSerial = serialNumber(),
                                type = bolusInfoType
                            )
                            aapsLogger.info(LTag.PUMP, "syncBolusWithPumpId on CANCEL_BOLUS returned: $sync")
                        } ?: aapsLogger.info(LTag.PUMP, "Cancelled $bolusType bolus, not synced (no BS.Type equivalent)")
                    } ?: aapsLogger.error(LTag.PUMP, "Cancelled bolus that does not exist")
                }
            }

            else                                      ->
                aapsLogger.warn(
                    LTag.PUMP,
                    "Will not sync confirmed command of type: $historyEntry and " +
                        "success: ${confirmation.success}"
                )
        }
    }

    private fun confirmBasalProgramTime(command: OmnipodDashPodStateManager.ActiveCommand) {
        command.basalTimeZone?.let { podStateManager.confirmTimeZone(it) } ?: podStateManager.updateTimeZone()
        podStateManager.timeChangeInProgress = false
    }

    private fun verifyPumpState(): Completable = rxCompletable(Dispatchers.IO) {
        val expectedState = pumpSync.expectedPumpState()
        aapsLogger.debug(LTag.PUMP, "verifyPumpState, AAPS: ${expectedState.temporaryBasal} Pump: ${podStateManager.deliveryStatus}")
        val tbr = expectedState.temporaryBasal
        val reported = podStateManager.deliveryStatus
        // The "no delivery" record of a pod that runs a temp basal. A discarded pod gets that record for its whole
        // life, and a settings import can bring the pod back: then the record is wrong, though the pod runs no basal
        // program. A pod that does not run (a fault, a deactivation) keeps the record. So does a temp basal of this
        // type that the driver itself set on the pod: its record starts when the temp basal of the pod state starts.
        val noDeliveryRecordOfAPodThatDelivers = tbr?.type == PumpSync.TemporaryBasalType.PUMP_SUSPEND &&
            reported?.tempBasalActive() == true && podStateManager.isPodRunning &&
            tbr.timestamp != podStateManager.tempBasal?.startTime
        if (tbr != null && (reported?.basalActive() == true || noDeliveryRecordOfAPodThatDelivers)) {
            aapsLogger.error(LTag.PUMP, "AAPS expected a TBR running but pump does not run it! AAPS: ${expectedState.temporaryBasal} Pump: $reported")
            announceTempBasalOutOfSync()
            // Sync stopped basal with AAPS
            val ret = pumpSync.syncStopTemporaryBasalWithPumpId(
                System.currentTimeMillis(), // Note: It would be nice if TBR end could be estimated, but this will add a lot of complexity
                tbr.id,
                PumpType.OMNIPOD_DASH,
                serialNumber()
            )
            aapsLogger.info(LTag.PUMP, "syncStopTemporaryBasalWithPumpId ret=$ret pumpId=${tbr.id}")
            // AAPS has no record now. A temp basal the pod runs is cancelled, as below, so both sides agree at once.
            if (noDeliveryRecordOfAPodThatDelivers) cancelTempBasalThePodRuns() else podStateManager.tempBasal = null
        } else if (tbr == null && reported?.tempBasalActive() == true) {
            aapsLogger.error(LTag.PUMP, "AAPS expected no TBR running but pump has a TBR running! AAPS: ${expectedState.temporaryBasal} Pump: $reported")
            announceTempBasalOutOfSync()
            // If this is reached is reached there is probably a something wrong with the time (maybe it has changed?).
            // No way to calculate the TBR end time and update pumpSync properly.
            cancelTempBasalThePodRuns()
        }
    }

    /** Cancels the temp basal on the pod, and handles the confirmation of that command. */
    private suspend fun cancelTempBasalThePodRuns() {
        observeNoActiveTempBasal()
            .concatWith(whenCommandOpen { confirmActiveCommand() })
            .await()
    }

    /**
     * The driver has already put AAPS right (it ended the temp basal on one side), so nothing is left for the user to
     * do now: an announcement in the history, not an alarm.
     */
    private suspend fun announceTempBasalOutOfSync() {
        pumpSync.insertAnnouncement(
            error = rh.gs(R.string.temp_basal_out_of_sync),
            pumpId = System.currentTimeMillis(),
            pumpType = PumpType.OMNIPOD_DASH,
            pumpSerial = serialNumber()
        )
    }

    override fun clearAllTables() = dashHistoryDatabase.clearAllTables()

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "omnipod_dash_settings",
        titleResId = R.string.omnipod_dash_name,
        items = listOf(
            // Beeps subscreen
            PreferenceSubScreenDef(
                key = "omnipod_dash_beeps",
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
                key = "omnipod_dash_alerts",
                titleResId = app.aaps.pump.omnipod.common.R.string.omnipod_common_preferences_category_alerts,
                items = listOf(
                    OmnipodBooleanPreferenceKey.ExpirationReminder,
                    OmnipodIntPreferenceKey.ExpirationReminderHours,
                    OmnipodBooleanPreferenceKey.ExpirationAlarm,
                    OmnipodIntPreferenceKey.ExpirationAlarmHours,
                    OmnipodBooleanPreferenceKey.LowReservoirAlert,
                    OmnipodIntPreferenceKey.LowReservoirAlertUnits
                )
            ),
            // Advanced subscreen
            PreferenceSubScreenDef(
                key = "omnipod_dash_advanced",
                titleResId = app.aaps.core.ui.R.string.advanced_settings_title,
                items = listOf(
                    DashBooleanPreferenceKey.UseBonding
                )
            )
        ),
        icon = pluginDescription.icon
    )

}
