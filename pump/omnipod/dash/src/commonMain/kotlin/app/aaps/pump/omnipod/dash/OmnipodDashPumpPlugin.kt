package app.aaps.pump.omnipod.dash

import androidx.annotation.VisibleForTesting
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.TE
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.concurrent.withLock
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
import app.aaps.core.interfaces.pump.OmnipodDash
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
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.interfaces.queue.Command
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventProfileChangeRequested
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.ui.compose.icons.IcPluginOmnipod
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.omnipod.common.EventOmnipodDashPumpValuesChanged
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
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
import app.aaps.pump.omnipod.common.bledriver.pod.definition.isFault
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandConfirmed
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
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
import app.aaps.pump.omnipod.common.ui.activationErrorText
import app.aaps.pump.omnipod.dash.history.database.HistoryRecordDao
import app.aaps.pump.omnipod.dash.ui.compose.DashPodFaultTexts
import app.aaps.pump.omnipod.dash.ui.compose.OmnipodDashComposeContent
import app.aaps.pump.omnipod.dash.util.Constants
import app.aaps.pump.omnipod.dash.util.I8n
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.Volatile
import kotlin.math.ceil
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/** The name of this driver in the user log. */
internal val OmnipodDashLogSource = DriverLogSource("OmnipodDash")

@SingleIn(AppScope::class)
@Inject
class OmnipodDashPumpPlugin(
    aapsLogger: AAPSLogger,
    override val rh: TextResolver,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val omnipodManager: OmnipodDashManager,
    private val podStateManager: OmnipodDashPodStateManager,
    private val history: DashHistory,
    private val pumpSync: PumpSync,
    private val rxBus: RxBus,
    private val omnipodAlerts: OmnipodAlerts,
    notificationManager: NotificationManager,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val bolusProgressData: BolusProgressData,
    private val historyRecordDao: HistoryRecordDao,
    private val protectionCheck: ProtectionCheck,
    private val bleReadyCheck: BleReadyCheck,
    @OmnipodDashCentral private val central: BleCentral
) : PumpPluginBase(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .composeContent { plugin ->
            OmnipodDashComposeContent(
                pluginName = rh.gs(OmnipodDashStrings.omnipod_dash_name),
                protectionCheck = protectionCheck,
                bleReadyCheck = bleReadyCheck,
                central = central,
                pendingPatchChange = (plugin as OmnipodDashPumpPlugin).pendingPatchChange
            )
        }
        .icon(IcPluginOmnipod)
        .pluginName(OmnipodDashStrings.omnipod_dash_name)
        .description(OmnipodDashStrings.omnipod_dash_pump_description),
    ownPreferences = OmnipodBooleanPreferenceKey.entries + OmnipodIntPreferenceKey.entries +
        DashStringNonPreferenceKey.entries,
    aapsLogger, rh, preferences, commandQueue, notificationManager
),
    Pump, OmnipodDash, OwnDatabasePlugin, PluginConstraints, PatchPump {

    override val logSources: List<LogSource> = listOf(OmnipodDashLogSource)

    internal val pendingPatchChange = PendingPatchChange()

    override fun requestPatchChange() = pendingPatchChange.request()

    @Volatile var bolusCanceled = false
    @Volatile var bolusDeliveryInProgress = false

    private var nextPodWarningCheck: Long = 0
    @Volatile var stopConnecting: StopConnecting? = null
    private val timeChangeHandler = OmnipodTimeChange()

    /** The start of the clock of [monotonicMillis]. */
    private val monotonicStart = TimeSource.Monotonic.markNow()
    private var scope: CoroutineScope? = null

    /** Guards [stopConnecting]: one connection at a time. */
    private val connectLock = AapsLock()

    /** Runs the connections. Never cancelled: a connection ends by [stopConnecting] or when its link ends. */
    private val connectionScope = CoroutineScope(aapsIoDispatcher + SupervisorJob())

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

    /** The check that runs every minute while the driver runs, see [onStart]. */
    private suspend fun checkStatus() {
        refreshStatusOnUnacknowledgedCommands()
        updatePodWarnings()
        scope?.launch { checkTimeChange() }
        aapsLogger.info(LTag.PUMP, "statusChecker")

        try {
            createFakeTBRWhenNoActivePod()
        } catch (e: Exception) {
            rethrowIfCancelled(e)
            aapsLogger.warn(LTag.PUMP, "Error on createFakeTBRWhenNoActivePod=$e")
        }
    }

    /**
     * Passes on a cancel of this coroutine. A [CancellationException] of a time limit inside the call is not a cancel:
     * it is a failure like any other, and the caller handles it as one.
     */
    private fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()

    /** Milliseconds of a clock that the user or the network cannot set: for the wait before a time change is tried again. */
    private fun monotonicMillis(): Long = monotonicStart.elapsedNow().inWholeMilliseconds

    private suspend fun rethrowIfCancelled(e: Exception) {
        if (e is CancellationException) currentCoroutineContext().ensureActive()
    }

    private suspend fun createFakeTBRWhenNoActivePod(stoppedAt: Long? = podStateManager.deliveryStoppedAt) {
        if (!podStateManager.isPodRunning) {
            val expectedState = pumpSync.expectedPumpState()
            val tbr = expectedState.temporaryBasal
            if (tbr == null || tbr.rate != 0.0) {
                aapsLogger.info(LTag.PUMP, "createFakeTBRWhenNoActivePod")
                // Switching the serialNumber here would need a call to connectNewPump. If we do that, then we will have a
                // TBR started by the "n/a" pump and cancelled by "4241". This did not work ok.
                recordNoDelivery(Constants.PUMP_SERIAL_FOR_FAKE_TBR, stoppedAt)
            }
        }
    }

    /**
     * Records a "no delivery" temp basal for the whole life of a pod.
     *
     * The record of a pod with a fault starts when the pod stopped. That can be long before AAPS sees the fault, and AAPS
     * would count insulin that was not given. AAPS ends the temp basal that ran at that time itself.
     */
    private suspend fun recordNoDelivery(pumpSerial: String, stoppedAt: Long? = podStateManager.deliveryStoppedAt) {
        val start = stoppedAt ?: currentTimeMillis()
        aapsLogger.info(LTag.PUMP, "Recording no delivery, pod stopped at $stoppedAt")
        val recorded = pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = start,
            rate = PumpRate(0.0),
            duration = T.mins(PodConstants.MAX_POD_LIFETIME.inWholeMinutes).msecs(),
            isAbsolute = true,
            type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
            pumpId = start, // we don't use this, just make sure it's unique
            pumpType = PumpType.OMNIPOD_DASH,
            pumpSerial = pumpSerial
        )
        if (recorded) forgetStopTime()
    }

    /** The stop time is used once: see the KDoc of [OmnipodDashPodStateManager.deliveryStoppedAt]. */
    private fun forgetStopTime() {
        if (podStateManager.deliveryStoppedAt != null) podStateManager.deliveryStoppedAt = null
    }

    /**
     * Drops the pod from AAPS: after a deactivation, and when the user discards a pod that does not answer. A removed
     * pod gives nothing, so the 0 U/h record starts now and not at the next check, up to a minute later. When the pod had
     * a fault that is not in a record yet, the record starts when the pod stopped. The bond of the pod goes too, before
     * the reset clears the address it needs.
     */
    fun removePod() {
        // Before the reset, which clears it.
        val stoppedAt = podStateManager.deliveryStoppedAt
        omnipodManager.removeBond()
        podStateManager.reset()
        omnipodAlerts.podRemoved()
        pluginScope.launch {
            try {
                createFakeTBRWhenNoActivePod(stoppedAt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.warn(LTag.PUMP, "Error on createFakeTBRWhenNoActivePod=$e")
            }
        }
    }

    private fun updatePodWarnings() {
        if (currentTimeMillis() > nextPodWarningCheck) {
            if (!podStateManager.isPodRunning) {
                notificationManager.post(
                    NotificationId.OMNIPOD_POD_NOT_ATTACHED,
                    OmnipodCommonStrings.omnipod_common_pod_status_no_active_pod)
            } else {
                notificationManager.dismiss(NotificationId.OMNIPOD_POD_NOT_ATTACHED)
                // A suspended pod is a pump alert now (OmnipodAlerts), not a card
                if (!podStateManager.isSuspended && !podStateManager.sameTimeZone) {
                    notificationManager.post(
                        NotificationId.OMNIPOD_TIME_OUT_OF_SYNC,
                        OmnipodDashStrings.timezone_on_pod_is_different_from_the_timezone,
                        level = NotificationLevel.NORMAL)
                }
            }
            nextPodWarningCheck = currentTimeMillis() + 15.minutes.inWholeMilliseconds
        }
    }

    private fun refreshStatusOnUnacknowledgedCommands() {
        if (podStateManager.isPodRunning &&
            podStateManager.activeCommand != null &&
            commandQueue.size() == 0 &&
            commandQueue.performing() == null
        ) {
            pluginScope.launch { commandQueue.readStatus(rh.gs(OmnipodDashStrings.unconfirmed_command)) }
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
        connectLock.withLock {
            stopConnecting?.let {
                aapsLogger.warn(LTag.PUMP, "Already connecting: $stopConnecting")
                return
            }
            val stop = StopConnecting()
            stopConnecting = stop
        }
        connectionScope.launch {
            try {
                stopConnecting?.let {
                    omnipodManager.connect(it).collect()
                    podStateManager.incrementSuccessfulConnectionAttemptsAfterRetries()
                }
            } catch (e: Exception) {
                aapsLogger.info(LTag.PUMPCOMM, "connect error=$e")
            } finally {
                connectLock.withLock {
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
            aapsLogger.info(LTag.PUMP, "getPumpStatus executed with success")
            if (!podStateManager.isActivationCompleted) {
                val msg = podStateManager.recoverActivationFromPodStatus()
                msg?.let {
                    // TODO: show dialog with "try again, the pod is busy now"
                    aapsLogger.info(LTag.PUMP, "recoverActivationFromPodStatus msg=$msg")
                }
            }
        } catch (e: Exception) {
            rethrowIfCancelled(e)
            aapsLogger.error(LTag.PUMP, "Error in getPumpStatus", e)
        }
        syncPumpFlows()
    }

    private suspend fun getPodStatus() {
        omnipodManager.getStatus(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE).collect()
        whenCommandOpen { history.updateFromState(podStateManager) }
        whenCommandOpen { confirmActiveCommand() }
        verifyPumpState()
        checkPodKaput()
    }

    /**
     * Runs [step] only when a command waits for its confirmation.
     *
     * Most status reads have no open command, and then there is nothing to update. The steps that update the open
     * command log a missing command as an error, because after a programming command it is one.
     */
    private suspend fun whenCommandOpen(step: suspend () -> Unit) {
        if (podStateManager.activeCommand != null) step()
    }

    /** @param onDenied called when the pod answered and did not take the command */
    private suspend fun confirmActiveCommand(onDenied: () -> Unit = {}) {
        val confirmation = podStateManager.updateActiveCommand() ?: return
        if (!confirmation.success) onDenied()
        handleCommandConfirmation(confirmation)
    }

    @VisibleForTesting
    internal suspend fun checkPodKaput() {
        if (podStateManager.isPodKaput) {
            val tbr = pumpSync.expectedPumpState().temporaryBasal
            // Only a running pump suspend record is enough. A 0 % temp basal of the loop is not: it would stay in the
            // history until its planned end, for a time when the pod had already stopped. As Omnipod 5 does.
            if (tbr == null || tbr.rate != 0.0 || tbr.type != PumpSync.TemporaryBasalType.PUMP_SUSPEND) {
                recordNoDelivery(serialNumber())
            } else {
                forgetStopTime()
            }
            // Through the state manager, which stores it: after an app restart the bolus must not look as running.
            if (podStateManager.lastBolus?.deliveryComplete == false) podStateManager.markLastBolusComplete()?.run {
                val deliveredUnits = requestedUnits - bolusUnitsRemaining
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
            // The fault itself is a pump alert (updateAlerts). The alert core writes its announcement.
        }
    }

    /**
     * The text of the pod's alarm for the user, or null when the pod reported none. The fault code NONE is no alarm: a
     * pod with LUMP_OF_COAL stores it, and the text is then that the activation took too long, as for Omnipod 5.
     */
    private fun podFaultText(): String? = podStateManager.alarmType?.takeIf { it.isFault() }?.let {
        rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description, it.code, it.toString()) +
            (podStateManager.pdmRef?.let { ref -> "\n" + rh.gs(OmnipodCommonStrings.omnipod_common_pdm_ref, ref) } ?: "")
    } ?: if (podStateManager.podStatus?.isActivationTimeExceeded() == true) {
        rh.gs(OmnipodCommonStrings.omnipod_common_error_pod_fault_activation_time_exceeded)
    } else {
        null
    }

    /** Why the pod stopped a bolus. After a reset also that the amount AAPS counts can be more than the pod gave. */
    private fun stoppedBolusText(): String = listOfNotNull(
        podFaultText(),
        if (podStateManager.countersReset) rh.gs(OmnipodCommonStrings.omnipod_common_bolus_counted_in_full) else null
    ).joinToString("\n")

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        if (!podStateManager.isActivationCompleted) {
            // Pod not activated yet — deferred, not an actual write. enacted=false => no PROFILE_SET_OK.
            return pumpEnactResultProvider().success(true).enacted(false)
        }
        aapsLogger.debug(LTag.PUMP, "setNewBasalProfile profile=$profile")
        // Here and not in the private write: the time change runs that write too, and queues its own read once it ends
        return setNewBasalProfile(profile, OmnipodCommandType.SET_BASAL_PROFILE).also { queueStatusReadWhenLeftStopped() }
    }

    private suspend fun setNewBasalProfile(profile: Profile, historyType: OmnipodCommandType): PumpEnactResult {
        var deliverySuspended = false
        val basalProgram = mapProfileToBasalProgram(profile, PumpType.OMNIPOD_DASH)
        return toPumpEnactResult {
            executeProgrammingCommand(
                pre = {
                    suspendDeliveryIfActive()
                    if (podStateManager.activeCommand == null) {
                        // suspend delivery is confirmed
                        deliverySuspended = true
                    }
                },
                historyEntry = {
                    history.createRecord(
                        commandType = historyType,
                        basalProfileRecord = BasalValuesRecord(profile.getBasalValues().toList())
                    )
                },
                activeCommandEntry = { historyId ->
                    podStateManager.createActiveCommand(historyId, basalProgram = basalProgram)
                },
                command = omnipodManager.setBasalProgram(basalProgram, hasBasalBeepEnabled()),
                // A lambda: deliverySuspended is set by pre, which runs after this argument is made
                post = { failWhenUnconfirmed(deliverySuspended) },
                // mark as failed even if it worked OK and try again vs. mark ok and deny later
            )
        }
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
            pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.readStatus(rh.gs(OmnipodCommonStrings.omnipod_common_pod_left_stopped)) }
        }
    }

    /** The last step of a profile write. [deliverySuspended]: the pod confirmed that it stopped the delivery before the write. */
    private fun failWhenUnconfirmed(deliverySuspended: Boolean) {
        if (podStateManager.activeCommand != null) {
            // CoreAlert.PROFILE_UPDATE_FAILED is raised centrally (onProfileChanged) from success=false; carry the specific
            // reason in the exception so result.comment surfaces it there.
            throw IllegalStateException(
                if (deliverySuspended) rh.gs(OmnipodDashStrings.failed_to_set_the_new_basal_profile)
                else rh.gs(OmnipodDashStrings.setting_basal_profile_might_have_failed)
            )
        }
        // PROFILE_SET_OK posted centrally (onProfileChanged) on success && enacted.
    }

    private suspend fun suspendDeliveryIfActive() {
        if (podStateManager.deliveryStatus == DeliveryStatus.SUSPENDED) return
        executeProgrammingCommand(
            historyEntry = { history.createRecord(OmnipodCommandType.SUSPEND_DELIVERY) },
            command = omnipodManager.suspendDelivery(hasBasalBeepEnabled())
                .filter { podEvent -> podEvent.isCommandSent() }
                .onEach {
                    pumpSyncTempBasal(
                        0.0,
                        PodConstants.MAX_POD_LIFETIME.inWholeMinutes,
                        PumpSync.TemporaryBasalType.PUMP_SUSPEND
                    )
                }
        )
        notifyUnconfirmed(OmnipodDashStrings.suspend_delivery_is_unconfirmed)
    }

    override suspend fun onStart() {
        super.onStart()
        podStateManager.onStart()
        val newScope = CoroutineScope(aapsIoDispatcher + SupervisorJob())
        scope = newScope
        // The status check every minute. onStop ends it with the scope.
        newScope.launch {
            while (true) {
                delay(STATUS_CHECK_INTERVAL_MS)
                checkStatus()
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

    private suspend fun deliverBasalCorrection(): PumpEnactResult {
        if (!podStateManager.needsBasalCorrection()) {
            aapsLogger.info(LTag.PUMP, "Basal correction no longer appropriate")
            return pumpEnactResultProvider().success(true).enacted(false).comment("Basal correction no longer appropriate")
        }

        // Set cooldown to prevent duplicate corrections
        podStateManager.lastBasalCorrectionTime = currentTimeMillis()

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
            aapsLogger.info(LTag.PUMP, "Delivering basal correction")

            val bolusType = BolusType.BASAL_CORRECTION
            var bolusHistoryId: Long? = null
            return toPumpEnactResult {
                try {
                    executeProgrammingCommand(
                        historyEntry = {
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
                        ),
                        post = {
                            val delivered = waitForBolusDeliveryToComplete(requestedInsulinAmount, bolusType) { bolusHistoryId }
                            aapsLogger.info(LTag.PUMP, "Basal correction delivered: $delivered U")
                        }
                    )
                } catch (e: Exception) {
                    aapsLogger.error(LTag.PUMP, "Basal correction delivery failed", e)
                    throw e
                }
            }
        } finally {
            // A Stop that came during the correction was for it. It must not stop the next bolus.
            bolusCanceled = false
            bolusDeliveryInProgress = false
        }
    }

    private fun requireDeliverySuspended() {
        if (podStateManager.deliveryStatus != DeliveryStatus.SUSPENDED) throw IllegalStateException("Expected suspended delivery")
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
            val date = currentTimeMillis()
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
                    pumpSync.insertAnnouncement(error = text, pumpId = currentTimeMillis(), pumpType = PumpType.OMNIPOD_DASH, pumpSerial = serial)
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
                    .comment(rh.gs(OmnipodDashStrings.omnipod_dash_not_enough_insulin))
            }
            if (podStateManager.deliveryStatus?.bolusDeliveringActive() == true) {
                return pumpEnactResultProvider()
                    .success(false)
                    .enacted(false)
                    .bolusDelivered(0.0)
                    .comment(rh.gs(OmnipodDashStrings.omnipod_dash_bolus_already_in_progress))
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
            val ret = try {
                try {
                    executeProgrammingCommand(
                        pre = { requireBolusNotCanceled() },
                        historyEntry = {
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
                        ).filter { podEvent -> podEvent.isCommandSent() }
                            .onEach { pumpSyncBolusStart(requestedBolusAmount, detailedBolusInfo.bolusType) },
                        post = {
                            deliveredBolusAmount = waitForBolusDeliveryToComplete(requestedBolusAmount, bolusType) { bolusHistoryId }
                            aapsLogger.info(LTag.PUMP, "deliverTreatment: deliveredBolusAmount=$deliveredBolusAmount")
                        }
                    )
                } finally {
                    if (bolusType == BolusType.SMB) {
                        notifyUnconfirmed(
                            OmnipodDashStrings.smb_delivery_status_uncertain.withArgs(rh.gs(InterfacesStrings.format_insulin_units, requestedBolusAmount))
                        )
                    } else {
                        notifyUnconfirmed(OmnipodDashStrings.bolus_delivery_status_uncertain)
                    }
                }
                // A pod in alarm that gave less than asked stopped the bolus on its own. What it gave is counted, but
                // the bolus is not a success. A bolus given in full before the alarm still is. After a reset the pod does
                // not say what it gave.
                val podStoppedBolus = podStateManager.countersReset || podStateManager.isPodKaput &&
                    deliveredBolusAmount < requestedBolusAmount - PodConstants.POD_PULSE_BOLUS_UNITS / 2
                pumpEnactResultProvider().success(!podStoppedBolus).enacted(true).bolusDelivered(deliveredBolusAmount).also {
                    if (podStoppedBolus) it.comment(stoppedBolusText())
                }
            } catch (error: Exception) {
                rethrowIfCancelled(error)
                // success if canceled
                pumpEnactResultProvider().success(bolusCanceled).enacted(false).also {
                    // The user is told why: without a reason the alarm has only the general bolus error text.
                    if (error is CommandNotTakenException) it.comment(rh.gs(OmnipodDashStrings.omnipod_dash_bolus_not_taken))
                }
            }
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

    private fun requireBolusNotCanceled() {
        if (bolusCanceled) throw IllegalStateException("Bolus canceled")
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
    private suspend fun waitForBolusDeliveryToComplete(
        requestedBolusAmount: Double,
        bolusType: BolusType,
        bolusHistoryId: () -> Long?
    ): Double {

        if (bolusCanceled && podStateManager.activeCommand != null) {
            var errorGettingStatus: Throwable? = null
            for (tries in 1..BOLUS_RETRIES) {
                try {
                    getPodStatus()
                    break
                } catch (err: Exception) {
                    rethrowIfCancelled(err)
                    errorGettingStatus = err
                    aapsLogger.debug(LTag.PUMP, "waitForBolusDeliveryToComplete errorGettingStatus=$errorGettingStatus")
                    delay(BOLUS_RETRY_INTERVAL_MS) // retry every 2 sec
                }
            }
            if (errorGettingStatus != null) {
                // requestedBolusAmount will be updated later, via pumpSync
                // This state is: cancellation requested and getPodStatus failed 5 times.
                return requestedBolusAmount
            }
        }

        // The queue shows the progress box of a user bolus from the time it was queued. A basal correction that runs
        // before it must not write into that box: it showed "Delivering 0.05U" under the title of the user's bolus.
        val showsProgress = bolusType != BolusType.BASAL_CORRECTION
        val estimatedDeliveryTimeSeconds = estimateBolusDeliverySeconds(requestedBolusAmount)
        aapsLogger.info(LTag.PUMP, "estimatedDeliveryTimeSeconds: $estimatedDeliveryTimeSeconds")
        var waited = 0
        while (waited < estimatedDeliveryTimeSeconds && !bolusCanceled) {
            waited += 1
            delay(1000)
            if (bolusType == BolusType.SMB || !showsProgress) {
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
            if (showsProgress) updateBolusProgressDialog(rh.gs(OmnipodDashStrings.checking_delivery_status), 100)

            var errorGettingStatus: Throwable? = null
            try {
                if (bolusCanceled)
                    cancelBolus()
                else
                    getPodStatus()
            } catch (e: Exception) {
                rethrowIfCancelled(e)
                errorGettingStatus = e
                aapsLogger.debug(LTag.PUMP, "waitForBolusDeliveryToComplete errorGettingStatus=$errorGettingStatus")
                delay(BOLUS_RETRY_INTERVAL_MS) // retry every 2 sec
            }
            if (errorGettingStatus != null) {
                return@forEach
            }
            val bolusDeliveringActive = podStateManager.deliveryStatus?.bolusDeliveringActive() == true

            if (bolusDeliveringActive) {
                // delivery not complete yet
                val remainingUnits = podStateManager.lastBolus!!.bolusUnitsRemaining
                if (showsProgress) bolusProgressData.updateProgress(delivered = PumpInsulin(requestedBolusAmount - remainingUnits))

                val sleepMillis = if (bolusCanceled)
                    BOLUS_RETRY_INTERVAL_MS
                else
                    estimateBolusDeliverySeconds(remainingUnits) * 1000L
                delay(sleepMillis)
            } else {
                // delivery is complete. If pod is Kaput, we are handling this in getPodStatus
                // Only the record of this bolus counts: the last bolus in the pod state can be an earlier one.
                val bolus = podStateManager.lastBolus?.takeIf { it.historyId == bolusHistoryId() }
                val deliveredUnits = bolus?.deliveredUnits()
                if (deliveredUnits != null) return deliveredUnits
                if (bolus == null && podStateManager.activeCommand == null) {
                    // The pod answered, the command waits for no answer any more, and there is no record of this
                    // bolus: the pod never took the command.
                    throw CommandNotTakenException(rh.gs(OmnipodDashStrings.omnipod_dash_bolus_not_taken))
                }
                // The command is not confirmed yet, or the record of this bolus has no amount yet (it was made with a
                // count of the pod that could not be used, see createLastBolus). The next read settles it.
            }
        }
        return requestedBolusAmount // will be updated later!
    }

    private suspend fun cancelBolus() {
        val bolusBeeps = preferences.get(OmnipodBooleanPreferenceKey.BolusBeepsEnabled)
        executeProgrammingCommand(
            historyEntry = { history.createRecord(commandType = OmnipodCommandType.CANCEL_BOLUS) },
            command = omnipodManager.stopBolus(bolusBeeps),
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

        val ret = toPumpEnactResult {
            executeProgrammingCommand(
                pre = { cancelTempBasalIfActive() },
                historyEntry = {
                    history.createRecord(
                        commandType = OmnipodCommandType.SET_TEMPORARY_BASAL,
                        tempBasalRecord = TempBasalRecord(duration = durationInMinutes, rate = absoluteRate)
                    )
                },
                activeCommandEntry = { historyId ->
                    podStateManager.createActiveCommand(
                        historyId,
                        tempBasal = OmnipodDashPodStateManager.TempBasal(
                            startTime = currentTimeMillis(),
                            rate = absoluteRate,
                            durationInMinutes = durationInMinutes.toShort(),
                        )
                    )
                },
                command = omnipodManager.setTempBasal(
                    absoluteRate,
                    durationInMinutes.toShort(),
                    tempBasalBeeps
                ).filter { podEvent -> podEvent.isCommandSent() }
                    .onEach { pumpSyncTempBasal(absoluteRate, durationInMinutes.toLong(), tbrType) },
            )
            notifyUnconfirmed(OmnipodDashStrings.setting_temp_basal_might_have_basal_failed)
            failTempBasalWhenUnconfirmed()
        }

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
    private fun failTempBasalWhenUnconfirmed() =
        failWhenNotConfirmed(rh.gs(OmnipodDashStrings.setting_temp_basal_might_have_basal_failed))

    /**
     * Ends a command with a failure when the pod did not confirm it. A command with no answer is not a success: the
     * driver does not know if the pod ran it. The status read that is queued for it finds out.
     *
     * @param message what the result tells the caller
     */
    private fun failWhenNotConfirmed(message: String) {
        if (podStateManager.activeCommand != null) throw IllegalStateException(message)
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

    private suspend fun cancelTempBasalIfActive() {
        if (podStateManager.deliveryStatus?.tempBasalActive() == false) {
            // TODO: what happens if we try to cancel nonexistent temp basal?
            aapsLogger.info(LTag.PUMP, "No temporary basal to cancel")
        } else {
            // enforceNew == true
            aapsLogger.info(LTag.PUMP, "Canceling existing temp basal")
            executeProgrammingCommand(
                historyEntry = { history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL) },
                command = omnipodManager.stopTempBasal(hasTempBasalBeepEnabled()),
                // The new temp basal decides: a temp basal that ended by itself meanwhile needs no cancel
                failWhenNotTaken = false
            )
            notifyUnconfirmed(OmnipodDashStrings.cancelling_temp_basal_might_have_failed)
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

        return toPumpEnactResult {
            executeProgrammingCommand(
                historyEntry = { history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL) },
                command = omnipodManager.stopTempBasal(hasTempBasalBeepEnabled()),
            )
            notifyUnconfirmed(OmnipodDashStrings.cancel_temp_basal_result_is_uncertain)
            failWhenNotConfirmed(rh.gs(OmnipodDashStrings.cancel_temp_basal_result_is_uncertain))
        }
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

    /** Runs [block]: a success when it ends, else a failure with the message of its error. */
    private suspend fun toPumpEnactResult(block: suspend () -> Unit): PumpEnactResult =
        try {
            block()
            pumpEnactResultProvider().success(true).enacted(true)
        } catch (throwable: Exception) {
            rethrowIfCancelled(throwable)
            aapsLogger.error(LTag.PUMP, "toPumpEnactResult, error executing command: $throwable")
            // Carry the failure reason (e.g. failWhenUnconfirmed's specific string) into comment so the central
            // CoreAlert.PROFILE_UPDATE_FAILED handler surfaces it instead of the generic fallback.
            pumpEnactResultProvider().success(false).enacted(false).comment(throwable.message ?: "")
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
            value.set(false, rh.gs(OmnipodCommonStrings.omnipod_common_loop_waiting_for_time_update), this)
        }
        return value
    }
    override fun executeCustomCommand(customCommand: CustomCommand): PumpEnactResult = runBlocking {
        when (customCommand) {
            is CommandSilenceAlerts            ->
                silenceAlerts(customCommand.alertTypes)

            is CommandResumeDelivery           ->
                resumeDelivery().also { queueStatusReadWhenLeftStopped() }

            is CommandDeactivatePod            ->
                deactivatePod()

            is CommandInitializePod            ->
                initializePod()

            is CommandInsertCannula            ->
                insertCannula()

            is CommandHandleTimeChange         ->
                handleTimeChange(customCommand.requestedByUser).also { queueStatusReadWhenLeftStopped() }

            is CommandUpdateAlertConfiguration ->
                updateAlertConfiguration()

            is CommandPlayTestBeep             ->
                playTestBeep()

            is CommandDisableSuspendAlerts     ->
                disableSuspendAlerts()

            is CommandDeliverBasalCorrection   ->
                deliverBasalCorrection()

            else                               -> {
                aapsLogger.warn(LTag.PUMP, "Unsupported custom command: " + customCommand::class.qualifiedName)
                pumpEnactResultProvider().success(false).enacted(false).comment(
                    rh.gs(
                        OmnipodCommonStrings.omnipod_common_error_unsupported_custom_command,
                        customCommand::class.qualifiedName
                    )
                )
            }
        }
    }

    /** Silences [alertTypes] on the pod, or every active slot when null. A slot the pod does not hold is left out. */
    private suspend fun silenceAlerts(alertTypes: Set<AlertType>?): PumpEnactResult {
        val active = podStateManager.activeAlerts ?: emptySet()
        return (alertTypes?.intersect(active) ?: active).takeIf { it.isNotEmpty() }?.let { slots ->
            toPumpEnactResult {
                executeProgrammingCommand(
                    historyEntry = { history.createRecord(commandType = OmnipodCommandType.ACKNOWLEDGE_ALERTS) },
                    command = omnipodManager.silenceAlerts(slots),
                    post = { failWhenNotConfirmed(rh.gs(OmnipodDashStrings.command_not_confirmed)) },
                )
            }
        } ?: pumpEnactResultProvider().success(false).enacted(false).comment("No active alerts") // TODO i18n
    }

    private suspend fun disableSuspendAlerts(): PumpEnactResult {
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
        val ret = toPumpEnactResult {
            executeProgrammingCommand(
                historyEntry = { history.createRecord(OmnipodCommandType.CONFIGURE_ALERTS) },
                command = omnipodManager.programAlerts(alerts),
                post = { failWhenNotConfirmed(rh.gs(OmnipodDashStrings.command_not_confirmed)) },
            )
        }
        if (ret.success && ret.enacted) {
            podStateManager.suspendAlertsEnabled = false
        }
        return ret
    }

    private suspend fun resumeDelivery(): PumpEnactResult {
        return pumpSync.expectedPumpState().profile?.let { profile ->
            val command = omnipodManager.setBasalProgram(mapProfileToBasalProgram(profile, PumpType.OMNIPOD_DASH), hasBasalBeepEnabled())
            toPumpEnactResult {
                try {
                    executeProgrammingCommand(
                        pre = { requireDeliverySuspended() },
                        historyEntry = { history.createRecord(OmnipodCommandType.RESUME_DELIVERY, basalProfileRecord = BasalValuesRecord(profile.getBasalValues().toList())) },
                        command = command,
                        post = { failWhenNotConfirmed(rh.gs(OmnipodDashStrings.unconfirmed_resumedelivery_command_please_refresh_pod_status)) },
                    )
                } finally {
                    notifyUnconfirmed(OmnipodDashStrings.unconfirmed_resumedelivery_command_please_refresh_pod_status)
                }
            }
        } ?: pumpEnactResultProvider().success(false).enacted(false).comment("No profile active") // TODO i18n
    }

    /** The first part of the activation: pair the pod and prime it. Run by the queue, for the wizard. */
    private suspend fun initializePod(): PumpEnactResult {
        val lowReservoirAlertEnabled = preferences.get(OmnipodBooleanPreferenceKey.LowReservoirAlert)
        val lowReservoirAlertUnits = preferences.get(OmnipodIntPreferenceKey.LowReservoirAlertUnits)
        val lowReservoirAlertTrigger = if (lowReservoirAlertEnabled) {
            AlertTrigger.ReservoirVolumeTrigger((lowReservoirAlertUnits * 10).toShort())
        } else
            null
        return try {
            omnipodManager.activatePodPart1(lowReservoirAlertTrigger).collect()
            podStateManager.updateLowReservoirAlertSettings(lowReservoirAlertEnabled, lowReservoirAlertUnits)
            history.createRecord(
                OmnipodCommandType.INITIALIZE_POD,
                initialResult = InitialResult.SENT,
                resolveResult = ResolvedResult.SUCCESS,
                resolvedAt = currentTimeMillis(),
            )
            aapsLogger.debug(LTag.PUMP, "Pod activation part 1 completed")
            pumpEnactResultProvider().success(true).enacted(true)
        } catch (throwable: Exception) {
            rethrowIfCancelled(throwable)
            aapsLogger.error(LTag.PUMP, "Error in Pod activation part 1", throwable)
            pumpEnactResultProvider().success(false).enacted(false).comment(activationStepErrorText(throwable))
        }
    }

    /**
     * The second part of the activation: set the basal program and insert the cannula. Run by the queue, for the
     * wizard. When it is done the pod is the pump AAPS counts from.
     */
    private suspend fun insertCannula(): PumpEnactResult {
        val expirationReminderEnabled = preferences.get(OmnipodBooleanPreferenceKey.ExpirationReminder)
        val expirationReminderHours = preferences.get(OmnipodIntPreferenceKey.ExpirationReminderHours)
        val expirationReminderHoursBeforeShutdown = if (expirationReminderEnabled) expirationReminderHours.toLong() else null
        val expirationAlarmEnabled = preferences.get(OmnipodBooleanPreferenceKey.ExpirationAlarm)
        val expirationAlarmHours = preferences.get(OmnipodIntPreferenceKey.ExpirationAlarmHours)
        val expirationAlarmHoursBeforeShutdown = if (expirationAlarmEnabled) expirationAlarmHours.toLong() else null

        return try {
            val profile = pumpSync.expectedPumpState().profile
                ?: throw IllegalStateException("No profile set")
            val basalProgram = mapProfileToBasalProgram(profile, PumpType.OMNIPOD_DASH)
            aapsLogger.debug(LTag.PUMPCOMM, "Mapped profile to basal program. profile=$profile, basalProgram=$basalProgram")
            omnipodManager.activatePodPart2(basalProgram, expirationReminderHoursBeforeShutdown, expirationAlarmHoursBeforeShutdown).collect()
            podStateManager.updateExpirationAlertSettings(expirationReminderEnabled, expirationReminderHours, expirationAlarmEnabled, expirationAlarmHours)
            history.createRecord(
                OmnipodCommandType.INSERT_CANNULA,
                basalProfileRecord = BasalValuesRecord(profile.getBasalValues().toList()),
                initialResult = InitialResult.SENT,
                resolveResult = ResolvedResult.SUCCESS,
                resolvedAt = currentTimeMillis(),
            )
            aapsLogger.debug(LTag.PUMP, "Pod activation part 2 completed")
            podStateManager.basalProgram = basalProgram
            pumpSync.syncStopTemporaryBasalWithPumpId(
                timestamp = currentTimeMillis(),
                endPumpId = currentTimeMillis(),
                pumpType = PumpType.OMNIPOD_DASH,
                pumpSerial = Constants.PUMP_SERIAL_FOR_FAKE_TBR
            )
            pumpSync.connectNewPump()
            pumpSync.insertTherapyEventIfNewWithTimestamp(
                timestamp = currentTimeMillis(),
                type = TE.Type.CANNULA_CHANGE,
                pumpType = PumpType.OMNIPOD_DASH,
                pumpSerial = podStateManager.uniqueId?.toString() ?: "n/a"
            )
            pumpSync.insertTherapyEventIfNewWithTimestamp(
                timestamp = currentTimeMillis(),
                type = TE.Type.INSULIN_CHANGE,
                pumpType = PumpType.OMNIPOD_DASH,
                pumpSerial = podStateManager.uniqueId?.toString() ?: "n/a"
            )
            notificationManager.dismiss(NotificationId.OMNIPOD_POD_NOT_ATTACHED)
            // The pod is active now. A status read takes the reservoir away from its 0.0 start value at once;
            // without it the value stays wrong, also for the bolus and basal checks that read it, until the loop
            // reads the pod. Queued here, before this command ends.
            // Queue-worker deadlock guard — don't unwrap the .launch. See CommandQueue kdoc.
            pluginScope.launch(start = CoroutineStart.UNDISPATCHED) {
                commandQueue.readStatus(rh.gs(OmnipodCommonStrings.omnipod_common_pod_activation_wizard_pod_activated_title))
            }
            pumpEnactResultProvider().success(true).enacted(true)
        } catch (throwable: Exception) {
            rethrowIfCancelled(throwable)
            aapsLogger.error(LTag.PUMP, "Error in Pod activation part 2", throwable)
            pumpEnactResultProvider().success(false).enacted(false).comment(activationStepErrorText(throwable))
        }
    }

    /** The error of a failed activation step for the user: the fault of the pod when it has one. */
    private fun activationStepErrorText(throwable: Throwable): String =
        activationErrorText(rh, podStateManager.alarmType, podStateManager.podStatus) { I8n.textFromException(throwable, rh) }

    private suspend fun deactivatePod(): PumpEnactResult {
        var success = true
        val ret = toPumpEnactResult {
            executeProgrammingCommand(
                historyEntry = { history.createRecord(OmnipodCommandType.DEACTIVATE_POD) },
                command = omnipodManager.deactivatePod(),
                checkNoActiveCommand = false,
                // No status read first: a pod with a fault answers it with its alarm, and the deactivation must still go out.
                avoidSequenceClash = false,
                // A pod with a fault can answer with its alarm only. It has stopped for good, and the user takes it off.
                failWhenNotTaken = false
            )
            if (podStateManager.activeCommand != null) {
                success = false
            } else {
                removePod()
            }
        }
        if (!success) {
            ret.success(false)
        }
        return ret
    }

    private suspend fun handleTimeChange(requestedByUser: Boolean): PumpEnactResult {
        if (!requestedByUser) {
            getPodStatus()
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

    private suspend fun updateAlertConfiguration(): PumpEnactResult {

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
            podLifeLeft = (podStateManager.expiry!! - currentTimeMillis()).milliseconds,
            expirationReminderEnabled = expirationReminderEnabled,
            expirationReminderHours = expirationReminderHours,
            expirationAlarmEnabled = expirationAlarmEnabled,
            expirationAlarmHours = expirationAlarmHours,
            lowReservoirAlertEnabled = lowReservoirAlertEnabled,
            lowReservoirAlertUnits = lowReservoirAlertUnits
        )

        return toPumpEnactResult {
            executeProgrammingCommand(
                historyEntry = { history.createRecord(OmnipodCommandType.CONFIGURE_ALERTS) },
                command = omnipodManager.programAlerts(alerts),
                // The settings are stored as the pod's only when the pod confirmed them. Stored without that, they would
                // count as written, and the command would never be sent again.
                post = {
                    failWhenNotConfirmed(rh.gs(OmnipodDashStrings.command_not_confirmed))
                    podStateManager.updateExpirationAlertSettings(
                        expirationReminderEnabled,
                        expirationReminderHours,
                        expirationAlarmEnabled,
                        expirationAlarmHours
                    )
                    podStateManager.updateLowReservoirAlertSettings(
                        lowReservoirAlertEnabled,
                        lowReservoirAlertUnits
                    )
                    alertSettingsSentAgain = 0
                }
            )
        }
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
        val expiryReminderDelay = podLifeLeft - expirationReminderHours.hours
        // expiry Alarm Delay, add 8 hours (grace period)
        val expiryAlarmDelay = podLifeLeft - expirationAlarmHours.hours + 8.hours
        val expiryImminentDelay = podLifeLeft - POD_EXPIRATION_IMMINENT_ALERT_HOURS_REMAINING.hours + 8.hours
        val reminderActive = expirationReminderEnabled && !expiryReminderDelay.isNegative()
        val alarmActive = expirationAlarmEnabled && !expiryAlarmDelay.isNegative()
        val imminentActive = expirationAlarmEnabled && !expiryImminentDelay.isNegative()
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
                AlertTrigger.TimerTrigger(if (reminderActive) expiryReminderDelay.inWholeMinutes.toShort() else 0),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.EVERY_MINUTE_AND_EVERY_15_MIN
            ),
            AlertConfiguration(
                AlertType.EXPIRATION,
                enabled = alarmActive,
                durationInMinutes = (expirationAlarmHours - 1).toLong().hours.inWholeMinutes.toShort(),
                autoOff = false,
                AlertTrigger.TimerTrigger(if (alarmActive) expiryAlarmDelay.inWholeMinutes.toShort() else 0),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.XXX3
            ),
            AlertConfiguration(
                AlertType.EXPIRATION_IMMINENT,
                enabled = imminentActive,
                durationInMinutes = 0,
                autoOff = false,
                AlertTrigger.TimerTrigger(if (imminentActive) expiryImminentDelay.inWholeMinutes.toShort() else 0),
                BeepType.FOUR_TIMES_BIP_BEEP,
                BeepRepetitionType.XXX3
            )
        )
    }

    private suspend fun playTestBeep(): PumpEnactResult = toPumpEnactResult {
        executeProgrammingCommand(
            historyEntry = { history.createRecord(OmnipodCommandType.PLAY_TEST_BEEP) },
            command = omnipodManager.playBeep(BeepType.LONG_SINGLE_BEEP),
            // A beep the pod did not confirm, or refused, is not a success: the screen then says that it failed.
            post = { failWhenNotConfirmed(rh.gs(OmnipodDashStrings.command_not_confirmed)) },
        )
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
    private suspend fun executeProgrammingCommand(
        pre: suspend () -> Unit = {},
        historyEntry: suspend () -> Long,
        activeCommandEntry: (historyId: Long) -> OmnipodDashPodStateManager.ActiveCommand =
            { historyId -> podStateManager.createActiveCommand(historyId) },
        command: Flow<*>,
        post: suspend () -> Unit = {},
        checkNoActiveCommand: Boolean = true,
        avoidSequenceClash: Boolean = true,
        failWhenNotTaken: Boolean = true
    ) {
        pre()
        if (checkNoActiveCommand) podStateManager.requireNoActiveCommand()
        if (avoidSequenceClash) avoidSequenceClash()
        val _ = activeCommandEntry(historyEntry())
        try {
            command.collect()
        } catch (e: Exception) {
            rethrowIfCancelled(e)
            podStateManager.activeCommand?.sendError = e
            aapsLogger.error(LTag.PUMP, "Error executing command", e)
        }
        // Only the answer to this command can have changed the pod status here. A later answer cannot tell any more whether
        // a pod that reset took the command.
        if (podStateManager.isPodKaput) podStateManager.activeCommand?.answeredWithFault = true
        // No check for an open command here: the command made one just before, so a missing one is an error.
        history.updateFromState(podStateManager)
        var denied = false
        confirmActiveCommand(onDenied = { denied = true })
        verifyPumpState()
        queueStatusReadWhenUnconfirmed()
        checkPodKaput()
        refreshOverview()
        if (denied && failWhenNotTaken) throw CommandNotTakenException(podFaultText() ?: rh.gs(OmnipodDashStrings.command_not_taken))
        post()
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
    private suspend fun avoidSequenceClash() {
        val last = podStateManager.sequenceNumberOfLastProgrammingCommand
        if (last != null && (podStateManager.messageSequenceNumber.toInt() and 0x0f) == (last.toInt() and 0x0f)) {
            aapsLogger.info(LTag.PUMPCOMM, "The next command would have the sequence number $last of the last programming command: a status read first")
            omnipodManager.getStatus(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE).collect()
        }
    }

    /**
     * A command the pod did not confirm is checked by a status read. The read is queued here, before this command
     * ends, so the queue is not empty in between. The check every minute stays for a pod that is out of reach longer.
     */
    private fun queueStatusReadWhenUnconfirmed() {
        if (podStateManager.isPodRunning && podStateManager.activeCommand != null) {
            // Queue-worker deadlock guard — don't unwrap the .launch. See CommandQueue kdoc.
            pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.readStatus(rh.gs(OmnipodDashStrings.unconfirmed_command)) }
        }
    }

    private fun refreshOverview() {
        rxBus.send(EventRefreshOverview("Dash command", false))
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
                    // Through the state manager, which stores it: after an app restart the bolus must not look as running.
                    podStateManager.markLastBolusComplete()?.run {
                        val deliveredUnits = requestedUnits - bolusUnitsRemaining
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
                    }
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

    private suspend fun verifyPumpState() {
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
                currentTimeMillis(), // Note: It would be nice if TBR end could be estimated, but this will add a lot of complexity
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
        cancelTempBasalIfActive()
        whenCommandOpen { confirmActiveCommand() }
    }

    /**
     * The driver has already put AAPS right (it ended the temp basal on one side), so nothing is left for the user to
     * do now: an announcement in the history, not an alarm.
     */
    private suspend fun announceTempBasalOutOfSync() {
        pumpSync.insertAnnouncement(
            error = rh.gs(OmnipodDashStrings.temp_basal_out_of_sync),
            pumpId = currentTimeMillis(),
            pumpType = PumpType.OMNIPOD_DASH,
            pumpSerial = serialNumber()
        )
    }

    override fun clearAllTables() = runBlocking { historyRecordDao.deleteAll() }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "omnipod_dash_settings",
        title = OmnipodDashStrings.omnipod_dash_name,
        items = listOfNotNull(
            // Beeps subscreen
            PreferenceSubScreenDef(
                key = "omnipod_dash_beeps",
                title = OmnipodCommonStrings.omnipod_common_preferences_category_confirmation_beeps,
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
                title = OmnipodCommonStrings.omnipod_common_preferences_category_alerts,
                items = listOf(
                    OmnipodBooleanPreferenceKey.ExpirationReminder,
                    OmnipodIntPreferenceKey.ExpirationReminderHours,
                    OmnipodBooleanPreferenceKey.ExpirationAlarm,
                    OmnipodIntPreferenceKey.ExpirationAlarmHours,
                    OmnipodBooleanPreferenceKey.LowReservoirAlert,
                    OmnipodIntPreferenceKey.LowReservoirAlertUnits
                )
            )
        ),
        icon = pluginDescription.icon
    )

}
