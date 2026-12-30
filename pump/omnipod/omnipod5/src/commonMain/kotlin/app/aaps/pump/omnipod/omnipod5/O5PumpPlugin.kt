package app.aaps.pump.omnipod.omnipod5

import androidx.annotation.VisibleForTesting
import app.aaps.core.data.model.BS
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.PluginConstraints
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.OwnDatabasePlugin
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PatchPump
import app.aaps.core.interfaces.pump.PendingPatchChange
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpPluginBase
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.queue.Command
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.keys.interfaces.withCompose
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.ComposeScreenContent
import app.aaps.core.ui.compose.icons.IcPluginOmnipod
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.alerts.OmnipodAlerts
import app.aaps.pump.omnipod.common.alerts.PodAlertState
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.StopConnecting
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.DeactivateCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetStatusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramAlertsCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBeepsCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBolusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramTempBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.SilenceAlertsCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.StopDeliveryCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.SuspendDeliveryCommand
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
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.isFault
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ProgramReminder
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoActivationTimeResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoTriggeredAlertsResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.BasalValuesRecord
import app.aaps.pump.omnipod.common.history.data.BolusRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.TempBasalRecord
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
import app.aaps.pump.omnipod.common.util.OmnipodTimeChange
import app.aaps.pump.omnipod.common.util.PodTimeZone
import app.aaps.pump.omnipod.common.util.logDecimals
import app.aaps.pump.omnipod.common.util.mapProfileToBasalProgram
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5BleManager
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5RegistrationData
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.formatControllerId
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.runPodOperation
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.definition.O5_FIXED_NONCE
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.basalDelivered
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.basalDrift
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.withPodAcceptance
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.util.buildO5ExpirationAlerts
import app.aaps.pump.omnipod.omnipod5.di.OmnipodO5Central
import app.aaps.pump.omnipod.omnipod5.history.O5History
import app.aaps.pump.omnipod.omnipod5.history.database.O5HistoryDatabase
import app.aaps.pump.omnipod.omnipod5.keys.O5IntentKey
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import app.aaps.pump.omnipod.omnipod5.queue.command.CommandPairNewPod
import app.aaps.pump.omnipod.omnipod5.ui.O5CertificateStoreScreen
import app.aaps.pump.omnipod.omnipod5.ui.compose.O5PodFaultTexts
import app.aaps.pump.omnipod.omnipod5.ui.compose.OmnipodO5ComposeContent
import app.aaps.pump.omnipod.omnipod5.util.nowMillis
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** The name of this driver in the user log. */
internal val Omnipod5LogSource = DriverLogSource("Omnipod5")

private fun (() -> PumpEnactResult).get(): PumpEnactResult = invoke()

/**
 * `Pump`-interface implementation for Omnipod 5. Connects the already-built
 * pairing/BLE/command/persistence layers
 * (see [O5BleManager], [O5PodStateManager]) to AAPS's dosing/control surface.
 *
 * Runs O5 as a manual pod under AAPS's control, identical capabilities to Omnipod Dash -
 * the pod's own onboard automated-delivery mode is never engaged (mirrors
 * [PumpType.OMNIPOD_DASH]'s capability fields).
 *
 * Every dose-affecting command (bolus, temp basal, basal program) records a
 * [O5PodStateManager.pendingDoseCommand] marker *before* sending, and clears it only once
 * the outcome is confirmed. If the BLE response never arrives, the marker survives (it's
 * part of the persisted pod state) and [reconcilePendingDose] - run at the end of every
 * [getPumpStatus] call - resolves it on the next successful status read. Regular status
 * reads are driven by the loop cycle and `KeepAliveWorker` (like Dash), so the pod stays
 * disconnected between cycles. Two loops run on top of that:
 *  - [armStatusChecker] only queues an extra read when a
 *    [O5PodStateManager.pendingDoseCommand] is still outstanding (see
 *    [refreshStatusOnUnacknowledgedCommands]), and stops itself once the marker is cleared.
 *  - [housekeeping] runs every minute while the plugin runs, but uses stored state
 *    only and never connects to the pod. It tells AAPS that no insulin is going in while no
 *    pod is running ([createFakeTBRWhenNoActivePod]) and posts the periodic pod warnings
 *    ([updatePodWarnings]), like the Dash status tick does.
 * This is what makes an uncertain delivery outcome
 * recoverable instead of silently lost; see [O5PodStateManager]'s class doc for why this
 * doesn't need a Dash-style persisted command ledger to do so.
 */
@SingleIn(AppScope::class)
@Inject
class O5PumpPlugin(
    aapsLogger: AAPSLogger,
    override val rh: TextResolver,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val bleManager: O5BleManager,
    private val podStateManager: O5PodStateManager,
    private val history: O5History,
    private val pumpSync: PumpSync,
    notificationManager: NotificationManager,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val bolusProgressData: BolusProgressData,
    private val protectionCheck: ProtectionCheck,
    private val bleReadyCheck: BleReadyCheck,
    @OmnipodO5Central private val central: BleCentral,
    private val config: Config,
    private val o5HistoryDatabase: O5HistoryDatabase,
    private val omnipodAlerts: OmnipodAlerts,
    private val clock: O5Clock
) : PumpPluginBase(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .composeContent { plugin ->
            OmnipodO5ComposeContent(
                pluginName = rh.gs(Omnipod5Strings.omnipod_5_name),
                protectionCheck = protectionCheck,
                bleReadyCheck = bleReadyCheck,
                central = central,
                rh = rh,
                pendingPatchChange = (plugin as O5PumpPlugin).pendingPatchChange
            )
        }
        .icon(IcPluginOmnipod)
        .pluginName(Omnipod5Strings.omnipod_5_name)
        .description(Omnipod5Strings.omnipod_5_pump_description),
    // A settings export holds only the keys listed here. The pod state must be in it, as on Dash: without it a restore
    // on a new phone loses the running pod. The registration data is listed too, but it is not exportable.
    ownPreferences = OmnipodBooleanPreferenceKey.entries + OmnipodIntPreferenceKey.entries +
        O5IntentKey.ConfigEnabledEntries(config) + O5StringNonPreferenceKey.entries,
    aapsLogger, rh, preferences, commandQueue, notificationManager
), Pump, OwnDatabasePlugin, PluginConstraints, PatchPump {

    override val logSources: List<LogSource> = listOf(Omnipod5LogSource)

    internal val pendingPatchChange = PendingPatchChange()

    override fun requestPatchChange() = pendingPatchChange.request()

    private val podActivation = O5PodActivation(
        bleManager, podStateManager, preferences, rh, history, pumpSync, notificationManager, pumpEnactResultProvider, aapsLogger, clock
    )

    @Volatile private var bolusCanceled = false
    @Volatile private var bolusDeliveryInProgress = false
    @Volatile private var stopConnecting: StopConnecting? = null
    private val doseMutex = Mutex()
    private val timeChangeHandler = OmnipodTimeChange()

    /** The start of the clock of [monotonicMillis]. */
    private val monotonicStart = TimeSource.Monotonic.markNow()

    /** Milliseconds of a clock that the user or the network cannot set: for the wait before a time change is tried again. */
    private fun monotonicMillis(): Long = monotonicStart.elapsedNow().inWholeMilliseconds

    private var nextPodWarningCheck: Long = 0

    /** Guards [stopConnecting] while a connect starts or ends. */
    private val connectLock = AapsLock()

    /** Runs the connects that [connect] starts. A connect waits on the Bluetooth link, so it runs on the IO dispatcher. */
    private val connectionScope = CoroutineScope(aapsIoDispatcher + SupervisorJob())

    /** The dispatcher of the scope that [onStart] makes. A test sets a test dispatcher, to run the minute checks in virtual time. */
    internal var dispatcher: CoroutineDispatcher = aapsIoDispatcher

    /** Guards [statusCheckJob]. */
    private val statusCheckLock = AapsLock()

    /** The extra status read while a dose is unconfirmed, see [armStatusChecker]. Null when it does not run. */
    private var statusCheckJob: Job? = null
    private var scope: CoroutineScope? = null

    companion object {

        private const val BOLUS_RETRY_INTERVAL_MS = 2000L
        private const val BOLUS_RETRIES = 5
        private const val BOLUS_CONFIRMATION_MARGIN_MS = 3000L
        private const val STATUS_CHECK_INTERVAL_MS = 60L * 1000
        private const val POD_WARNING_INTERVAL_MS = 15L * 60 * 1000
        private const val RESERVOIR_OVER_50_UNITS_DEFAULT = 75.0

        /** Serial reported before any pod is paired, and used for the zero "no delivery" temp
         *  basal when AAPS has no pump registered yet. */
        internal const val UNPAIRED_SERIAL = "O5-unpaired"

        private const val FIXED_NONCE = O5_FIXED_NONCE

        /** Bolus pulse interval in eighths of a second (2 seconds). */
        private const val BOLUS_DELAY_BETWEEN_PULSES_EIGHTH_SECONDS: Byte = 16

        private val pumpDescription = PumpDescription().fillFor(PumpType.OMNIPOD_5)
    }

    /**
     * The check that runs every minute while the driver runs, see [onStart]. It uses stored state only and never
     * connects to the pod.
     */
    private fun housekeeping() {
        updatePodWarnings()
        scope?.launch {
            checkTimeChange()
            try {
                createFakeTBRWhenNoActivePod()
            } catch (e: Exception) {
                aapsLogger.warn(LTag.PUMP, "O5 error in createFakeTBRWhenNoActivePod: $e")
            }
        }
    }

    /**
     * (Re)start the 60s [statusCheckJob] tick. Called whenever a dose-affecting command records a
     * [O5PodStateManager.pendingDoseCommand], so an unconfirmed dose is reconciled promptly. The
     * tick self-stops once the pending marker is cleared, so it does not run while the pod is idle.
     */
    private fun armStatusChecker() {
        statusCheckLock.withLock {
            statusCheckJob?.cancel()
            statusCheckJob = scope?.launch {
                do {
                    delay(STATUS_CHECK_INTERVAL_MS)
                    refreshStatusOnUnacknowledgedCommands()
                } while (podStateManager.pendingDoseCommand != null)
            }
        }
    }

    /**
     * Mirrors `OmnipodDashPumpPlugin.refreshStatusOnUnacknowledgedCommands`. The periodic tick no
     * longer forces a BLE connect on its own - regular status polling is driven by the loop cycle
     * and `KeepAliveWorker` (same as Dash), which keeps the pod disconnected between cycles instead
     * of reconnecting every tick. We only reach out here when a dose-affecting command was left
     * unconfirmed ([O5PodStateManager.pendingDoseCommand] survives), so a single status read is
     * queued to reconcile it promptly rather than waiting for the next loop-driven read. The queue
     * routes that read through [getPumpStatus], which runs [reconcilePendingDose] at the end.
     */
    private fun refreshStatusOnUnacknowledgedCommands() {
        if (podStateManager.activationProgress == ActivationProgress.COMPLETED &&
            podStateManager.pendingDoseCommand != null &&
            commandQueue.size() == 0 &&
            commandQueue.performing() == null
        ) {
            pluginScope.launch { commandQueue.readStatus(rh.gs(Omnipod5Strings.omnipod_5_unconfirmed_command)) }
        }
    }

    /**
     * Tells AAPS that no insulin is going in while no pod is running (none paired, activation not
     * finished, faulted or deactivated). Without this AAPS keeps counting profile basal as
     * delivered and IOB includes insulin that never went in. Mirrors
     * `OmnipodDashPumpPlugin.createFakeTBRWhenNoActivePod`.
     *
     * Uses the serial AAPS has registered as the active pump, so the record is accepted instead of
     * being rejected as data from a different pump - the old pod's serial after a deactivation or
     * discard, or [UNPAIRED_SERIAL] when nothing is registered. The new-pod wizard's
     * `connectNewPump()` ends this temp basal when the next pod starts delivering.
     *
     * Internal (rather than private) to allow unit testing within this module.
     */
    internal suspend fun createFakeTBRWhenNoActivePod() {
        if (podStateManager.isPodRunning) return
        val expectedState = pumpSync.expectedPumpState()
        recordNoDelivery(expectedState, expectedState.serialNumber.ifEmpty { UNPAIRED_SERIAL })
    }

    /**
     * Drops a pod the user discards, as one that does not answer any more. A removed pod gives nothing, so the 0 U/h
     * record starts now and not at the next check, up to a minute later. A bond that an older version made goes too, before
     * the reset clears the address it needs. A deactivation does the same itself.
     */
    fun removeDiscardedPod() {
        val podSerial = serialNumber()
        val stoppedAt = podStateManager.deliveryStoppedAt
        bleManager.removeBond()
        podStateManager.reset()
        omnipodAlerts.podRemoved()
        // What the overview shows of the pod (the reservoir, the last bolus) goes with the pod.
        syncPumpFlows()
        pluginScope.launch {
            try {
                recordNoDelivery(pumpSync.expectedPumpState(), podSerial, stoppedAt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.warn(LTag.PUMP, "O5 could not record zero delivery after discarding the pod: $e")
            }
        }
    }

    /**
     * Records a zero-rate [PumpSync.TemporaryBasalType.PUMP_SUSPEND] temp basal for the whole pod
     * lifetime, unless one is already running. A zero temp basal of another type (for example a
     * 30 minute one from the loop) is replaced, because it would end while the pod still delivers
     * nothing.
     *
     * The record of a pod with a fault starts when the pod stopped. That can be long before AAPS sees the fault, and AAPS
     * would count insulin that was not given. AAPS ends the temp basal that ran at that time itself.
     *
     * @param stoppedAt when the pod stopped, null for now. A caller that resets the pod state reads it before the reset.
     */
    private suspend fun recordNoDelivery(expectedState: PumpSync.PumpState, pumpSerial: String, stoppedAt: Long? = podStateManager.deliveryStoppedAt) {
        val tbr = expectedState.temporaryBasal
        val alreadyRecorded = tbr != null && tbr.rate == 0.0 && tbr.type == PumpSync.TemporaryBasalType.PUMP_SUSPEND
        if (!alreadyRecorded) aapsLogger.info(LTag.PUMP, "O5 recording zero delivery temp basal, serial=$pumpSerial, pod stopped at $stoppedAt")
        val recorded = alreadyRecorded || syncZeroTempBasal(pumpSerial, stoppedAt ?: nowMillis())
        // Used once: see the KDoc of deliveryStoppedAt.
        if (recorded && podStateManager.deliveryStoppedAt != null) podStateManager.deliveryStoppedAt = null
    }

    /**
     * @param now the start of the record. A suspend that is confirmed late gives the time it was sent.
     * @return true when AAPS has a new record
     */
    private suspend fun syncZeroTempBasal(pumpSerial: String, now: Long): Boolean {
        val recorded = pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = now,
            rate = PumpRate(0.0),
            duration = T.mins(PodConstants.MAX_POD_LIFETIME.inWholeMinutes).msecs(),
            isAbsolute = true,
            type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
            pumpId = now, // not used for anything, only has to be unique
            pumpType = PumpType.OMNIPOD_5,
            pumpSerial = pumpSerial
        )
        // With no pod the record is for AAPS only. In the pod state it would be taken as a temp basal of the next pod.
        if (podStateManager.podId == null) return recorded
        podStateManager.activeTempBasalStartTime = now
        podStateManager.activeTempBasalRate = 0.0
        podStateManager.activeTempBasalDurationMinutes = PodConstants.MAX_POD_LIFETIME.inWholeMinutes.toShort()
        return recorded
    }

    /**
     * When the pod has stopped delivering for good (fault or deactivation), tells AAPS that no
     * insulin is going in. Runs on every status read, not only once per alarm like
     * [checkPodFault], so a lost write or an app restart still ends up with the zero temp basal.
     * Mirrors `OmnipodDashPumpPlugin.checkPodKaput`.
     *
     * Internal (rather than private) to allow unit testing within this module.
     */
    internal suspend fun checkPodKaput() {
        if (podStateManager.isPodKaput) {
            recordNoDelivery(pumpSync.expectedPumpState(), serialNumber())
        }
        checkPodFault()
    }

    /**
     * Posts the periodic pod warnings, at most once every 15 minutes: no running pod, delivery
     * suspended, pod time zone differs from the phone. Uses stored state only. Port of
     * `OmnipodDashPumpPlugin.updatePodWarnings`.
     *
     * Internal (rather than private) to allow unit testing within this module.
     */
    internal fun updatePodWarnings() {
        val now = nowMillis()
        if (now <= nextPodWarningCheck) return
        if (!podStateManager.isPodRunning) {
            notificationManager.post(
                NotificationId.OMNIPOD_POD_NOT_ATTACHED,
                OmnipodCommonStrings.omnipod_common_pod_status_no_active_pod
            )
        } else {
            notificationManager.dismiss(NotificationId.OMNIPOD_POD_NOT_ATTACHED)
            // A suspended pod is a pump alert now (OmnipodAlerts), not a card
            if (!podStateManager.isSuspended && !podStateManager.sameTimeZone) {
                notificationManager.post(
                    NotificationId.OMNIPOD_TIME_OUT_OF_SYNC,
                    OmnipodCommonStrings.timezone_on_pod_is_different_from_the_timezone,
                    level = NotificationLevel.NORMAL
                )
            }
        }
        nextPodWarningCheck = now + POD_WARNING_INTERVAL_MS
    }

    override suspend fun onStart() {
        super.onStart()
        val newScope = CoroutineScope(dispatcher + SupervisorJob())
        scope = newScope
        if (podStateManager.pendingDoseCommand != null) armStatusChecker()
        // The housekeeping every minute. onStop ends it with the scope.
        newScope.launch {
            while (true) {
                delay(STATUS_CHECK_INTERVAL_MS)
                housekeeping()
            }
        }
        newScope.launch { checkTimeChange() }
        merge(
            preferences.observe(OmnipodBooleanPreferenceKey.ExpirationReminder).drop(1).map {},
            preferences.observe(OmnipodIntPreferenceKey.ExpirationReminderHours).drop(1).map {},
            preferences.observe(OmnipodBooleanPreferenceKey.ExpirationAlarm).drop(1).map {},
            preferences.observe(OmnipodIntPreferenceKey.ExpirationAlarmHours).drop(1).map {},
            preferences.observe(OmnipodBooleanPreferenceKey.LowReservoirAlert).drop(1).map {},
            preferences.observe(OmnipodIntPreferenceKey.LowReservoirAlertUnits).drop(1).map {},
        ).collectResilient(newScope, aapsLogger, LTag.PUMP) { commandQueue.customCommand(CommandUpdateAlertConfiguration()) }
        // A settings import writes the stored pod without stopping a driver that stays enabled.
        preferences.observe(O5StringNonPreferenceKey.PodState).drop(1)
            .collectResilient(newScope, aapsLogger, LTag.PUMP) { reloadPodWrittenFromOutside() }
        // An import of the missing certificate ends its alert at once.
        preferences.observe(O5StringNonPreferenceKey.RegistrationData).drop(1)
            .collectResilient(newScope, aapsLogger, LTag.PUMP) { updateAlerts() }
        syncPumpFlows()
    }

    override suspend fun onStop() {
        super.onStop()
        scope?.cancel()
        scope = null
        statusCheckLock.withLock { statusCheckJob = null }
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
        bleManager.closeLink()
        podStateManager.bluetoothConnectionState = O5PodStateManager.BluetoothConnectionState.DISCONNECTED
    }

    private fun reloadPodWrittenFromOutside() {
        if (!podStateManager.reloadIfChangedOutside()) return
        // The link and its session belong to the pod that was stored before.
        forgetLink()
        nextPodWarningCheck = 0
        if (podStateManager.pendingDoseCommand != null) armStatusChecker()
        syncPumpFlows()
    }


    /** Ready only while an activated pod is actually running. [ActivationProgress] never moves
     *  backwards on a fault (the wizard needs it for deactivation), so the pod status is checked
     *  too - like Dash's `isPodRunning`. */
    override fun isInitialized(): Boolean =
        podStateManager.activationProgress == ActivationProgress.COMPLETED && podStateManager.isPodRunning
    override fun isSuspended(): Boolean = podStateManager.deliverySuspended

    // The activation runs as commands of the queue, so the queue needs no holding back for it: a busy pump here
    // would keep the queue from ever running the activation.
    override fun isBusy(): Boolean = false

    /** Between the two parts of the activation, while the user puts the pod on. */
    private fun isActivationBetweenParts(): Boolean =
        podStateManager.activationProgress != ActivationProgress.NOT_STARTED &&
            podStateManager.activationProgress.isBefore(ActivationProgress.COMPLETED)

    /**
     * Until a pod is fully activated the queue is told the link is up, as the Dash driver does. The activation
     * commands open the link themselves. Otherwise the queue connects before it runs a command, and for a pod that
     * is paired but not yet activated that connect can fail for the two minutes the queue allows: a retry of the
     * first activation step then never ran (seen on a real pod, 2026-11-16).
     */
    override fun isConnected(): Boolean =
        podStateManager.activationProgress.isBefore(ActivationProgress.COMPLETED) ||
            podStateManager.bluetoothConnectionState == O5PodStateManager.BluetoothConnectionState.CONNECTED

    override fun isConnecting(): Boolean = stopConnecting != null

    override fun isHandshakeInProgress(): Boolean =
        stopConnecting != null &&
            podStateManager.bluetoothConnectionState == O5PodStateManager.BluetoothConnectionState.CONNECTED

    override fun finishHandshaking() {}

    override fun connect(reason: String) {
        aapsLogger.info(LTag.PUMP, "O5 connect reason=$reason")
        podStateManager.bluetoothConnectionState = O5PodStateManager.BluetoothConnectionState.CONNECTING
        connectLock.withLock {
            stopConnecting?.let {
                aapsLogger.warn(LTag.PUMP, "O5 already connecting: $it")
                return
            }
            stopConnecting = StopConnecting()
        }
        connectionScope.launch {
            try {
                stopConnecting?.let { stop ->
                    runPodOperation { bleManager.connect(ConnectionWaitCondition(stopConnection = stop), it) }
                }
            } catch (e: Exception) {
                aapsLogger.info(LTag.PUMPCOMM, "O5 connect error=$e")
            } finally {
                connectLock.withLock { stopConnecting = null }
            }
        }
    }

    override fun disconnect(reason: String) {
        aapsLogger.info(LTag.PUMP, "O5 disconnect reason=$reason")
        if (bleManager.isActivationRunning || isActivationBetweenParts()) {
            // The pod keeps its link until the activation is done: the queue is empty between the two parts, and
            // closing the link there breaks the pairing (Dash #5219).
            aapsLogger.info(LTag.PUMP, "O5 disconnect ignored, pod activation is running")
            return
        }
        stopConnecting?.stop()
        bleManager.disconnect(false)
    }

    override fun stopConnecting() {
        aapsLogger.info(LTag.PUMP, "O5 stopConnecting")
        stopConnecting?.stop()
        bleManager.disconnect(true)
    }


    override suspend fun getPumpStatus(reason: String) {
        aapsLogger.debug(LTag.PUMP, "O5 getPumpStatus reason=$reason")
        if (podStateManager.ltk == null) {
            return
        }
        try {
            doseMutex.withLock {
                try {
                    fetchStatus()
                    reconcilePendingDoseLocked()
                    // First the record the pod does not run, so that the temp basal it does run can be written.
                    endTempBasalRecordThePodDoesNotRun()
                    recordTempBasalThePodRuns()
                } catch (e: Exception) {
                    // A pod in alarm answers with its alarm page: the pod state is updated, and the command reports
                    // an error. That page is the last word on a pending dose, so it is settled here. Without this a
                    // bolus the pod stopped stays counted in full.
                    if (podStateManager.isPodKaput) reconcilePendingDoseLocked()
                    throw e
                } finally {
                    // Alarm responses update pod state before the command reports an error.
                    checkPodKaput()
                }
                updateAlertConfiguration()
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "Error in O5 getPumpStatus", e)
        }
        syncPumpFlows()
    }

    /**
     * Reads the pod's fault detail (status page 2) when the pod is in alarm and the fault is not known yet: the pod
     * never sends it on its own. Then it updates the pump alerts ([updateAlerts]), so a fault found by a command rings
     * at once and not only at the next status read. The fault alert is named in the words of the Omnipod 5 app; the
     * alert core writes its announcement.
     *
     * Internal (rather than private) to allow unit testing within this module, without
     * needing to drive [getPumpStatus]'s full status-poll chain.
     */
    internal suspend fun checkPodFault() {
        if (podStateManager.podStatus == PodStatus.ALARM && podStateManager.alarmType == null) {
            try {
                fetchAlarmStatus()
            } catch (e: Exception) {
                aapsLogger.warn(LTag.PUMP, "O5 could not read the alarm status page; the fault rings as a pod error: ${e.message}")
            }
        }
        updateAlerts()
    }

    private fun podFaultDescription(): String? =
        // NONE is not a fault: without this, a pod past its activation time showed "Pod Fault: 000 NONE".
        podStateManager.alarmType?.takeIf { it.isFault() }?.let { alarm ->
            listOfNotNull(
                rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description, alarm.code, alarm.toString()),
                podStateManager.pdmRef?.let { rh.gs(OmnipodCommonStrings.omnipod_common_pdm_ref, it) }
            ).joinToString("\n")
        } ?: if (podStateManager.isPodActivationTimeExceeded) {
            rh.gs(OmnipodCommonStrings.omnipod_common_error_pod_fault_activation_time_exceeded)
        } else {
            null
        }

    /** Why the pod stopped a bolus. After a reset also that the amount AAPS counts can be more than the pod gave. */
    private fun stoppedBolusText(): String = listOfNotNull(
        podFaultDescription(),
        if (podStateManager.countersReset) rh.gs(OmnipodCommonStrings.omnipod_common_bolus_counted_in_full) else null
    ).joinToString("\n")

    /** Keeps a failed command failed even if saving its fault announcement also fails. */
    private fun reportPodFault(): String? {
        try {
            runBlocking { checkPodFault() }
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "O5 could not read the pod fault", e)
        }
        return podFaultDescription()
    }

    private fun handleCommandFailure(fallbackMessage: TextRef): PumpEnactResult {
        val faultDescription = reportPodFault()
        return pumpEnactResultProvider.get().success(false).enacted(false)
            .comment(faultDescription ?: rh.gs(fallbackMessage))
    }

    /**
     * Reads status page 2, the pod's fault detail, to learn *why* it faulted. Mirrors the Dash
     * driver, which requests this page explicitly - the pod never volunteers it.
     */
    private fun fetchAlarmStatus() {
        val cmd = GetStatusCommand.Builder()
            .setUniqueId(requirePodId())
            .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
            .setStatusResponseType(ResponseType.StatusResponseType.ALARM_STATUS)
            .build()
        runPodOperation { bleManager.sendCommand(cmd, AlarmStatusResponse::class, it) }
    }

    private fun ensureConnected() {
        runPodOperation { bleManager.connect(ConnectionWaitCondition(timeoutMs = BleConnection.DEFAULT_CONNECT_TIMEOUT_MS), it) }
    }

    private fun fetchStatus() {
        ensureConnected()
        val cmd = GetStatusCommand.Builder()
            .setUniqueId(requirePodId())
            .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
            .setStatusResponseType(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)
            .build()
        runPodOperation { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
        fetchActivationTimeIfNeeded()
        fetchTriggeredAlertsIfNeeded()
    }

    /**
     * Comes before a dose command is built. It makes sure that the command does not get the sequence number of the last
     * programming command the pod took.
     *
     * The pod gives only 4 bits of that number, and each message moves the number of the phone by one. If the next
     * command had the number of the last one the pod took, and the pod did not get it, the status after it would give
     * the same number, and the lost command would look taken ([settlePendingDose]). A status read first moves the
     * number of the phone by two, so the command gets another number than the pod gives. That is true also if a status
     * read moves the number of the pod: it then gives the number of the read.
     *
     * Throws when the status read fails. Nothing of the dose command is sent or stored then.
     */
    private fun avoidSequenceClash() {
        val last = podStateManager.sequenceNumberOfLastProgrammingCommand ?: return
        if ((podStateManager.msgSequenceNumber.toInt() and 0x0f) != (last.toInt() and 0x0f)) return
        aapsLogger.info(LTag.PUMP, "O5 the next command would have the sequence number $last of the last programming command: a status read first")
        fetchStatus()
    }

    /**
     * Status pages 5/1 carry diagnostic data only relevant once something's actually
     * wrong or alerting - fetched conditionally, on top of the default status poll
     * above, rather than on every 15s poll. State is populated as a side effect of
     * [O5BleManager.sendCommand] via `O5BleManagerImpl.onResponse`,
     * same as every other response type, so nothing further is done with the result
     * here - see [O5PodStateManager.podActivatedAt]/[O5PodStateManager.triggeredAlertTimes].
     */
    private fun fetchActivationTimeIfNeeded() {
        if (podStateManager.alarmType == null || podStateManager.podActivatedAt != null) return
        val cmd = GetStatusCommand.Builder()
            .setUniqueId(requirePodId())
            .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
            .setStatusResponseType(ResponseType.StatusResponseType.STATUS_RESPONSE_PAGE_5)
            .build()
        runPodOperation { bleManager.sendCommand(cmd, PodInfoActivationTimeResponse::class, it) }
    }

    private fun fetchTriggeredAlertsIfNeeded() {
        if (podStateManager.activeAlerts?.isNotEmpty() != true) return
        val cmd = GetStatusCommand.Builder()
            .setUniqueId(requirePodId())
            .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
            .setStatusResponseType(ResponseType.StatusResponseType.STATUS_RESPONSE_PAGE_1)
            .build()
        runPodOperation { bleManager.sendCommand(cmd, PodInfoTriggeredAlertsResponse::class, it) }
    }

    /**
     * Resolves a [O5PodStateManager.pendingDoseCommand] left over from a dose-affecting
     * call whose BLE response never arrived - see this class's doc comment. Called after
     * every successful status read, so an uncertain outcome is recovered automatically
     * rather than only on the next user-triggered action.
     *
     * Decides in the same order OmnipodKit's `PodCommsSession.recoverUnacknowledgedCommand`
     * does:
     *  1. **Authoritative** - the pod reports the sequence number of the last programming
     *     command it accepted ([O5PodStateManager.sequenceNumberOfLastProgrammingCommand]).
     *     If it equals the number this dose was sent with, the pod definitely got it.
     *  2. **Heuristic fallback** - otherwise, a *positive* sign of the delivery actually
     *     running counts as confirmation ([confirmedByDeliveryStatus]).
     *  3. A bolus stop is the last command the pod took. Its sequence number says nothing of the bolus before it,
     *     the pulses that are left do ([settleStoppedBolus]).
     *  4. Any other sequence number is the one of an older command: the pod did not get this one.
     *
     * Step 4 is why the sequence number matters. With only the delivery-status heuristic, an
     * uncertain bolus that the pod never received looks identical to one that completed - both
     * report "not currently bolusing" - and the old code resolved that ambiguity by assuming
     * delivery, crediting `requestedUnits - bolusPulsesRemaining` as insulin that was never
     * given. That inflates IOB and suppresses later dosing.
     */
    internal suspend fun reconcilePendingDose() {
        doseMutex.withLock { reconcilePendingDoseLocked() }
    }

    /** What a check of the unconfirmed command found out. */
    private enum class DoseOutcome {

        /** The pod took the command, and its result is recorded. */
        TAKEN,

        /** The pod did not get the command. Nothing was given. */
        NOT_TAKEN,

        /** Not known yet: the command still waits for a later status read. */
        OPEN
    }

    /** Settles the unconfirmed command from the last status read, and says what it found. */
    private suspend fun reconcilePendingDoseLocked(): DoseOutcome {
        val outcome = settlePendingDose()
        // A command that is settled (confirmed or denied) has nothing left to report
        if (podStateManager.pendingDoseCommand == null) omnipodAlerts.deliveryNotConfirmed(false)
        return outcome
    }

    private suspend fun settlePendingDose(): DoseOutcome {
        var pending = podStateManager.pendingDoseCommand ?: return DoseOutcome.OPEN
        val status = podStateManager.deliveryStatus ?: return DoseOutcome.OPEN
        if (status == DeliveryStatus.UNKNOWN) return DoseOutcome.OPEN
        if (pending.type == O5PodStateManager.PendingDoseType.SUSPEND) {
            return settlePendingSuspend(pending, status)
        }
        val podSequence = podStateManager.sequenceNumberOfLastProgrammingCommand
        val sentSequence = pending.sequenceNumber
        if (pending.type == O5PodStateManager.PendingDoseType.BOLUS && podStateManager.countersReset) {
            if (pending.answeredWithFault == true) return settleDoseNotTaken(pending)
            aapsLogger.info(LTag.PUMP, "O5 the pod reset with a fault, and what it gave of the bolus is not known - recording the whole amount")
            finalizeBolus(pending, pending.requestedUnits ?: return DoseOutcome.OPEN)
            return DoseOutcome.TAKEN
        }
        val acceptedByPod = pending.confirmedByStatus || pending.isLastOnPod(podSequence)

        val confirmedByStatus = confirmedByDeliveryStatus(pending)
        if (!acceptedByPod && !confirmedByStatus) {
            if (pending.isStopLastOnPod(podSequence)) return settleStoppedBolus(pending, status)
            if (sentSequence != null && podSequence != null) {
                aapsLogger.info(
                    LTag.PUMP,
                    "O5 pending ${pending.type} was not received by the pod " +
                        "(sent sequence $sentSequence, pod's last programming sequence $podSequence) - recording no delivery"
                )
                return settleDoseNotTaken(pending)
            }
            return DoseOutcome.OPEN
        }
        if (!pending.confirmedByStatus) {
            pending = pending.copy(confirmedByStatus = true)
            podStateManager.pendingDoseCommand = pending
        }

        when (pending.type) {
            O5PodStateManager.PendingDoseType.BOLUS              ->
                if (!status.bolusDeliveringActive() && (status.basalActive() || status.tempBasalActive() || status.suspended())) {
                    val deliveredPulses = pending.deliveredBolusPulses(podSequence, status, podStateManager.bolusPulsesRemaining) ?: return DoseOutcome.OPEN
                    val deliveredUnits = deliveredPulses * PodConstants.POD_PULSE_BOLUS_UNITS
                    finalizeBolus(pending, deliveredUnits)
                }

            O5PodStateManager.PendingDoseType.TEMP_BASAL_START   -> confirmTempBasal(pending)

            O5PodStateManager.PendingDoseType.TEMP_BASAL_CANCEL  ->
                if (podStateManager.deliveryStatus?.tempBasalActive() != true) {
                    syncTempBasalCancelled(pending.startedAt, pending.historyId ?: pending.startedAt)
                    markDoseSuccess(pending)
                    podStateManager.pendingDoseCommand = null
                }

            O5PodStateManager.PendingDoseType.BASAL_PROGRAM      ->
                if (status.basalActive()) {
                    val program = pending.requestedBasalProgram ?: return DoseOutcome.OPEN
                    podStateManager.basalProgram = program
                    onBasalProgramConfirmed(pending.startedAt, pending.historyId ?: pending.startedAt, pending.basalTimeZone)
                    markDoseSuccess(pending)
                    podStateManager.pendingDoseCommand = null
                }

            O5PodStateManager.PendingDoseType.SUSPEND            -> Unit // settled above, by the delivery status alone
        }
        return if (podStateManager.pendingDoseCommand == null) DoseOutcome.TAKEN else DoseOutcome.OPEN
    }

    /** The pod did not take the command. A bolus that AAPS has recorded already is set to 0 U. A basal correction has no record. */
    private suspend fun settleDoseNotTaken(pending: O5PodStateManager.PendingDoseCommand): DoseOutcome {
        if (pending.type == O5PodStateManager.PendingDoseType.BOLUS && pending.bolusRecordExpected && !pending.isBasalCorrection) {
            pumpSync.syncBolusWithPumpId(
                timestamp = pending.startedAt,
                amount = PumpInsulin(0.0),
                type = pending.bolusType ?: BS.Type.NORMAL,
                pumpId = pending.historyId ?: pending.startedAt,
                pumpType = PumpType.OMNIPOD_5,
                pumpSerial = serialNumber()
            )
        }
        pending.historyId?.let {
            history.markSendingFailure(it)
            history.markFailure(it)
        }
        podStateManager.pendingDoseCommand = null
        return DoseOutcome.NOT_TAKEN
    }

    /**
     * Settles a bolus whose answer was lost, when the pod took a stop after it. Pulses that are left prove that the pod
     * had the bolus, and say how much it gave. No pulses left have two reasons, and the pod does not say which one: the
     * bolus was complete before the stop, or it never got to the pod. The whole amount stays recorded then, because
     * insulin that was given and is not counted is the worse mistake.
     *
     * The bolus must end here in both cases. No later status read says more, and a waiting command blocks every dose
     * until the pod is changed.
     */
    private suspend fun settleStoppedBolus(pending: O5PodStateManager.PendingDoseCommand, status: DeliveryStatus): DoseOutcome {
        if (!status.basalActive() && !status.tempBasalActive() && !status.suspended()) return DoseOutcome.OPEN
        val requestedUnits = pending.requestedUnits ?: return DoseOutcome.OPEN
        val remainingUnits = (podStateManager.bolusPulsesRemaining ?: return DoseOutcome.OPEN) * PodConstants.POD_PULSE_BOLUS_UNITS
        val stoppedOnPod = remainingUnits > 0 && remainingUnits < requestedUnits + PodConstants.POD_PULSE_BOLUS_UNITS / 2
        aapsLogger.info(LTag.PUMP, "O5 the pod took a stop after an unconfirmed bolus of $requestedUnits U, $remainingUnits U are left")
        finalizeBolus(pending, if (stoppedOnPod) requestedUnits - remainingUnits else requestedUnits)
        return DoseOutcome.TAKEN
    }

    /**
     * Settles a suspend whose answer was lost. The delivery status alone decides it: the pod is stopped or it is not.
     * Nothing else stops or starts the pod while this record waits, because a waiting record blocks every dose
     * command. The sequence number could not say more: it comes in the same answer as the status.
     *
     * A pod with a fault is the exception. It stopped by itself and refuses the suspend, but it also reports "stopped". For
     * such a pod only the sequence number counts, as for a cancel in [confirmedByDeliveryStatus].
     */
    private suspend fun settlePendingSuspend(pending: O5PodStateManager.PendingDoseCommand, status: DeliveryStatus): DoseOutcome {
        val taken = status.suspended() &&
            (!podStateManager.isPodKaput || pending.isLastOnPod(podStateManager.sequenceNumberOfLastProgrammingCommand))
        return if (taken) {
            aapsLogger.info(LTag.PUMP, "O5 pending suspend was received by the pod - recording the stopped delivery")
            onSuspendConfirmed(pending)
            DoseOutcome.TAKEN
        } else {
            aapsLogger.info(LTag.PUMP, "O5 pending suspend was not received by the pod (delivery status $status) - recording nothing")
            pending.historyId?.let {
                history.markSendingFailure(it)
                history.markFailure(it)
            }
            podStateManager.pendingDoseCommand = null
            DoseOutcome.NOT_TAKEN
        }
    }

    /**
     * The pod confirmed that all delivery is stopped: in its answer to the suspend, or in a later status read. The
     * record of the unconfirmed command is cleared last, so a failure here is tried again at the next status read.
     */
    private suspend fun onSuspendConfirmed(pending: O5PodStateManager.PendingDoseCommand) {
        podStateManager.deliverySuspended = true
        podStateManager.suspendAlertsEnabled = true
        syncZeroTempBasal(serialNumber(), pending.startedAt)
        markDoseSuccess(pending)
        podStateManager.pendingDoseCommand = null
    }

    /**
     * AAPS has a temp basal record that the pod does not run, so AAPS counts another rate than the pod gives. The
     * record is ended at the status read, from what the pod reports:
     *
     * - a "no delivery" record ([PumpSync.TemporaryBasalType.PUMP_SUSPEND]) while the pod delivers. A discarded pod
     *   gets that record for its whole life, and a settings import can bring the pod back (seen on a real pod on
     *   2026-12-13: the record stayed until the loop set a temp basal).
     * - a record of a temp basal while the pod gives its basal program.
     *
     * Nothing is ended while a dose command waits for its answer, for a pod that does not run, or while the driver
     * itself has stopped the pod: those cases have their own handling, and there the record is right.
     */
    private suspend fun endTempBasalRecordThePodDoesNotRun() {
        if (podStateManager.pendingDoseCommand != null) return
        if (!podStateManager.isPodRunning) return
        val reported = podStateManager.deliveryStatus ?: return
        val record = pumpSync.expectedPumpState().temporaryBasal ?: return
        val podDoesNotRunIt = when {
            record.type != PumpSync.TemporaryBasalType.PUMP_SUSPEND -> reported.basalActive()
            podStateManager.deliverySuspended                       -> false
            reported.basalActive()                                  -> true
            // The pod runs a temp basal. A temp basal of this type that the driver itself set keeps its record:
            // that record starts when the temp basal of the pod state starts.
            reported.tempBasalActive()                              -> record.timestamp != podStateManager.activeTempBasalStartTime
            else                                                    -> false
        }
        if (!podDoesNotRunIt) return
        aapsLogger.warn(LTag.PUMP, "O5 AAPS has a temp basal record (${record.type}, ${record.rate} U/h) that the pod does not run ($reported) - ending it")
        if (!reported.tempBasalActive()) {
            podStateManager.activeTempBasalStartTime = null
            podStateManager.activeTempBasalRate = null
            podStateManager.activeTempBasalDurationMinutes = null
        }
        val now = nowMillis()
        syncTempBasalStopped(now, now)
    }

    /**
     * The pod runs a temp basal that AAPS has no record of. AAPS ends its record when another pump becomes the active
     * one, and the pod knows nothing of that: back on this driver, the pod delivered at a rate nobody counted until
     * the temp basal ran out. The rest of it is written again, from the rate and the times in the pod state.
     */
    private suspend fun recordTempBasalThePodRuns() {
        if (podStateManager.pendingDoseCommand != null) return
        if (podStateManager.deliveryStatus?.tempBasalActive() != true) return
        val rate = podStateManager.activeTempBasalRate ?: return
        val start = podStateManager.activeTempBasalStartTime ?: return
        val minutes = podStateManager.activeTempBasalDurationMinutes ?: return
        val now = nowMillis()
        val remaining = start + T.mins(minutes.toLong()).msecs() - now
        if (remaining <= 0) return
        if (pumpSync.expectedPumpState().temporaryBasal != null) return
        aapsLogger.info(LTag.PUMP, "O5 pod runs a temp basal of $rate U/h that AAPS has no record of - recording the rest of it")
        pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = now,
            rate = PumpRate(rate),
            duration = remaining,
            isAbsolute = true,
            type = PumpSync.TemporaryBasalType.NORMAL,
            pumpId = now,
            pumpType = PumpType.OMNIPOD_5,
            pumpSerial = serialNumber()
        )
    }

    private fun markDoseSuccess(pending: O5PodStateManager.PendingDoseCommand) {
        pending.historyId?.let { runBlocking { history.markSent(it); history.markSuccess(it) } }
    }

    private suspend fun confirmTempBasal(pending: O5PodStateManager.PendingDoseCommand) {
        val rate = pending.requestedRate ?: return
        val duration = pending.requestedDurationMinutes ?: return
        val running = pending.startedAt + duration * 60_000L > nowMillis() &&
            podStateManager.deliveryStatus?.tempBasalActive() == true
        pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = pending.startedAt,
            rate = PumpRate(rate),
            duration = T.mins(duration.toLong()).msecs(),
            isAbsolute = true,
            type = pending.tempBasalType ?: PumpSync.TemporaryBasalType.NORMAL,
            pumpId = pending.historyId ?: pending.startedAt,
            pumpType = PumpType.OMNIPOD_5,
            pumpSerial = serialNumber()
        )
        podStateManager.activeTempBasalStartTime = pending.startedAt.takeIf { running }
        podStateManager.activeTempBasalRate = rate.takeIf { running }
        podStateManager.activeTempBasalDurationMinutes = duration.takeIf { running }
        markDoseSuccess(pending)
        podStateManager.pendingDoseCommand = null
    }

    /** Tells AAPS that the temp basal (or the zero "suspended" temp basal) running at
     *  [timestamp] has ended. */
    private suspend fun syncTempBasalStopped(timestamp: Long, endPumpId: Long) {
        val stopped = pumpSync.syncStopTemporaryBasalWithPumpId(
            timestamp = timestamp,
            endPumpId = endPumpId,
            pumpType = PumpType.OMNIPOD_5,
            pumpSerial = serialNumber()
        )
        aapsLogger.info(LTag.PUMP, "O5 syncStopTemporaryBasalWithPumpId ret=$stopped endPumpId=$endPumpId")
    }

    /**
     * After a confirmed temp basal cancel. If the pod is suspended, scheduled basal does not
     * come back, so the zero "suspended" temp basal in AAPS must stay and nothing is stopped.
     */
    private suspend fun syncTempBasalCancelled(timestamp: Long, endPumpId: Long) {
        if (podStateManager.deliveryStatus?.suspended() == true) {
            aapsLogger.info(LTag.PUMP, "O5 temp basal cancelled while delivery is suspended - keeping the zero temp basal")
            return
        }
        podStateManager.activeTempBasalStartTime = null
        podStateManager.activeTempBasalRate = null
        podStateManager.activeTempBasalDurationMinutes = null
        syncTempBasalStopped(timestamp, endPumpId)
    }

    /**
     * A basal program always suspends delivery first, so any temp basal on the pod is gone and
     * scheduled basal runs again. Records that in AAPS and in the pod state, and stores the pod
     * clock's time zone, because the same command sets the pod clock. Mirrors Dash's
     * `SET_BASAL_PROFILE` / `RESUME_DELIVERY` confirmation handling.
     */
    private suspend fun onBasalProgramConfirmed(timestamp: Long, endPumpId: Long, timeZone: PodTimeZone?) {
        podStateManager.deliverySuspended = false
        podStateManager.activeTempBasalStartTime = null
        podStateManager.activeTempBasalRate = null
        podStateManager.activeTempBasalDurationMinutes = null
        timeZone?.let { podStateManager.confirmTimeZone(it) } ?: podStateManager.updateTimeZone()
        podStateManager.timeChangeInProgress = false
        syncTempBasalStopped(timestamp, endPumpId)
        notificationManager.dismiss(NotificationId.OMNIPOD_TIME_OUT_OF_SYNC)
    }

    /**
     * Clears the way for a new dose-affecting command, returning false if it must not be sent.
     *
     * A [O5PodStateManager.pendingDoseCommand] means an earlier dose may or may not have
     * reached the pod. Issuing another one on top of that risks stacking a second dose onto a
     * first that did land, so this first tries to settle the question the same way OmnipodKit's
     * `PodCommsSession.tryToResolvePendingCommand` does - read status, reconcile, and proceed
     * only if the pending marker actually cleared.
     *
     * Note this resolves rather than merely refuses: in the ordinary case where the pod is
     * reachable again, the status read settles the outcome and the new command goes ahead
     * normally. Refusal is reserved for a pod that still cannot be reached or whose status
     * leaves the earlier dose undecided.
     *
     * Deliberately *not* applied to pod deactivation. Blocking a user from taking a pod off
     * because the driver is unsure about a temp basal is the wrong trade, and deactivation
     * never sets a pending marker of its own.
     */
    private suspend fun pendingDoseResolved(): Boolean {
        if (podStateManager.pendingDoseCommand == null) return true
        return try {
            fetchStatus()
            reconcilePendingDoseLocked()
            val resolved = podStateManager.pendingDoseCommand == null
            if (!resolved) {
                aapsLogger.warn(LTag.PUMP, "O5 refusing new dose command: an earlier dose is still unresolved after a status read")
            }
            resolved
        } catch (e: Exception) {
            aapsLogger.warn(LTag.PUMP, "O5 refusing new dose command: could not read status to resolve the pending dose: ${e.message}")
            reportPodFault()
            false
        }
    }

    private fun unresolvedDoseResult(): PumpEnactResult =
        pumpEnactResultProvider.get().success(false).enacted(false)
            .comment(podFaultDescription() ?: rh.gs(Omnipod5Strings.omnipod_5_error_unresolved_dose_pending))

    /**
     * Whether a dose command waits for its confirmation. Then no other command is sent to the pod, also none that
     * gives no insulin: a silence of alerts, a test beep, an alert setting.
     *
     * Such a command can move the pod's last programming sequence. A real Dash pod did so for an alert setting and for
     * a test beep (firmware 4.10.0, 2026-12-09, `RealDashPodResponseTest`). That number is the proof that the pod took
     * the waiting dose command, and for a small bolus, which ends before the next status read, the only proof. With
     * another number in its place a bolus the pod gave would be recorded as not given. Dash refuses these commands in
     * the same way (`requireNoActiveCommand`).
     */
    private fun doseWaits(): Boolean = podStateManager.pendingDoseCommand != null

    /**
     * Whether the pod's delivery status positively shows [pending] took effect - the fallback
     * for when the sequence number cannot decide it (mirrors OmnipodKit's
     * `checkCommandAgainstStatus`).
     *
     * Deliberately only ever answers true on a *positive* observation. "Not currently
     * bolusing" is not evidence a bolus happened, so [O5PodStateManager.PendingDoseType.BOLUS]
     * uses a running bolus as confirmation. Scheduled basal alone cannot prove a new
     * basal program, since the old program may still be running.
     *
     * "No temp basal runs" is no proof of a cancel when the pod stopped by itself, with a fault: then no temp basal runs
     * in any case. A real pod that ran empty refused the cancel, and the cancel was reported as done (2026-12-28). For
     * such a pod only the sequence number counts.
     */
    private fun confirmedByDeliveryStatus(pending: O5PodStateManager.PendingDoseCommand): Boolean {
        val status = podStateManager.deliveryStatus ?: return false
        return when (pending.type) {
            O5PodStateManager.PendingDoseType.BOLUS             -> status.bolusDeliveringActive()
            O5PodStateManager.PendingDoseType.TEMP_BASAL_START  -> status.tempBasalActive()
            O5PodStateManager.PendingDoseType.TEMP_BASAL_CANCEL -> !status.tempBasalActive() && !podStateManager.isPodKaput
            O5PodStateManager.PendingDoseType.BASAL_PROGRAM     -> false
            O5PodStateManager.PendingDoseType.SUSPEND           -> status.suspended()
        }
    }

    private fun pendingDoseAccepted(): Boolean {
        val pending = podStateManager.pendingDoseCommand ?: return false
        return pending.confirmedByStatus || confirmedByDeliveryStatus(pending) ||
            pending.isLastOnPod(podStateManager.sequenceNumberOfLastProgrammingCommand)
    }

    private fun requirePodId(): Int =
        podStateManager.podId?.toInt() ?: throw IllegalStateException("O5 pod not paired")


    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult =
        setNewBasalProfile(profile, OmnipodCommandType.SET_BASAL_PROFILE)

    private suspend fun setNewBasalProfile(
        profile: PumpProfile,
        historyType: OmnipodCommandType = OmnipodCommandType.SET_BASAL_PROFILE
    ): PumpEnactResult = withDoseLock { setNewBasalProfileLocked(profile, historyType) }

    /**
     * Runs a dose command under the dose lock. A dose the pod did not confirm is checked on the pod at once, still in
     * this command. When that check gets no answer either, the status read that settles the dose is queued here,
     * before this command ends, so the queue is not empty in between. The check every minute stays for a pod that is
     * out of reach longer.
     *
     * The answer of the pod to the command is judged at once ([updateAlerts]): a resume ends "delivery suspended"
     * without waiting for the next status read. Dash does the same on each answer of the pod. A command that left the
     * pod stopped (a profile write whose new basal was lost, for example) also queues one status read, because while
     * the command runs a stop is a step of the change: see [OmnipodAlerts.suspendedNotRaised].
     */
    private suspend fun <T> withDoseLock(block: suspend () -> T): T =
        try {
            doseMutex.withLock {
                try {
                    block()
                } finally {
                    checkUnconfirmedDoseLocked()
                }
            }
        } finally {
            // Each answer of the pod carries its status: the reservoir and the time of the last answer are shown now,
            // not only after the next status read. This also updates the alerts.
            syncPumpFlows()
            queueStatusReadAfterDoseCommand()
        }

    private suspend fun checkUnconfirmedDoseLocked(): DoseOutcome {
        if (podStateManager.activationProgress != ActivationProgress.COMPLETED || podStateManager.pendingDoseCommand == null) return DoseOutcome.OPEN
        return try {
            fetchStatus()
            reconcilePendingDoseLocked()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            aapsLogger.warn(LTag.PUMP, "O5 could not check the unconfirmed dose: ${e.message}")
            // A pod in alarm answers with its alarm page. That page is the last word on a pending dose.
            if (podStateManager.isPodKaput) reconcilePendingDoseLocked() else DoseOutcome.OPEN
        }
    }

    /**
     * A command failed, but its answer may only be lost. Before the result is built, the pod is read once, so the
     * result says what the pod did and not only that the answer is missing.
     *
     * Only the unconfirmed command of [type] that has [historyId] counts. An earlier command of the same call (the
     * temp basal cancel before a new temp basal, the suspend before a basal program) is settled too, but it does not
     * make this command taken.
     */
    private suspend fun checkFailedCommandLocked(type: O5PodStateManager.PendingDoseType, historyId: Long?): DoseOutcome {
        val pending = podStateManager.pendingDoseCommand ?: return DoseOutcome.OPEN
        if (pending.type != type || pending.historyId != historyId) {
            checkUnconfirmedDoseLocked()
            return DoseOutcome.OPEN
        }
        return checkUnconfirmedDoseLocked()
    }

    private fun queueStatusReadAfterDoseCommand() {
        if (podStateManager.activationProgress != ActivationProgress.COMPLETED) return
        val reason = when {
            podStateManager.pendingDoseCommand != null -> Omnipod5Strings.omnipod_5_unconfirmed_command
            !podStateManager.isPodKaput && omnipodAlerts.suspendedNotRaised(podStateManager.deliveryStatus == DeliveryStatus.SUSPENDED) ->
                OmnipodCommonStrings.omnipod_common_pod_left_stopped
            else                                       -> return
        }
        // Queue-worker deadlock guard - don't unwrap the .launch. See CommandQueue kdoc.
        pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.readStatus(rh.gs(reason)) }
    }

    private suspend fun setNewBasalProfileLocked(
        profile: PumpProfile,
        historyType: OmnipodCommandType
    ): PumpEnactResult {
        if (!podStateManager.isActivationCompleted) {
            // Pod not activated yet - deferred, not an actual write, same as Dash. The second activation step programs
            // the basal itself. A write between the two steps reached a real pod on 2026-11-16: the pod ran the basal
            // before the cannula step, and its records came under a pump AAPS did not know yet.
            // enacted=false => no PROFILE_SET_OK.
            return pumpEnactResultProvider.get().success(true).enacted(false)
        }
        if (!pendingDoseResolved()) return unresolvedDoseResult()
        val basalProgram = mapProfileToBasalProgram(profile, PumpType.OMNIPOD_5)
        val historyId = history.createRecord(
            commandType = historyType,
            initialResult = InitialResult.NOT_SENT,
            basalProfileRecord = BasalValuesRecord(profile.getBasalValues().toList())
        )
        return try {
            // This write has one history entry for both commands. It is kept here, not by the suspend.
            if (podStateManager.deliveryStatus?.suspended() != true) suspendDeliveryLocked(historyId = null)

            avoidSequenceClash()
            val currentTime = nowMillis()
            podStateManager.pendingDoseCommand = O5PodStateManager.PendingDoseCommand(
                type = O5PodStateManager.PendingDoseType.BASAL_PROGRAM,
                startedAt = nowMillis(),
                sequenceNumber = podStateManager.msgSequenceNumber.toShort(),
                historyId = historyId,
                requestedBasalProgram = basalProgram,
                basalTimeZone = PodTimeZone.now(currentTime)
            )
            armStatusChecker()
            val basalBeeps = preferences.get(OmnipodBooleanPreferenceKey.BasalBeepsEnabled)
            val cmd = ProgramBasalCommand.Builder()
                .setUniqueId(requirePodId())
                .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
                .setNonce(FIXED_NONCE)
                .setBasalProgram(basalProgram)
                .setProgramReminder(ProgramReminder(atStart = basalBeeps, atEnd = false, atInterval = 0))
                .setCurrentTime(currentTime)
                .build()
            runPodOperation { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
            val accepted = pendingDoseAccepted()
            reconcilePendingDoseLocked()
            if (!accepted || podStateManager.pendingDoseCommand != null) return unresolvedDoseResult()
            // PROFILE_SET_OK is posted centrally (CommandQueue) on success && enacted.
            disableSuspendAlerts()
            pumpEnactResultProvider.get().success(true).enacted(true)
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "Error in O5 setNewBasalProfile", e)
            val outcome = checkFailedCommandLocked(O5PodStateManager.PendingDoseType.BASAL_PROGRAM, historyId)
            if (outcome == DoseOutcome.TAKEN) {
                aapsLogger.info(LTag.PUMP, "O5 the answer to the basal program was lost, but the pod took it")
                disableSuspendAlerts()
                return pumpEnactResultProvider.get().success(true).enacted(true)
            }
            // NOT_TAKEN: the check marked the history entry already.
            if (outcome != DoseOutcome.NOT_TAKEN) {
                history.markSendingFailure(historyId)
                history.markFailure(historyId)
            }
            // The failed result raises CoreAlert.PROFILE_UPDATE_FAILED in the core, with this text
            handleCommandFailure(Omnipod5Strings.omnipod_5_error_setting_basal_profile_might_have_failed)
        }
    }

    override fun isThisProfileSet(profile: PumpProfile): Boolean {
        // No basal write is asked for before the activation is done, same as Dash: see setNewBasalProfileLocked.
        if (!podStateManager.isActivationCompleted) return true
        // A pod that has a fault or is deactivated takes no basal any more. Answering "not set" here made the
        // keep-alive try a profile write every 5 minutes, which the pod refuses, and so a second alarm "Profile not
        // set in the pump" came on top of the fault. A deactivation whose answer was lost leaves the pod DEACTIVATED
        // and suspended, with the same result. Same as Dash.
        if (podStateManager.isPodKaput) return true
        if (podStateManager.deliverySuspended) return false
        return mapProfileToBasalProgram(profile, PumpType.OMNIPOD_5) == podStateManager.basalProgram
    }

    /** The confirmed basal program as hourly rates, including the pod's 0.05 U/h rounding. */
    override fun deliveredBasal(): List<Profile.ProfileValue>? =
        if (!podStateManager.isActivationCompleted) null
        else podStateManager.basalProgram?.hourlyRates()?.mapIndexed { hour, rate -> Profile.ProfileValue(T.hours(hour.toLong()).secs().toInt(), rate) }

    override fun clearAllTables() = runBlocking { o5HistoryDatabase.historyRecordDao().deleteAll() }


    private val _lastDataTime = MutableStateFlow(0L)
    override val lastDataTime: StateFlow<Long> = _lastDataTime

    private val _lastBolusTime = MutableStateFlow<Long?>(null)
    override val lastBolusTime: StateFlow<Long?> = _lastBolusTime

    private val _lastBolusAmount = MutableStateFlow<PumpInsulin?>(null)
    override val lastBolusAmount: StateFlow<PumpInsulin?> = _lastBolusAmount

    override val baseBasalRate: PumpRate
        get() {
            val rate = if (podStateManager.alarmType != null) 0.0
            else podStateManager.basalProgram?.rateAt(nowMillis(), podStateManager.timeZoneOffset) ?: 0.0
            return PumpRate(rate)
        }

    private val _reservoirLevel = MutableStateFlow(PumpInsulin(0.0))
    override val reservoirLevel: StateFlow<PumpInsulin> = _reservoirLevel

    override val batteryLevel: StateFlow<Int?> = MutableStateFlow(null)

    /**
     * Tells [OmnipodAlerts] what the pod reports now: its fault, its alert slots and whether it is suspended. Also ends
     * "delivery not confirmed" once no dose command waits to be settled, and checks that the pod's certificate is here.
     *
     * A fault first found while the pod is being deactivated does not ring: the user is already changing the pod. It
     * is still written to the history, because it tells why insulin stopped before the pod change.
     *
     * Internal (rather than private) to allow unit testing within this module.
     */
    internal fun updateAlerts() {
        val deactivating = commandQueue.isCustomCommandInQueue(CommandDeactivatePod::class)
        val fault = when {
            podStateManager.podStatus == PodStatus.ALARM -> podStateManager.alarmType ?: AlarmType.UNKNOWN
            // The pod was not set up in time and has stopped: a pod error
            podStateManager.isPodActivationTimeExceeded  -> AlarmType.UNKNOWN
            else                                         -> null
        }
        val unannouncedFault = omnipodAlerts.update(
            PodAlertState(
                podId = podStateManager.podId,
                activationComplete = podStateManager.isActivationCompleted,
                fault = fault,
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
            O5PodFaultTexts
        ) { slots -> commandQueue.customCommand(CommandSilenceAlerts(slots)).success }
        if (unannouncedFault != null) {
            val text = podFaultDescription() ?: unannouncedFault.toString()
            val serial = serialNumber()
            pluginScope.launch {
                try {
                    pumpSync.insertAnnouncement(error = text, pumpId = nowMillis(), pumpType = PumpType.OMNIPOD_5, pumpSerial = serial)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    aapsLogger.error(LTag.PUMP, "O5 could not write the announcement of the fault found during deactivation", e)
                }
            }
        }
        if (podStateManager.pendingDoseCommand == null) omnipodAlerts.deliveryNotConfirmed(false)
        val missing = if (fault == null) missingCertificate() else null // a pod with a fault has stopped and goes out
        omnipodAlerts.certificateMissing(
            active = missing != null,
            text = missing?.let { Omnipod5Strings.omnipod_5_alert_certificate_missing.withArgs(formatControllerId(it)) }
        )
    }

    /**
     * The controller id of the certificate that the paired pod needs and this phone does not have, else null.
     *
     * A settings export holds the pod but not its certificate, which is a secret that stays on its phone. After an import
     * on a new phone each connection to the pod fails, and without this the user sees only a pod that does not answer.
     */
    private fun missingCertificate(): Long? {
        if (podStateManager.podId == null || podStateManager.ltk == null) return null
        return podStateManager.controllerId?.takeIf { !O5RegistrationData.contains(it) }
    }

    private fun syncPumpFlows() {
        updateAlerts()
        _lastDataTime.value = podStateManager.lastStatusResponseReceived ?: 0L
        _lastBolusTime.value = podStateManager.lastBolusStartTime
        _lastBolusAmount.value = podStateManager.lastBolusRequestedUnits?.let { PumpInsulin(it) }
        // A pod reports its reservoir only below 50 U, so a pod that has not reported it counts as "over 50 U". With no
        // pod at all there is no insulin: 0 U, as Dash reports, and not a full pod (nightscout/AndroidAPS#5566). No
        // key means no pod, as in getPumpStatus.
        _reservoirLevel.value = PumpInsulin(
            if (podStateManager.ltk == null) 0.0
            else podStateManager.reservoirPulsesRemaining?.let { it * PodConstants.POD_PULSE_BOLUS_UNITS }
                ?: RESERVOIR_OVER_50_UNITS_DEFAULT
        )
    }


    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult =
        withDoseLock { deliverTreatmentLocked(detailedBolusInfo) }

    private suspend fun deliverTreatmentLocked(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        require(detailedBolusInfo.carbs == 0.0) { detailedBolusInfo.toString() }
        require(detailedBolusInfo.insulin > 0) { detailedBolusInfo.toString() }

        if (!pendingDoseResolved()) {
            return pumpEnactResultProvider.get().success(false).enacted(false).bolusDelivered(0.0)
                .comment(rh.gs(Omnipod5Strings.omnipod_5_error_unresolved_dose_pending))
        }
        try {
            bolusDeliveryInProgress = true
            syncPumpFlows()
            // The pod gives whole pulses of 0.05 U, and the command refuses any other amount. The amount is rounded down to
            // the pulse here, before anything is stored, so the records keep what the pod is asked to give. Down, as the
            // core rounds a dose: the pod never gives more than was asked.
            val requestedUnits = Round.floorTo(detailedBolusInfo.insulin, PodConstants.POD_PULSE_BOLUS_UNITS)
            if (requestedUnits <= 0.0) {
                return pumpEnactResultProvider.get().success(false).enacted(false).bolusDelivered(0.0)
                    .comment(rh.gs(Omnipod5Strings.omnipod_5_error_bolus_too_small))
            }
            if (requestedUnits > reservoirLevel.value.cU) {
                return pumpEnactResultProvider.get().success(false).enacted(false).bolusDelivered(0.0)
                    .comment(rh.gs(Omnipod5Strings.omnipod_5_error_not_enough_insulin))
            }
            if (podStateManager.deliveryStatus?.bolusDeliveringActive() == true) {
                return pumpEnactResultProvider.get().success(false).enacted(false).bolusDelivered(0.0)
                    .comment(rh.gs(Omnipod5Strings.omnipod_5_error_bolus_already_in_progress))
            }

            try {
                avoidSequenceClash()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMP, "O5 the status read before the bolus failed, the bolus is not sent", e)
                return pumpEnactResultProvider.get().success(false).enacted(false).bolusDelivered(0.0)
                    .comment(reportPodFault() ?: rh.gs(CoreUiStrings.pump_unreachable))
            }
            val bolusBeepsKey = if (detailedBolusInfo.bolusType == BS.Type.SMB) OmnipodBooleanPreferenceKey.SmbBeepsEnabled
            else OmnipodBooleanPreferenceKey.BolusBeepsEnabled
            val bolusBeeps = preferences.get(bolusBeepsKey)
            // Built before anything is stored: a command that cannot be built must leave no record behind.
            val cmd = ProgramBolusCommand.Builder()
                .setUniqueId(requirePodId())
                .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
                .setNonce(FIXED_NONCE)
                .setNumberOfUnits(requestedUnits)
                .setDelayBetweenPulsesInEighthSeconds(BOLUS_DELAY_BETWEEN_PULSES_EIGHTH_SECONDS)
                .setProgramReminder(ProgramReminder(atStart = bolusBeeps, atEnd = bolusBeeps, atInterval = 0))
                .setO5BolusInfo(mealUnits = 0.0, correctionUnits = requestedUnits)
                .build()
            val startedAt = nowMillis()
            val historyId = history.createRecord(
                commandType = OmnipodCommandType.SET_BOLUS,
                date = startedAt,
                initialResult = InitialResult.NOT_SENT,
                bolusRecord = BolusRecord(
                    requestedUnits,
                    BolusType.fromBolusInfoBolusType(detailedBolusInfo.bolusType)
                )
            )

            val pendingDose = O5PodStateManager.PendingDoseCommand(
                type = O5PodStateManager.PendingDoseType.BOLUS,
                requestedUnits = requestedUnits,
                bolusType = detailedBolusInfo.bolusType,
                startedAt = startedAt,
                sequenceNumber = podStateManager.msgSequenceNumber.toShort(),
                historyId = historyId
            )
            podStateManager.pendingDoseCommand = pendingDose

            var commandMayHaveBeenSent = false
            var commandSentAt: TimeMark? = null
            val ret = try {
                runPodOperation(onEvent = { event ->
                    rememberBolusAcceptance(startedAt, event)
                    if (event.isCommandSent()) {
                        commandSentAt = clock.markNow()
                        commandMayHaveBeenSent = true
                        markBolusRecordExpected(startedAt)
                        runBlocking(aapsIoDispatcher) {
                            pumpSync.syncBolusWithPumpId(
                                timestamp = startedAt,
                                amount = PumpInsulin(requestedUnits),
                                type = detailedBolusInfo.bolusType,
                                pumpId = pendingDose.historyId ?: startedAt,
                                pumpType = PumpType.OMNIPOD_5,
                                pumpSerial = serialNumber()
                            )
                        }
                    }
                }) { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
                failWhenAnsweredWithFault()
                startedBolusResult(pendingDose, requireNotNull(commandSentAt) { "Missing bolus command send time" })
            } catch (throwable: Throwable) {
                aapsLogger.error(LTag.PUMP, "O5 deliverTreatment error: $throwable")
                rememberFaultAnswer()
                val sentAt = commandSentAt
                // Also when the user pressed Stop: the pod is read before the stop, because the stop replaces the
                // sequence number that proves the bolus.
                val takenResult = if (commandMayHaveBeenSent && sentAt != null) lostBolusAnswerResult(pendingDose, sentAt) else null
                takenResult ?: bolusFailedResult(pendingDose, commandMayHaveBeenSent)
            }

            if (detailedBolusInfo.bolusType == BS.Type.SMB && podStateManager.pendingDoseCommand != null) {
                notifyUnconfirmed(Omnipod5Strings.omnipod_5_error_uncertain_smb.withArgs(requestedUnits))
            } else if (podStateManager.pendingDoseCommand != null && podFaultDescription() == null) {
                notifyUnconfirmed(Omnipod5Strings.omnipod_5_error_bolus_delivery_status_uncertain)
            }
            return ret
        } finally {
            bolusCanceled = false
            bolusDeliveryInProgress = false
        }
    }

    /**
     * The result of a bolus the pod took: waits until the pod ends it and counts what it gave. When the end cannot be
     * read, the whole amount is reported, with the comment that the result is not certain.
     */
    private suspend fun startedBolusResult(pendingDose: O5PodStateManager.PendingDoseCommand, commandSentAt: TimeMark): PumpEnactResult {
        val requestedUnits = pendingDose.requestedUnits ?: 0.0
        armStatusChecker()
        val completion = waitForBolusDeliveryToComplete(requestedUnits, commandSentAt)
        val deliveredUnits = completion.deliveredUnits
        val accepted = podStateManager.pendingDoseCommand?.confirmedByStatus == true
        return if (deliveredUnits != null && accepted) {
            finalizeBolus(podStateManager.pendingDoseCommand ?: pendingDose, deliveredUnits)
            // A pod in alarm that gave less than asked stopped the bolus on its own. What it gave is counted,
            // but the bolus is not a success. A bolus given in full before the alarm still is. After a reset the pod does
            // not say what it gave.
            val podStoppedBolus = podStateManager.countersReset || podStateManager.isPodKaput &&
                deliveredUnits < requestedUnits - PodConstants.POD_PULSE_BOLUS_UNITS / 2
            pumpEnactResultProvider.get().success(!podStoppedBolus).enacted(true).bolusDelivered(deliveredUnits).also {
                if (podStoppedBolus) it.comment(stoppedBolusText())
            }
        } else {
            pumpEnactResultProvider.get().success(true).enacted(true).bolusDelivered(requestedUnits)
                .comment(rh.gs(Omnipod5Strings.omnipod_5_error_bolus_delivery_status_uncertain))
        }
    }

    /**
     * The bolus command was sent, but its answer was lost. The pod is read once before the result is built. When the
     * pod took the bolus (the same sequence number, or a bolus that runs), the result is built as when the answer came.
     * Returns null when the pod did not take it, and the command is then settled as not given. Returns null also when
     * the pod gives no answer: then the bolus is not known yet, and the command stays open.
     */
    private suspend fun lostBolusAnswerResult(pendingDose: O5PodStateManager.PendingDoseCommand, commandSentAt: TimeMark): PumpEnactResult? {
        try {
            fetchStatus()
            checkPodKaput()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            aapsLogger.warn(LTag.PUMP, "O5 could not read the pod after the bolus answer was lost: ${e.message}")
            return null
        }
        val pending = podStateManager.pendingDoseCommand
        if (pending == null || pending.startedAt != pendingDose.startedAt || !pendingDoseAccepted()) {
            // The pod answered. The command is settled with that answer now, so a bolus the pod did not take is
            // reported as not given, and only a bolus the pod said nothing about is "not known yet".
            reconcilePendingDoseLocked()
            return null
        }
        if (!pending.confirmedByStatus) podStateManager.pendingDoseCommand = pending.copy(confirmedByStatus = true)
        aapsLogger.info(LTag.PUMP, "O5 the answer to the bolus was lost, but the pod took it")
        return try {
            startedBolusResult(pendingDose, commandSentAt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "O5 the pod took the bolus, but its end could not be read: ${e.message}")
            null
        }
    }

    /**
     * The result of a bolus that failed, or whose answer was lost and is not known yet.
     *
     * Not known yet: the command went out, and the pod gave no answer to the status read after it. The whole amount is
     * then reported as given, as the Dash driver does, and "delivery not confirmed" rings. The record has the whole
     * amount already, no new dose goes out before a status read has settled this one, and that read sets the record to
     * what the pod gave. A report "not given" would raise the bolus alarm for insulin that the pod can have given, and
     * the user could give it again.
     */
    private suspend fun bolusFailedResult(pendingDose: O5PodStateManager.PendingDoseCommand, commandMayHaveBeenSent: Boolean): PumpEnactResult {
        if (!commandMayHaveBeenSent && podStateManager.pendingDoseCommand?.confirmedByStatus != true) {
            podStateManager.pendingDoseCommand = null
            pendingDose.historyId?.let {
                history.markSendingFailure(it)
                history.markFailure(it)
            }
        } else {
            // No later answer of a pod that reset says more about the bolus.
            if (podStateManager.countersReset) reconcilePendingDoseLocked()
            if (bolusCanceled) stopUnconfirmedBolus(pendingDose)
            armStatusChecker()
        }
        val faultDescription = reportPodFault()
        val stoppedUnits = podStateManager.lastBolusDeliveredUnits.takeIf { podStateManager.lastBolusStartTime == pendingDose.startedAt }
        if (podStateManager.pendingDoseCommand == null && stoppedUnits != null) {
            return pumpEnactResultProvider.get().success(faultDescription == null).enacted(true).bolusDelivered(stoppedUnits)
                .comment(stoppedBolusText())
        }
        val notKnownYet = commandMayHaveBeenSent && !bolusCanceled && faultDescription == null &&
            podStateManager.pendingDoseCommand?.startedAt == pendingDose.startedAt
        if (notKnownYet) {
            return pumpEnactResultProvider.get().success(true).enacted(true).bolusDelivered(pendingDose.requestedUnits ?: 0.0)
                .comment(rh.gs(Omnipod5Strings.omnipod_5_error_bolus_delivery_status_uncertain))
        }
        return pumpEnactResultProvider.get().success(bolusCanceled).enacted(false)
            .comment(faultDescription ?: rh.gs(Omnipod5Strings.omnipod_5_error_bolus_delivery_status_uncertain))
    }

    /**
     * The user stops a bolus that the pod did not confirm, and the status read after it got no answer. The stop is sent
     * until the pod answers it, as for a bolus that runs. That answer settles the bolus.
     */
    private suspend fun stopUnconfirmedBolus(pendingDose: O5PodStateManager.PendingDoseCommand) {
        repeat(BOLUS_RETRIES) { attempt ->
            // Settled: the pod answered that it did not take the bolus, or a stop before this one ended it
            if (podStateManager.pendingDoseCommand?.startedAt != pendingDose.startedAt) return
            if (attempt > 0) clock.sleep(BOLUS_RETRY_INTERVAL_MS)
            try {
                cancelBolus()
                checkPodKaput()
                reconcilePendingDoseLocked()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.warn(LTag.PUMP, "O5 bolus stop outcome is unknown: ${e.message}")
                // A pod in alarm answers with its alarm page, which is the last word on the bolus: see getPumpStatus
                if (podStateManager.isPodKaput) {
                    reconcilePendingDoseLocked()
                    return
                }
            }
        }
    }

    private data class BolusCompletion(val deliveredUnits: Double?)

    /**
     * @param showsProgress false for a basal correction. The queue shows the progress box of a user bolus from the time it
     * was queued, and a correction that runs before it must not write into that box.
     */
    private fun waitForBolusDeliveryToComplete(
        requestedUnits: Double,
        commandSentAt: TimeMark,
        showsProgress: Boolean = true
    ): BolusCompletion {
        val totalPulses = (requestedUnits / PodConstants.POD_PULSE_BOLUS_UNITS).roundToLong()
        val pulseIntervalMs = BOLUS_DELAY_BETWEEN_PULSES_EIGHTH_SECONDS.toLong() * 1000 / 8
        val deliveryDurationMs = totalPulses * pulseIntervalMs
        val confirmationTimeMs = deliveryDurationMs + BOLUS_CONFIRMATION_MARGIN_MS

        // This is an estimate from the send time, not live feedback from the pod.
        while (!bolusCanceled) {
            val elapsedMs = commandSentAt.elapsedNow().inWholeMilliseconds
            val estimatedPulses = (elapsedMs / pulseIntervalMs).coerceIn(0L, totalPulses)
            val delivered = PumpInsulin(estimatedPulses * PodConstants.POD_PULSE_BOLUS_UNITS)

            if (showsProgress) {
                if (elapsedMs < deliveryDurationMs) {
                    bolusProgressData.updateProgress(delivered = delivered)
                } else {
                    bolusProgressData.updateProgress(
                        percent = 99,
                        status = Omnipod5Strings.omnipod_5_checking_delivery_status,
                        delivered = delivered
                    )
                }
            }

            val remainingMs = confirmationTimeMs - elapsedMs
            if (remainingMs <= 0L) break
            clock.sleep(minOf(1000L, remainingMs))
        }

        repeat(BOLUS_RETRIES) {
            try {
                if (bolusCanceled) cancelBolus() else fetchStatus()
                // Its own coroutine, as before: a cancel of the caller does not end it.
                runBlocking(aapsIoDispatcher) { checkPodKaput() }
            } catch (e: Exception) {
                aapsLogger.debug(LTag.PUMP, "waitForBolusDeliveryToComplete errorGettingStatus=$e")
                reportPodFault()
                // A pod in alarm answers every status read with its alarm page, which says how much of the bolus is
                // left. No later read says more, so the bolus is settled from it now.
                if (podStateManager.countersReset) return BolusCompletion(requestedUnits)
                if (podStateManager.isPodKaput) {
                    val deliveredPulses = podStateManager.pendingDoseCommand?.deliveredBolusPulses(
                        podStateManager.sequenceNumberOfLastProgrammingCommand,
                        podStateManager.deliveryStatus,
                        podStateManager.bolusPulsesRemaining
                    )
                    if (deliveredPulses != null) {
                        return BolusCompletion(deliveredPulses * PodConstants.POD_PULSE_BOLUS_UNITS)
                    }
                }
                clock.sleep(BOLUS_RETRY_INTERVAL_MS)
                return@repeat
            }
            val bolusActive = podStateManager.deliveryStatus?.bolusDeliveringActive() == true
            if (bolusActive) {
                val remainingPulses = podStateManager.bolusPulsesRemaining
                if (remainingPulses == null) {
                    clock.sleep(BOLUS_RETRY_INTERVAL_MS)
                    return@repeat
                }
                val remainingUnits = remainingPulses.toInt() * PodConstants.POD_PULSE_BOLUS_UNITS
                val delivered = requestedUnits - remainingUnits
                val percent = (delivered / requestedUnits) * 100
                if (showsProgress) bolusProgressData.updateProgress(percent.toInt().coerceIn(0, 99))
                val sleepSeconds = if (bolusCanceled) BOLUS_RETRY_INTERVAL_MS / 1000
                else ceil(remainingUnits / PodConstants.POD_PULSE_BOLUS_UNITS).toLong() * 2 + 3
                clock.sleep(sleepSeconds * 1000)
            } else {
                val deliveredPulses = podStateManager.pendingDoseCommand?.deliveredBolusPulses(
                    podStateManager.sequenceNumberOfLastProgrammingCommand,
                    podStateManager.deliveryStatus,
                    podStateManager.bolusPulsesRemaining
                )
                if (deliveredPulses != null) {
                    return BolusCompletion(deliveredPulses * PodConstants.POD_PULSE_BOLUS_UNITS)
                }
            }
        }
        return BolusCompletion(null)
    }

    private fun markBolusRecordExpected(startedAt: Long) {
        val pending = podStateManager.pendingDoseCommand ?: return
        if (pending.type == O5PodStateManager.PendingDoseType.BOLUS && pending.startedAt == startedAt) {
            podStateManager.pendingDoseCommand = pending.copy(bolusRecordExpected = true)
        }
    }

    /**
     * Call it when a bolus command failed, before another command is sent. Only the answer to the bolus can have changed
     * the pod status then, so a pod with a fault did not take the bolus. A later answer cannot tell that any more when the
     * pod reset: see [O5PodStateManager.countersReset].
     */
    private fun rememberFaultAnswer() {
        val pending = podStateManager.pendingDoseCommand ?: return
        if (podStateManager.isPodKaput && !pending.confirmedByStatus) podStateManager.pendingDoseCommand = pending.copy(answeredWithFault = true)
    }

    /** The link reports a fault as an error, but not when AAPS could not confirm that it got the answer. */
    private fun failWhenAnsweredWithFault() {
        if (podStateManager.isPodKaput && podStateManager.pendingDoseCommand?.confirmedByStatus != true) {
            throw IllegalStateException("The pod answered the bolus with its fault")
        }
    }

    private fun rememberBolusAcceptance(startedAt: Long, event: PodEvent) {
        val response = (event as? PodEvent.ResponseReceived)?.response as? DefaultStatusResponse ?: return
        val pending = podStateManager.pendingDoseCommand ?: return
        if (pending.startedAt != startedAt) return
        val confirmed = pending.withPodAcceptance(response.sequenceNumberOfLastProgrammingCommand, response.deliveryStatus)
        if (confirmed != pending) {
            podStateManager.pendingDoseCommand = confirmed
        }
    }

    private suspend fun finalizeBolus(pending: O5PodStateManager.PendingDoseCommand, deliveredUnits: Double) {
        // Rounded to the pulse: 14 pulses of 0.05 U are 0.7000000000000001 as a plain product, and that was stored.
        val finalUnits = Round.roundTo(deliveredUnits.coerceIn(0.0, pending.requestedUnits ?: deliveredUnits), PodConstants.POD_PULSE_BOLUS_UNITS)
        pending.historyId?.let {
            history.markSent(it)
            history.setTotalAmountDelivered(it, finalUnits)
            history.markSuccess(it)
        }
        if (!pending.isBasalCorrection) {
            pumpSync.syncBolusWithPumpId(
                timestamp = pending.startedAt,
                amount = PumpInsulin(finalUnits),
                type = pending.bolusType ?: BS.Type.NORMAL,
                pumpId = pending.historyId ?: pending.startedAt,
                pumpType = PumpType.OMNIPOD_5,
                pumpSerial = serialNumber()
            )
        }
        if (pending.isStopLastOnPod(podStateManager.sequenceNumberOfLastProgrammingCommand)) {
            pending.bolusCancelHistoryId?.let {
                history.markSent(it)
                history.markSuccess(it)
            }
        }
        val deliveredPulses = if (pending.isBasalCorrection) {
            null
        } else {
            (finalUnits / PodConstants.POD_PULSE_BOLUS_UNITS).roundToLong().toShort()
        }
        podStateManager.completeBolus(
            startedAt = pending.startedAt,
            requestedUnits = pending.requestedUnits ?: finalUnits,
            deliveredUnits = finalUnits,
            deliveredPulses = deliveredPulses
        )
    }

    private fun cancelBolus() {
        ensureConnected()
        val bolusBeeps = preferences.get(OmnipodBooleanPreferenceKey.BolusBeepsEnabled)
        val historyId = podStateManager.pendingDoseCommand?.bolusCancelHistoryId ?: runBlocking { history.createRecord(
            commandType = OmnipodCommandType.CANCEL_BOLUS,
            initialResult = InitialResult.NOT_SENT
        ) }
        val sequenceNumber = podStateManager.msgSequenceNumber.toShort()
        val cmd = StopDeliveryCommand.Builder()
            .setUniqueId(requirePodId())
            .setSequenceNumber(sequenceNumber)
            .setNonce(FIXED_NONCE)
            .setDeliveryType(StopDeliveryCommand.DeliveryType.BOLUS)
            .setBeepType(if (bolusBeeps) BeepType.LONG_SINGLE_BEEP else BeepType.SILENT)
            .build()
        podStateManager.pendingDoseCommand?.let { pending ->
            podStateManager.pendingDoseCommand = pending.copy(
                bolusCancelRequested = true,
                bolusCancelSequenceNumbers = pending.bolusCancelSequenceNumbers.orEmpty() + sequenceNumber,
                bolusCancelHistoryId = historyId
            )
        }
        try {
            runPodOperation(onEvent = { event ->
                val response = (event as? PodEvent.ResponseReceived)?.response as? DefaultStatusResponse
                if (response != null && (response.sequenceNumberOfLastProgrammingCommand.toInt() and 0x0f) == (sequenceNumber.toInt() and 0x0f)) {
                    runBlocking { history.markSent(historyId); history.markSuccess(historyId) }
                }
            }) { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
        } catch (e: Exception) {
            runBlocking { history.markSendingFailure(historyId); history.markFailure(historyId) }
            throw e
        }
    }

    override fun stopBolusDelivering() {
        aapsLogger.info(LTag.PUMP, "O5 stopBolusDelivering called")
        if (bolusDeliveryInProgress) {
            bolusCanceled = true
        }
    }


    override suspend fun setTempBasalAbsolute(
        absoluteRate: Double,
        durationInMinutes: Int,
        enforceNew: Boolean,
        tbrType: PumpSync.TemporaryBasalType
    ): PumpEnactResult = withDoseLock {
        setTempBasalAbsoluteLocked(absoluteRate, durationInMinutes, enforceNew, tbrType)
    }

    private suspend fun setTempBasalAbsoluteLocked(
        absoluteRate: Double,
        durationInMinutes: Int,
        enforceNew: Boolean,
        tbrType: PumpSync.TemporaryBasalType
    ): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "O5 setTempBasalAbsolute: rate=$absoluteRate U/h duration=$durationInMinutes min enforce=$enforceNew type=$tbrType")
        if (!pendingDoseResolved()) return unresolvedDoseResult()
        // The pod runs whole pulses of 0.05 U per hour. The rate is rounded down to them here, as the core rounds a rate,
        // so the pod never runs more than was asked and the records keep the rate the pod runs.
        val podRate = Round.floorTo(absoluteRate, PodConstants.POD_PULSE_BOLUS_UNITS)
        var historyId: Long? = null
        return try {
            if (podStateManager.deliveryStatus?.tempBasalActive() == true) {
                cancelActiveTempBasal()
            }
            avoidSequenceClash()
            val tempBasalBeeps = preferences.get(OmnipodBooleanPreferenceKey.TbrBeepsEnabled)
            // Built before anything is stored: a command that cannot be built must leave no record behind.
            val cmd = ProgramTempBasalCommand.Builder()
                .setUniqueId(requirePodId())
                .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
                .setNonce(FIXED_NONCE)
                .setProgramReminder(ProgramReminder(atStart = tempBasalBeeps, atEnd = tempBasalBeeps, atInterval = 0))
                .setRateInUnitsPerHour(podRate)
                .setDurationInMinutes(durationInMinutes.toShort())
                .build()
            val startedAt = nowMillis()
            historyId = history.createRecord(
                commandType = OmnipodCommandType.SET_TEMPORARY_BASAL,
                date = startedAt,
                initialResult = InitialResult.NOT_SENT,
                tempBasalRecord = TempBasalRecord(durationInMinutes, podRate)
            )
            podStateManager.pendingDoseCommand = O5PodStateManager.PendingDoseCommand(
                type = O5PodStateManager.PendingDoseType.TEMP_BASAL_START,
                requestedRate = podRate,
                requestedDurationMinutes = durationInMinutes.toShort(),
                startedAt = startedAt,
                sequenceNumber = podStateManager.msgSequenceNumber.toShort(),
                historyId = historyId,
                tempBasalType = tbrType
            )
            armStatusChecker()
            runPodOperation { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }

            val accepted = pendingDoseAccepted()
            reconcilePendingDoseLocked()
            if (!accepted || podStateManager.pendingDoseCommand != null) return unresolvedDoseResult()
            queueBasalCorrectionIfNeeded()
            tempBasalSetResult(podRate, durationInMinutes)
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "Error in O5 setTempBasalAbsolute", e)
            // With no record yet, what failed is the cancel of the temp basal that ran. The pod is asked about that one
            // too, before the alert: a cancel the pod took must not ring "not confirmed".
            val outcome = checkFailedCommandLocked(O5PodStateManager.PendingDoseType.TEMP_BASAL_START, historyId)
            if (outcome == DoseOutcome.TAKEN) {
                aapsLogger.info(LTag.PUMP, "O5 the answer to the temp basal was lost, but the pod took it")
                queueBasalCorrectionIfNeeded()
                return tempBasalSetResult(podRate, durationInMinutes)
            }
            // NOT_TAKEN: the check marked the history entry already.
            if (outcome != DoseOutcome.NOT_TAKEN) historyId?.let {
                history.markSendingFailure(it)
                history.markFailure(it)
            }
            notifyUnconfirmed(Omnipod5Strings.omnipod_5_error_setting_temp_basal_might_have_failed)
            handleCommandFailure(Omnipod5Strings.omnipod_5_error_setting_temp_basal_might_have_failed)
        }
    }

    private fun tempBasalSetResult(rate: Double, durationInMinutes: Int): PumpEnactResult =
        pumpEnactResultProvider.get().success(true).enacted(true).isPercent(false).absolute(rate).duration(durationInMinutes)

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult =
        error("Pump doesn't support percent basal rate")

    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult =
        withDoseLock {
            cancelTempBasalLocked(enforceNew)
        }

    private suspend fun cancelTempBasalLocked(enforceNew: Boolean): PumpEnactResult {
        if (!pendingDoseResolved()) return unresolvedDoseResult()
        if (podStateManager.deliveryStatus?.tempBasalActive() != true && pumpSync.expectedPumpState().temporaryBasal == null) {
            return pumpEnactResultProvider.get().success(true).enacted(false)
        }
        return try {
            cancelActiveTempBasal()
            queueBasalCorrectionIfNeeded()
            pumpEnactResultProvider.get().success(true).enacted(true)
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "Error in O5 cancelTempBasal", e)
            val pending = podStateManager.pendingDoseCommand
            if (pending?.type == O5PodStateManager.PendingDoseType.TEMP_BASAL_CANCEL &&
                checkFailedCommandLocked(O5PodStateManager.PendingDoseType.TEMP_BASAL_CANCEL, pending.historyId) == DoseOutcome.TAKEN
            ) {
                aapsLogger.info(LTag.PUMP, "O5 the answer to the temp basal cancel was lost, but the pod took it")
                queueBasalCorrectionIfNeeded()
                return pumpEnactResultProvider.get().success(true).enacted(true)
            }
            notifyUnconfirmed(Omnipod5Strings.omnipod_5_error_cancel_temp_basal_result_is_uncertain)
            handleCommandFailure(Omnipod5Strings.omnipod_5_error_cancel_temp_basal_result_is_uncertain)
        }
    }

    private suspend fun cancelActiveTempBasal() {
        avoidSequenceClash()
        val startedAt = nowMillis()
        val historyId = history.createRecord(
            commandType = OmnipodCommandType.CANCEL_TEMPORARY_BASAL,
            date = startedAt,
            initialResult = InitialResult.NOT_SENT
        )
        podStateManager.pendingDoseCommand = O5PodStateManager.PendingDoseCommand(
            type = O5PodStateManager.PendingDoseType.TEMP_BASAL_CANCEL,
            startedAt = startedAt,
            sequenceNumber = podStateManager.msgSequenceNumber.toShort(),
            historyId = historyId
        )
        armStatusChecker()
        val tempBasalBeeps = preferences.get(OmnipodBooleanPreferenceKey.TbrBeepsEnabled)
        val cmd = StopDeliveryCommand.Builder()
            .setUniqueId(requirePodId())
            .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
            .setNonce(FIXED_NONCE)
            .setDeliveryType(StopDeliveryCommand.DeliveryType.TEMP_BASAL)
            .setBeepType(if (tempBasalBeeps) BeepType.LONG_SINGLE_BEEP else BeepType.SILENT)
            .build()
        runPodOperation { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
        history.markSent(historyId)
        history.markSuccess(historyId)
        syncTempBasalCancelled(startedAt, historyId)
        podStateManager.pendingDoseCommand = null
        omnipodAlerts.deliveryNotConfirmed(false)
    }

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult =
        pumpEnactResultProvider.get().success(false).enacted(false)
            .comment(rh.gs(Omnipod5Strings.omnipod_5_error_extended_bolus_not_supported))

    override suspend fun cancelExtendedBolus(): PumpEnactResult =
        pumpEnactResultProvider.get().success(false).enacted(false)
            .comment(rh.gs(Omnipod5Strings.omnipod_5_error_extended_bolus_not_supported))

    override val pumpDescription: PumpDescription = Companion.pumpDescription
    override fun manufacturer(): ManufacturerType = ManufacturerType.Insulet
    override fun model(): PumpType = pumpDescription.pumpType
    override fun serialNumber(): String = podStateManager.podId?.toString() ?: UNPAIRED_SERIAL
    override val isFakingTempsByExtendedBoluses: Boolean = false

    override suspend fun loadTDDs(): PumpEnactResult =
        pumpEnactResultProvider.get().success(false).enacted(false)
            .comment(rh.gs(Omnipod5Strings.omnipod_5_error_tdd_not_supported))

    override fun canHandleDST(): Boolean = !isInitialized() || podStateManager.timeZoneOffset != null

    override fun isLoopInvocationAllowed(value: Constraint<Boolean>): Constraint<Boolean> {
        if (isInitialized() && (timeCorrectionNeeded() || timeChangeHandler.isInProgress())) {
            value.set(false, rh.gs(OmnipodCommonStrings.omnipod_common_loop_waiting_for_time_update), this)
        }
        return value
    }

    override fun executeCustomCommand(customCommand: CustomCommand): PumpEnactResult =
        when (customCommand) {
            is CommandPairNewPod      -> pairNewPod()
            is CommandDeactivatePod   -> deactivatePod()
            is CommandInitializePod   -> runBlocking { podActivation.initializePod() }
            is CommandInsertCannula   -> insertCannula()
            // The answer of the pod has the slots it still holds: the silenced ones end at once (withDoseLock)
            is CommandSilenceAlerts   -> silenceAlerts(customCommand.alertTypes)
            is CommandResumeDelivery  -> runBlocking { resumeOrHandleTimeChange() }
            is CommandSuspendDelivery -> suspendDelivery()
            is CommandPlayTestBeep    -> playTestBeep()
            is CommandHandleTimeChange -> runBlocking { handleTimeChange(customCommand.requestedByUser) }
            is CommandUpdateAlertConfiguration -> updateAlertConfiguration()
            is CommandDisableSuspendAlerts     -> disableSuspendAlerts()
            is CommandDeliverBasalCorrection   -> deliverBasalCorrection()
            else                      -> {
                aapsLogger.warn(LTag.PUMP, "Unsupported custom command: " + customCommand::class.qualifiedName)
                pumpEnactResultProvider.get().success(false).enacted(false).comment(
                    rh.gs(OmnipodCommonStrings.omnipod_common_error_unsupported_custom_command, customCommand::class.qualifiedName)
                )
            }
        }

    private fun insertCannula(): PumpEnactResult =
        runBlocking { podActivation.insertCannula() }.also {
            if (it.success) {
                // The pod is active now. A status read takes the reservoir away from its start value at once.
                // Queued here, before this command ends.
                // Queue-worker deadlock guard - don't unwrap the .launch. See CommandQueue kdoc.
                pluginScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    commandQueue.readStatus(rh.gs(OmnipodCommonStrings.omnipod_common_pod_activation_wizard_pod_activated_title))
                }
            }
        }

    private fun pairNewPod(): PumpEnactResult =
        try {
            runPodOperation { bleManager.pairNewPod(it) }
            runBlocking { history.recordSuccess(OmnipodCommandType.INITIALIZE_POD) }
            pumpEnactResultProvider.get().success(true).enacted(true)
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "Error pairing new O5 pod", e)
            runBlocking { history.recordFailure(OmnipodCommandType.INITIALIZE_POD) }
            handleCommandFailure(OmnipodCommonStrings.omnipod_common_error_failed_to_initialize_pod)
        }

    private fun shouldCancelDeliveryBeforeDeactivation(): Boolean =
        podStateManager.activationProgress == ActivationProgress.COMPLETED &&
            podStateManager.isPodRunning &&
            podStateManager.alarmType == null &&
            !podStateManager.isPodKaput &&
            !podStateManager.isSuspended &&
            !podStateManager.deliverySuspended &&
            podStateManager.pendingDoseCommand == null

    private fun deactivatePod(): PumpEnactResult =
        try {
            // The queue opens the link only for a fully activated pod, so a pod that is not is connected here.
            ensureConnected()

            if (shouldCancelDeliveryBeforeDeactivation()) {
                val cancelAll = StopDeliveryCommand.Builder()
                    .setUniqueId(requirePodId())
                    .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
                    .setNonce(FIXED_NONCE)
                    .setDeliveryType(StopDeliveryCommand.DeliveryType.ALL)
                    .setBeepType(BeepType.SILENT)
                    .build()
                runPodOperation { bleManager.sendCommand(cancelAll, DefaultStatusResponse::class, it) }
                podStateManager.deliverySuspended = true
                try {
                    runBlocking { recordNoDelivery(pumpSync.expectedPumpState(), serialNumber()) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    aapsLogger.warn(LTag.PUMP, "O5 could not record zero delivery after cancel all: $e")
                }
            }

            // Read any existing fault before deactivation, while the pod can still answer.
            reportPodFault()
            val cmd = DeactivateCommand.Builder()
                .setUniqueId(requirePodId())
                .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
                .setNonce(FIXED_NONCE)
                .build()
            try {
                runPodOperation { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A pod with a fault answers a deactivation with its alarm status, and the link reports every alarm
                // status as an error (seen on a real pod with fault 0x31, firmware 7.5.1, on 2026-12-16). The pod
                // state has that answer by then: when it says "deactivated", the deactivation is done.
                if (podStateManager.podStatus != PodStatus.DEACTIVATED) throw e
                aapsLogger.info(LTag.PUMP, "O5 the pod answered the deactivation with its alarm status: it is deactivated")
            }
            val podSerial = serialNumber()
            val stoppedAt = podStateManager.deliveryStoppedAt
            bleManager.removeBond()
            podStateManager.reset()
            runBlocking { history.recordSuccess(OmnipodCommandType.DEACTIVATE_POD) }
            omnipodAlerts.podRemoved()
            // What the overview shows of the pod (the reservoir, the last bolus) goes with the pod.
            syncPumpFlows()
            try {
                runBlocking { recordNoDelivery(pumpSync.expectedPumpState(), podSerial, stoppedAt) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.warn(LTag.PUMP, "O5 could not record zero delivery after deactivation: $e")
            }
            pumpEnactResultProvider.get().success(true).enacted(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "Error deactivating O5 pod", e)
            handleCommandFailure(Omnipod5Strings.omnipod_5_error_failed_to_deactivate_pod)
        }

    /**
     * Silences [alertTypes] on the pod, or every active slot when null. A slot the pod does not hold is left out.
     *
     * A dose command that waits is settled first, by a status read. When that read cannot settle it, the silence is
     * not sent, see [doseWaits].
     */
    private fun silenceAlerts(alertTypes: Set<AlertType>?): PumpEnactResult = runBlocking {
        withDoseLock {
            if (!pendingDoseResolved()) return@withDoseLock unresolvedDoseResult()
            val active = podStateManager.activeAlerts ?: emptySet()
            (alertTypes?.intersect(active) ?: active).takeIf { it.isNotEmpty() }?.let { alerts ->
                try {
                    val cmd = SilenceAlertsCommand.Builder()
                        .setUniqueId(requirePodId())
                        .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
                        .setNonce(FIXED_NONCE)
                        .setAlertTypes(alerts)
                        .build()
                    runPodOperation { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
                    history.recordSuccess(OmnipodCommandType.ACKNOWLEDGE_ALERTS)
                    pumpEnactResultProvider.get().success(true).enacted(true)
                } catch (e: Exception) {
                    aapsLogger.error(LTag.PUMP, "Error silencing O5 alerts", e)
                    handleCommandFailure(OmnipodCommonStrings.omnipod_common_error_failed_to_silence_alerts)
                }
            } ?: pumpEnactResultProvider.get().success(false).enacted(false).comment(rh.gs(Omnipod5Strings.omnipod_5_error_no_active_alerts))
        }
    }

    private fun suspendDelivery(): PumpEnactResult = runBlocking {
        withDoseLock {
            try {
                if (!pendingDoseResolved()) return@withDoseLock unresolvedDoseResult()
                podStateManager.timeChangeInProgress = false
                val historyId = history.createRecord(
                    commandType = OmnipodCommandType.SUSPEND_DELIVERY,
                    initialResult = InitialResult.NOT_SENT
                )
                suspendDeliveryLocked(historyId)
                pumpEnactResultProvider.get().success(true).enacted(true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMP, "Error suspending O5 delivery", e)
                handleCommandFailure(OmnipodCommonStrings.omnipod_common_error_failed_to_suspend_delivery)
            }
        }
    }

    /**
     * Stops all delivery. Runs under the dose lock.
     *
     * The record of the unconfirmed command is stored before the command is sent, as for every other dose command.
     * So a suspend whose answer is lost is settled by the next status read ([settlePendingSuspend]), and a pod that
     * did stop is recorded as stopped.
     *
     * @param historyId the history entry of a suspend on its own. Null for the suspend before a basal program: that
     * write has one entry for both commands, and its caller keeps it.
     */
    private suspend fun suspendDeliveryLocked(historyId: Long?) {
        avoidSequenceClash()
        val sequenceNumber = podStateManager.msgSequenceNumber.toShort()
        val basalBeeps = preferences.get(OmnipodBooleanPreferenceKey.BasalBeepsEnabled)
        val cmd = SuspendDeliveryCommand.Builder()
            .setUniqueId(requirePodId())
            .setSequenceNumber(sequenceNumber)
            .setNonce(FIXED_NONCE)
            .setBeepType(if (basalBeeps) BeepType.LONG_SINGLE_BEEP else BeepType.SILENT)
            .build()
        val pending = O5PodStateManager.PendingDoseCommand(
            type = O5PodStateManager.PendingDoseType.SUSPEND,
            startedAt = nowMillis(),
            sequenceNumber = sequenceNumber,
            historyId = historyId
        )
        podStateManager.pendingDoseCommand = pending
        armStatusChecker()
        runPodOperation { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
        onSuspendConfirmed(pending)
    }

    /**
     * Plays one beep on the pod. A dose command that waits is settled first, by a status read. When that read cannot
     * settle it, the beep is not sent, see [doseWaits].
     */
    private fun playTestBeep(): PumpEnactResult = runBlocking {
        withDoseLock {
            if (!pendingDoseResolved()) return@withDoseLock unresolvedDoseResult()
            try {
                val silentReminder = ProgramReminder(atStart = false, atEnd = false, atInterval = 0)
                val cmd = ProgramBeepsCommand.Builder()
                    .setUniqueId(requirePodId())
                    .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
                    .setImmediateBeepType(BeepType.LONG_SINGLE_BEEP)
                    .setBasalReminder(silentReminder)
                    .setTempBasalReminder(silentReminder)
                    .setBolusReminder(silentReminder)
                    .build()
                runPodOperation { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
                history.recordSuccess(OmnipodCommandType.PLAY_TEST_BEEP)
                pumpEnactResultProvider.get().success(true).enacted(true)
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMP, "Error playing O5 test beep", e)
                handleCommandFailure(OmnipodCommonStrings.omnipod_common_error_failed_to_play_test_beep)
            }
        }
    }

    /** Resuming sends the current basal program, which also sets the pod's local time. */
    private suspend fun resumeOrHandleTimeChange(): PumpEnactResult =
        pumpSync.expectedPumpState().profile?.let { setNewBasalProfile(it, OmnipodCommandType.RESUME_DELIVERY) }
            ?: pumpEnactResultProvider.get().success(false).enacted(false).comment(rh.gs(Omnipod5Strings.omnipod_5_error_no_active_profile))

    private suspend fun handleTimeChange(requestedByUser: Boolean): PumpEnactResult = withDoseLock {
        if (!requestedByUser) {
            fetchStatus()
            reconcilePendingDoseLocked()
            if (!timeCorrectionNeeded() || !canCorrectTime()) {
                aapsLogger.info(LTag.PUMP, "Deferring automatic O5 time update")
                return@withDoseLock pumpEnactResultProvider.get().success(true).enacted(false)
            }
        }
        pumpSync.expectedPumpState().profile?.let {
            // Persisted before suspending, so a crash mid-correction can still resume it after restart
            // even though the pod now looks suspended. Any active temp basal is lost here, the same way
            // the Medtrum driver accepts one may be cancelled by its own time update: the loop sets a
            // new one next cycle, this driver does not reconstruct the old one.
            podStateManager.timeChangeInProgress = true
            setNewBasalProfileLocked(it, OmnipodCommandType.SET_TIME)
        } ?: pumpEnactResultProvider.get().success(false).enacted(false).comment(rh.gs(Omnipod5Strings.omnipod_5_error_no_active_profile))
    }

    override suspend fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) {
        aapsLogger.info(LTag.PUMP, "Checking O5 pod time after ${timeChangeType.name}")
        checkTimeChange()
    }

    private fun timeCorrectionNeeded(): Boolean = OmnipodTimeChange.needsCorrection(
        podStateManager.timeZoneOffset, PodTimeZone.now().offset, podStateManager.timeChangeInProgress
    )

    private fun canCorrectTime(): Boolean = OmnipodTimeChange.canProgram(
        isInitialized(),
        podStateManager.deliverySuspended,
        bolusDeliveryInProgress || podStateManager.deliveryStatus?.bolusDeliveringActive() == true,
        podStateManager.pendingDoseCommand != null,
        podStateManager.timeChangeInProgress
    )

    @VisibleForTesting
    internal suspend fun checkTimeChange() {
        if (!timeCorrectionNeeded()) {
            // Also covers a manual command having fixed it outside this polling loop.
            omnipodAlerts.timeDifference(false)
            return
        }
        if (!canCorrectTime() || bleManager.isActivationRunning ||
            commandQueue.isCustomCommandInQueue(CommandHandleTimeChange::class) ||
            commandQueue.isCustomCommandInQueue(CommandSuspendDelivery::class) ||
            commandQueue.isCustomCommandInQueue(CommandDeactivatePod::class) ||
            !timeChangeHandler.tryStart(monotonicMillis())
        ) return
        try {
            val result = commandQueue.customCommand(CommandHandleTimeChange(false))
            if (!result.success) {
                notifyTimeChangeFailure(result.comment)
            } else if (!timeCorrectionNeeded()) {
                omnipodAlerts.timeDifference(false)
                notificationManager.post(
                    NotificationId.TIME_OR_TIMEZONE_CHANGE,
                    OmnipodCommonStrings.omnipod_common_confirmation_time_on_pod_updated,
                    validMinutes = 60
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notifyTimeChangeFailure(e.message)
        } finally {
            timeChangeHandler.finish(monotonicMillis())
        }
    }

    private fun notifyTimeChangeFailure(reason: String?) {
        aapsLogger.error(LTag.PUMP, "Automatic O5 time update failed: $reason")
        // One condition alert: raising it again on each retry does not ring again. It ends when the time is right.
        omnipodAlerts.timeDifference(true)
    }

    /**
     * The pod did not confirm the dose command that just ran: "delivery not confirmed" rings until a status read
     * settles it ([reconcilePendingDoseLocked] ends it).
     */
    private fun notifyUnconfirmed(text: TextRef) {
        if (podStateManager.pendingDoseCommand != null) omnipodAlerts.deliveryNotConfirmed(true, text)
    }


    /** Re-pushes expiration/low-reservoir alert config to the pod when preferences have
     *  changed since the last successful push - safe to call often (see [getPumpStatus]'s
     *  call site), since it's a no-op whenever nothing has changed. Mirrors Dash's
     *  updateAlertConfiguration(), minus its isPodRunning/expiry-negative guards (O5's
     *  activationProgress check below covers the same intent). */
    private fun updateAlertConfiguration(): PumpEnactResult {
        val expirationReminderEnabled = preferences.get(OmnipodBooleanPreferenceKey.ExpirationReminder)
        val expirationReminderHours = preferences.get(OmnipodIntPreferenceKey.ExpirationReminderHours)
        val expirationAlarmEnabled = preferences.get(OmnipodBooleanPreferenceKey.ExpirationAlarm)
        val expirationAlarmHours = preferences.get(OmnipodIntPreferenceKey.ExpirationAlarmHours)
        val lowReservoirAlertEnabled = preferences.get(OmnipodBooleanPreferenceKey.LowReservoirAlert)
        val lowReservoirAlertUnits = preferences.get(OmnipodIntPreferenceKey.LowReservoirAlertUnits)
        val current = O5PodStateManager.SyncedAlertSettings(
            expirationReminderEnabled, expirationReminderHours,
            expirationAlarmEnabled, expirationAlarmHours,
            lowReservoirAlertEnabled, lowReservoirAlertUnits
        )

        if (podStateManager.syncedAlertSettings == current) {
            return pumpEnactResultProvider.get().success(true).enacted(false)
        }
        if (podStateManager.activationProgress != ActivationProgress.COMPLETED) {
            return pumpEnactResultProvider.get().success(true).enacted(false)
        }
        // Not sent while a dose command waits, see doseWaits(). The settings are sent by a later status read: each
        // one comes here again, and they still differ from what the pod has.
        if (doseWaits()) return unresolvedDoseResult()

        return try {
            val alerts = buildO5ExpirationAlerts(podStateManager, preferences, aapsLogger) + AlertConfiguration(
                AlertType.LOW_RESERVOIR,
                enabled = lowReservoirAlertEnabled,
                durationInMinutes = 0,
                autoOff = false,
                AlertTrigger.ReservoirVolumeTrigger((lowReservoirAlertUnits * 10).toShort()),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.XXX
            )
            val cmd = ProgramAlertsCommand.Builder()
                .setUniqueId(requirePodId())
                .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
                .setNonce(FIXED_NONCE)
                .setAlertConfigurations(alerts)
                .build()
            runPodOperation { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
            podStateManager.syncedAlertSettings = current
            runBlocking { history.recordSuccess(OmnipodCommandType.CONFIGURE_ALERTS) }
            pumpEnactResultProvider.get().success(true).enacted(true)
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "Error updating O5 alert configuration", e)
            handleCommandFailure(Omnipod5Strings.omnipod_5_error_failed_to_update_alert_configuration)
        }
    }

    /** Silences the pod's SUSPEND_ENDED alert once delivery has resumed - see
     *  [podStateManager]'s suspendAlertsEnabled doc comment. */
    private fun disableSuspendAlerts(): PumpEnactResult {
        if (!podStateManager.suspendAlertsEnabled) {
            return pumpEnactResultProvider.get().success(true).enacted(false)
        }
        // Not sent while a dose command waits, see doseWaits(). A profile write calls this only after the pod
        // confirmed the write, so there it never waits.
        if (doseWaits()) return unresolvedDoseResult()
        return try {
            val cmd = ProgramAlertsCommand.Builder()
                .setUniqueId(requirePodId())
                .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
                .setNonce(FIXED_NONCE)
                .setAlertConfigurations(
                    listOf(
                        AlertConfiguration(
                            AlertType.SUSPEND_ENDED, enabled = false, durationInMinutes = 0, autoOff = false,
                            AlertTrigger.TimerTrigger(0), BeepType.FOUR_TIMES_BIP_BEEP, BeepRepetitionType.EVERY_MINUTE_AND_EVERY_15_MIN
                        )
                    )
                )
                .build()
            runPodOperation { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
            podStateManager.suspendAlertsEnabled = false
            runBlocking { history.recordSuccess(OmnipodCommandType.CONFIGURE_ALERTS) }
            pumpEnactResultProvider.get().success(true).enacted(true)
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "Error disabling O5 suspend alerts", e)
            handleCommandFailure(Omnipod5Strings.omnipod_5_error_failed_to_update_alert_configuration)
        }
    }


    /**
     * Uses the Dash correction thresholds, cooldown and drift reset.
     * A zero temp basal blocks correction, except within 5 minutes of a bolus (same as Dash).
     * Check only after a temp basal change is finished, not between cancel and replacement.
     * While a dose is pending, its bolus pulses may not be counted yet, so basal looks too high.
     * Drift is not read or reset then.
     */
    private fun needsBasalCorrection(): Boolean {
        val correctionThreshold = -PodConstants.POD_PULSE_BOLUS_UNITS / 2

        if (podStateManager.activationProgress != ActivationProgress.COMPLETED) return false
        if (podStateManager.deliverySuspended || podStateManager.alarmType != null) return false
        if (podStateManager.pendingDoseCommand != null) return false

        podStateManager.lastBasalCorrectionTime?.let {
            if (nowMillis() - it < 2 * 60 * 1000L) return false
        }

        val drift = podStateManager.basalDrift

        if (drift >= PodConstants.POD_PULSE_BOLUS_UNITS * 2 || drift <= -PodConstants.POD_PULSE_BOLUS_UNITS * 2) {
            aapsLogger.warn(LTag.PUMP, "Resetting O5 basal drift: drift=${logDecimals(drift, 3)}U")
            podStateManager.basalExpected = podStateManager.basalDelivered
            return false
        }

        if (drift > correctionThreshold) return false

        if (podStateManager.activeTempBasalRate == 0.0) {
            val timeSinceLastBolus = podStateManager.lastBolusStartTime?.let { nowMillis() - it }
            if (timeSinceLastBolus == null || timeSinceLastBolus >= 5 * 60 * 1000L) return false
        }

        return true
    }

    /**
     * Queues the correction after the current command, like Dash. The queued command
     * checks the drift again before it sends anything.
     */
    private fun queueBasalCorrectionIfNeeded() {
        if (!commandQueue.isCustomCommandInQueue(CommandDeliverBasalCorrection::class) && needsBasalCorrection()) {
            // Queue-worker deadlock guard - don't unwrap the .launch. See CommandQueue kdoc.
            // UNDISPATCHED: the command is in the queue before this one ends.
            pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.customCommand(CommandDeliverBasalCorrection()) }
        }
    }

    /** Delivers a single POD_PULSE_BOLUS_UNITS (0.05U) correction bolus to true up basal
     *  drift - see [needsBasalCorrection]. Reuses [waitForBolusDeliveryToComplete] for the
     *  same progress-polling/confirmation logic a regular bolus uses. */
    private fun deliverBasalCorrection(): PumpEnactResult = runBlocking {
        withDoseLock { deliverBasalCorrectionLocked() }
    }

    private fun deliverBasalCorrectionLocked(): PumpEnactResult {
        if (podStateManager.pendingDoseCommand != null) {
            aapsLogger.info(LTag.PUMP, "O5 basal correction skipped: an earlier dose is still unresolved")
            return pumpEnactResultProvider.get().success(false).enacted(false)
        }
        if (!needsBasalCorrection()) {
            aapsLogger.info(LTag.PUMP, "O5 basal correction no longer appropriate")
            return pumpEnactResultProvider.get().success(true).enacted(false)
        }
        podStateManager.lastBasalCorrectionTime = nowMillis()

        val requestedInsulinAmount = PodConstants.POD_PULSE_BOLUS_UNITS
        syncPumpFlows()
        if (requestedInsulinAmount > reservoirLevel.value.cU) {
            aapsLogger.info(LTag.PUMP, "O5 basal correction skipped: not enough insulin in reservoir")
            return pumpEnactResultProvider.get().success(false).enacted(false)
        }
        if (podStateManager.deliveryStatus?.bolusDeliveringActive() == true) {
            aapsLogger.info(LTag.PUMP, "O5 basal correction skipped: bolus already in progress")
            return pumpEnactResultProvider.get().success(false).enacted(false)
        }

        var commandMayHaveBeenSent = false
        var historyId: Long? = null
        return try {
            bolusDeliveryInProgress = true
            aapsLogger.info(LTag.PUMP, "Delivering O5 basal correction")

            val startedAt = nowMillis()
            historyId = runBlocking { history.createRecord(
                commandType = OmnipodCommandType.SET_BOLUS,
                date = startedAt,
                initialResult = InitialResult.NOT_SENT,
                bolusRecord = BolusRecord(requestedInsulinAmount, BolusType.BASAL_CORRECTION)
            ) }
            val pendingDose = O5PodStateManager.PendingDoseCommand(
                type = O5PodStateManager.PendingDoseType.BOLUS,
                requestedUnits = requestedInsulinAmount,
                bolusType = BS.Type.NORMAL,
                startedAt = startedAt,
                isBasalCorrection = true,
                sequenceNumber = podStateManager.msgSequenceNumber.toShort(),
                historyId = historyId
            )
            podStateManager.pendingDoseCommand = pendingDose

            val cmd = ProgramBolusCommand.Builder()
                .setUniqueId(requirePodId())
                .setSequenceNumber(podStateManager.msgSequenceNumber.toShort())
                .setNonce(FIXED_NONCE)
                .setNumberOfUnits(requestedInsulinAmount)
                .setDelayBetweenPulsesInEighthSeconds(BOLUS_DELAY_BETWEEN_PULSES_EIGHTH_SECONDS)
                .setProgramReminder(ProgramReminder(atStart = false, atEnd = false, atInterval = 0))
                .setO5BolusInfo(mealUnits = 0.0, correctionUnits = requestedInsulinAmount)
                .build()
            var commandSentAt: TimeMark? = null
            runPodOperation(onEvent = { event ->
                rememberBolusAcceptance(startedAt, event)
                if (event.isCommandSent()) {
                    commandSentAt = clock.markNow()
                    commandMayHaveBeenSent = true
                    markBolusRecordExpected(startedAt)
                }
            }) { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
            failWhenAnsweredWithFault()
            armStatusChecker()
            val completion = waitForBolusDeliveryToComplete(
                requestedInsulinAmount,
                requireNotNull(commandSentAt) { "Missing bolus command send time" },
                showsProgress = false
            )
            val deliveredUnits = completion.deliveredUnits
            if (deliveredUnits != null && podStateManager.pendingDoseCommand?.confirmedByStatus == true) {
                runBlocking { finalizeBolus(podStateManager.pendingDoseCommand ?: pendingDose, deliveredUnits) }
                aapsLogger.info(LTag.PUMP, "O5 basal correction delivered: $deliveredUnits U")
                pumpEnactResultProvider.get().success(true).enacted(true).bolusDelivered(deliveredUnits)
            } else {
                pumpEnactResultProvider.get().success(true).enacted(true).bolusDelivered(requestedInsulinAmount)
                    .comment(rh.gs(Omnipod5Strings.omnipod_5_error_bolus_delivery_status_uncertain))
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "O5 basal correction delivery failed", e)
            rememberFaultAnswer()
            if (!commandMayHaveBeenSent && podStateManager.pendingDoseCommand?.confirmedByStatus != true) {
                podStateManager.pendingDoseCommand = null
                historyId?.let { runBlocking { history.markSendingFailure(it); history.markFailure(it) } }
            } else {
                armStatusChecker()
            }
            handleCommandFailure(Omnipod5Strings.omnipod_5_error_bolus_delivery_status_uncertain)
        } finally {
            // A Stop that came during the correction was for it. It must not stop the next bolus.
            bolusCanceled = false
            bolusDeliveryInProgress = false
        }
    }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "omnipod_5_settings",
        title = Omnipod5Strings.omnipod_5_name,
        items = listOfNotNull(
            PreferenceSubScreenDef(
                key = "omnipod_5_beeps",
                title = OmnipodCommonStrings.omnipod_common_preferences_category_confirmation_beeps,
                items = listOf(
                    OmnipodBooleanPreferenceKey.BolusBeepsEnabled,
                    OmnipodBooleanPreferenceKey.BasalBeepsEnabled,
                    OmnipodBooleanPreferenceKey.SmbBeepsEnabled,
                    OmnipodBooleanPreferenceKey.TbrBeepsEnabled
                )
            ),
            PreferenceSubScreenDef(
                key = "omnipod_5_alerts",
                title = OmnipodCommonStrings.omnipod_common_preferences_category_alerts,
                items = listOf(
                    OmnipodBooleanPreferenceKey.ExpirationReminder,
                    OmnipodIntPreferenceKey.ExpirationReminderHours,
                    OmnipodBooleanPreferenceKey.ExpirationAlarm,
                    OmnipodIntPreferenceKey.ExpirationAlarmHours,
                    OmnipodBooleanPreferenceKey.LowReservoirAlert,
                    OmnipodIntPreferenceKey.LowReservoirAlertUnits
                )
            ),
            if (config.isEngineeringMode()) {
                O5IntentKey.CertificateStore.withCompose(
                    ComposeScreenContent { onBack ->
                        O5CertificateStoreScreen(
                            rh = rh,
                            onBack = onBack,
                        )
                    }
                )
            } else {
                null
            }
        ),
        icon = pluginDescription.icon
    )

}
