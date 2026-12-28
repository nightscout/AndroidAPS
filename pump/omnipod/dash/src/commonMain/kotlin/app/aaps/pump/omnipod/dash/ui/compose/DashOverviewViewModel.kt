package app.aaps.pump.omnipod.dash.ui.compose

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.defs.determineCorrectBasalSize
import app.aaps.core.interfaces.pump.defs.determineCorrectBolusSize
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.ScreenAction
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpCommunicationStatus
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.core.ui.compose.pump.tickerFlow
import app.aaps.pump.omnipod.common.EventOmnipodDashPumpValuesChanged
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.isFault
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.queue.command.CommandHandleTimeChange
import app.aaps.pump.omnipod.common.queue.command.CommandPlayTestBeep
import app.aaps.pump.omnipod.common.queue.command.CommandResumeDelivery
import app.aaps.pump.omnipod.common.queue.command.CommandSilenceAlerts
import app.aaps.pump.omnipod.common.queue.command.CommandSuspendDelivery
import app.aaps.pump.omnipod.common.ui.OmnipodTimeAgo
import app.aaps.pump.omnipod.common.ui.compose.podExpiryRows
import app.aaps.pump.omnipod.common.ui.podFaultTextOrNull
import app.aaps.pump.omnipod.common.ui.wizard.compose.ActivationType
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodOverviewEvent
import app.aaps.pump.omnipod.common.util.timeZoneShortName
import app.aaps.pump.omnipod.dash.OmnipodDashPumpPlugin
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

@Stable
// Registered by `DashRegistration`, and deliberately unscoped so each screen gets its own.
@Inject
class DashOverviewViewModel(
    private val rh: TextResolver,
    private val podStateManager: OmnipodDashPodStateManager,
    private val omnipodDashPumpPlugin: OmnipodDashPumpPlugin,
    private val commandQueue: CommandQueue,
    private val rxBus: RxBus,
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    private val profileFunction: ProfileFunction,
    private val notificationManager: NotificationManager,
    private val uiInteraction: UiInteraction,
    private val config: Config,
    private val aapsLogger: AAPSLogger,
    private val ch: ConcentrationHelper,
    private val decimalFormatter: DecimalFormatter,
    private val timeAgo: OmnipodTimeAgo
) : ViewModel() {

    companion object {

        private const val PLACEHOLDER = "-"
        private const val MAX_TIME_DEVIATION_MINUTES = 10L

        /**
         * The pod keeps delivering for this long after [OmnipodDashPodStateManager.expiry],
         * which already reports the nominal expiry with the grace period deducted.
         */
        private const val POD_GRACE_PERIOD_HOURS = 8L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val communicationStatus = PumpCommunicationStatus(rxBus, commandQueue, rh, scope)

    private val _events = MutableSharedFlow<OmnipodOverviewEvent>(extraBufferCapacity = 5)
    val events: SharedFlow<OmnipodOverviewEvent> = _events

    // Trigger flow from RxBus omnipod events
    private val omnipodRefresh = MutableStateFlow(0L).also { flow ->
        scope.launch {
            rxBus.toFlow(EventOmnipodDashPumpValuesChanged::class)
                .collect { flow.value = Clock.System.now().toEpochMilliseconds() }
        }
    }

    val uiState: StateFlow<PumpOverviewUiState> = combine(
        communicationStatus.refreshTrigger,
        omnipodRefresh,
        tickerFlow(15_000L)
    ) { _, _, _ -> buildUiState() }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = buildUiState()
    )

    private fun buildUiState(): PumpOverviewUiState {
        val infoRows = buildInfoRows()
        val primaryActions = buildPrimaryActions()
        val managementActions = buildManagementActions()

        return PumpOverviewUiState(
            statusBanner = communicationStatus.statusBanner(),
            infoRows = infoRows,
            primaryActions = primaryActions,
            managementActions = managementActions,
            queueStatus = communicationStatus.queueStatus()
        )
    }

    // region Info Rows

    private fun buildInfoRows(): List<PumpInfoRow> = buildList {
        val initialized = podStateManager.activationProgress.isAtLeast(ActivationProgress.SET_UNIQUE_ID)

        // Bluetooth section (Dash-specific)
        add(
            PumpInfoRow(
                label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_bluetooth_address),
                value = podStateManager.bluetoothAddress ?: PLACEHOLDER
            )
        )

        val connPct = podStateManager.connectionSuccessRatio() * 100
        val connAttempts = podStateManager.failedConnectionsAfterRetries + podStateManager.successfulConnectionAttemptsAfterRetries
        val connQualityStr = "${decimalFormatter.to2Decimal(connPct.toDouble())} %"
        val connQuality = "${podStateManager.successfulConnectionAttemptsAfterRetries}/$connAttempts :: $connQualityStr"
        val connLevel = when {
            connPct < 70 && podStateManager.successfulConnectionAttemptsAfterRetries > 50 -> StatusLevel.CRITICAL
            connPct < 90 && podStateManager.successfulConnectionAttemptsAfterRetries > 50 -> StatusLevel.WARNING
            else                                                                          -> StatusLevel.NORMAL
        }
        add(
            PumpInfoRow(
                label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_bluetooth_connection_quality),
                value = connQuality,
                level = connLevel
            )
        )

        if (config.isEngineeringMode()) {
            add(
                PumpInfoRow(
                    label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_delivery_status),
                    value = podStateManager.deliveryStatus?.toString() ?: PLACEHOLDER
                )
            )
        }

        // Pod identity
        if (!initialized) {
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_unique_id), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_lot_number), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_sequence_number), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_firmware_version), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_time_on_pod), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_expiry_date), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_hard_end_date), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_status), value = buildPodStatusText(), level = buildPodStatusLevel()))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_last_connection), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_last_bolus), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_base_basal_rate), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_temp_basal_rate), value = PLACEHOLDER, visible = false))
            add(PumpInfoRow(label = rh.gs(CoreUiStrings.reservoir_label), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_total_delivered), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_active_alerts), value = PLACEHOLDER))
            add(PumpInfoRow(label = rh.gs(CoreUiStrings.errors), value = PLACEHOLDER))
        } else {
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_unique_id), value = podStateManager.uniqueId.toString()))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_lot_number), value = podStateManager.lotNumber.toString()))
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_sequence_number), value = podStateManager.podSequenceNumber.toString()))
            add(
                PumpInfoRow(
                    label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_firmware_version),
                    value = rh.gs(OmnipodCommonStrings.omnipod_common_overview_firmware_version_value, podStateManager.firmwareVersion.toString(), podStateManager.bluetoothVersion.toString())
                )
            )

            // Time on pod
            val timeZoneStr = podStateManager.timeZoneId?.let { tzId ->
                podStateManager.timeZoneUpdated?.let { tzUpdated ->
                    timeZoneShortName(tzId, tzUpdated)
                } ?: PLACEHOLDER
            } ?: PLACEHOLDER

            val timeOnPodValue = podStateManager.time?.let {
                rh.gs(OmnipodCommonStrings.omnipod_common_time_with_timezone, dateUtil.dateAndTimeString(it), timeZoneStr)
            } ?: PLACEHOLDER

            val timeDeviationTooBig = podStateManager.timeDrift?.let {
                it.absoluteValue > MAX_TIME_DEVIATION_MINUTES.minutes
            } == true
            val timeLevel = when {
                !podStateManager.sameTimeZone -> StatusLevel.CRITICAL  // magenta → critical
                timeDeviationTooBig           -> StatusLevel.WARNING
                else                          -> StatusLevel.NORMAL
            }
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_time_on_pod), value = timeOnPodValue, level = timeLevel))

            // Pod expiry and pod hard end (end of the grace period following expiry)
            val expiresAt = podStateManager.expiry
            addAll(
                podExpiryRows(
                    rh, dateUtil, dateUtil.now(),
                    expiresAt = expiresAt,
                    hardEndAt = expiresAt?.let { it + POD_GRACE_PERIOD_HOURS.hours.inWholeMilliseconds }
                ) { dateUtil.dateAndTimeString(it) }
            )

            // Pod status
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_status), value = buildPodStatusText(), level = buildPodStatusLevel()))

            // Last connection
            val lastConnValue = if (podStateManager.isUniqueIdSet) {
                timeAgo.timeAgo(Clock.System.now().toEpochMilliseconds() - podStateManager.lastUpdatedSystem)
            } else PLACEHOLDER
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_last_connection), value = lastConnValue))

            // Last bolus
            val (lastBolusText, lastBolusLevel) = buildLastBolus()
            lastBolusText?.let {
                add(PumpInfoRow(label = rh.gs(CoreUiStrings.last_bolus_label), value = it, level = lastBolusLevel))
            }

            // Base basal rate
            val basalText = if (podStateManager.basalProgram != null && !podStateManager.isSuspended) {
                ch.basalRateString(
                    rate = PumpRate(omnipodDashPumpPlugin.model().determineCorrectBasalSize(podStateManager.basalProgram!!.rateAt(Clock.System.now().toEpochMilliseconds(), podStateManager.timeZoneOffset))),
                    isAbsolute = true
                )
            } else PLACEHOLDER
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_base_basal_rate), value = basalText))

            // Temp basal
            val tempBasalText = buildTempBasalText()
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_temp_basal_rate), value = tempBasalText, visible = tempBasalText != PLACEHOLDER))

            // Reservoir
            val (reservoirText, reservoirLevel) = buildReservoir()
            add(PumpInfoRow(label = rh.gs(CoreUiStrings.reservoir_label), value = reservoirText, level = reservoirLevel))

            // Total delivered
            val totalDelivered = if (podStateManager.isActivationCompleted && podStateManager.pulsesDelivered != null) {
                ch.insulinAmountString(PumpInsulin(podStateManager.pulsesDelivered!! * PodConstants.POD_PULSE_BOLUS_UNITS))
            } else PLACEHOLDER
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_total_delivered), value = totalDelivered))

            // Active alerts
            val alertsText = podStateManager.activeAlerts?.let {
                it.joinToString("\n") { t -> translatedActiveAlert(t) }
            } ?: PLACEHOLDER
            add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_active_alerts), value = alertsText))

            // Errors
            val errors = buildList {
                // Why the pod stopped for good: its fault, an activation that took too long, or an alarm with no code yet.
                // The fault code NONE is no fault.
                podFaultTextOrNull(rh, podStateManager.alarmType, podStateManager.podStatus)?.let { add(it) }
            }
            val errorsText = if (errors.isEmpty()) PLACEHOLDER else errors.joinToString("\n")
            val errorsLevel = if (errors.isEmpty()) StatusLevel.NORMAL else StatusLevel.CRITICAL
            add(PumpInfoRow(label = rh.gs(CoreUiStrings.errors), value = errorsText, level = errorsLevel))

            // PDM-style notification: shows the fault the way it would have looked on the PDM itself
            // (header + explanatory text + Ref code), so the user can report it to Insulet as if they
            // had used a PDM. Which header/text applies follows the same PDM-style fault category as
            // the Ref code (see AlarmType.pdmFaultCategory).
            podStateManager.alarmType?.pdmFaultCategory?.let { category ->
                podStateManager.pdmRef?.let { ref ->
                    val value = category.notificationText(rh, ref)
                    add(PumpInfoRow(label = rh.gs(OmnipodCommonStrings.omnipod_common_pdm_notification_label), value = value))
                }
            }
        }
    }

    // endregion

    // region Actions

    private fun buildPrimaryActions(): List<ScreenAction> {
        val queueEmpty = isQueueEmpty()

        return listOf(
            ScreenAction(
                label = rh.gs(CoreUiStrings.refresh),
                icon = Icons.Filled.Refresh,
                enabled = podStateManager.isUniqueIdSet && queueEmpty,
                onClick = {
                    viewModelScope.launch { commandQueue.readStatus(rh.gs(CoreUiStrings.refresh)) }
                }
            ),
            ScreenAction(
                label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_button_silence_alerts),
                icon = Icons.Filled.NotificationsOff,
                enabled = queueEmpty,
                visible = podStateManager.isPodRunning && (podStateManager.activeAlerts?.isNotEmpty() == true || commandQueue.isCustomCommandInQueue(CommandSilenceAlerts::class)),
                onClick = { runCustomCommandWithErrorDialog(CommandSilenceAlerts(), rh.gs(OmnipodCommonStrings.omnipod_common_error_failed_to_silence_alerts)) }
            ),
            ScreenAction(
                label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_button_resume_delivery),
                icon = Icons.Filled.PlayArrow,
                enabled = queueEmpty,
                visible = podStateManager.isPodRunning && (podStateManager.isSuspended || commandQueue.isCustomCommandInQueue(CommandResumeDelivery::class)),
                onClick = { runCustomCommandWithErrorDialog(CommandResumeDelivery(), rh.gs(OmnipodCommonStrings.omnipod_common_error_failed_to_resume_delivery)) }
            ),
            ScreenAction(
                label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_button_suspend_delivery),
                icon = Icons.Filled.Pause,
                visible = false, // Suspend button always hidden for Dash (same as fragment)
                onClick = { runCustomCommandWithErrorDialog(CommandSuspendDelivery(), rh.gs(OmnipodCommonStrings.omnipod_common_error_failed_to_suspend_delivery)) }
            ),
            ScreenAction(
                label = rh.gs(OmnipodCommonStrings.omnipod_common_overview_button_set_time),
                icon = Icons.Filled.Schedule,
                enabled = !podStateManager.isSuspended && queueEmpty,
                visible = podStateManager.isActivationCompleted && !podStateManager.sameTimeZone,
                onClick = { runCustomCommandWithErrorDialog(CommandHandleTimeChange(true), rh.gs(OmnipodCommonStrings.omnipod_common_error_failed_to_set_time)) }
            )
        )
    }

    private fun buildManagementActions(): List<ScreenAction> {
        isQueueEmpty()
        // A pod in alarm, or a pod that reports LUMP_OF_COAL, cannot finish its activation: only "Deactivate Pod" is left.
        val activationCannotFinish = !podStateManager.isActivationCompleted &&
            (podStateManager.alarmType.isFault() || podStateManager.podStatus == PodStatus.ALARM ||
                podStateManager.podStatus?.isActivationTimeExceeded() == true)

        return listOf(
            ScreenAction(
                label = rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_activate_pod),
                icon = Icons.Filled.PlayArrow,
                visible = !podStateManager.isActivationCompleted && !activationCannotFinish,
                onClick = { onActivatePodClicked() }
            ),
            ScreenAction(
                label = rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_deactivate_pod),
                icon = Icons.Filled.Pause,
                // As soon as a pod is paired, not only after activation. A pod that faults part way through
                // activation can only be removed here: when deactivation fails, the wizard offers "Discard" (#1217).
                visible = podStateManager.bluetoothAddress != null || podStateManager.ltk != null,
                onClick = { _events.tryEmit(OmnipodOverviewEvent.StartDeactivation) }
            ),
            ScreenAction(
                label = rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_play_test_beep),
                icon = Icons.AutoMirrored.Filled.VolumeUp,
                enabled = podStateManager.activationProgress.isAtLeast(ActivationProgress.PHASE_1_COMPLETED) && !commandQueue.isCustomCommandInQueue(CommandPlayTestBeep::class),
                visible = podStateManager.activationProgress.isAtLeast(ActivationProgress.PHASE_1_COMPLETED),
                onClick = { runCustomCommandWithErrorDialog(CommandPlayTestBeep(), rh.gs(OmnipodCommonStrings.omnipod_common_error_failed_to_play_test_beep)) }
            ),
            ScreenAction(
                label = rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_pod_history),
                icon = Icons.Filled.History,
                onClick = { _events.tryEmit(OmnipodOverviewEvent.ShowHistory) }
            ),
            ScreenAction(
                label = rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_discard_pod),
                icon = Icons.Filled.Delete,
                visible = podStateManager.uniqueId != null && podStateManager.activationProgress.isBefore(ActivationProgress.SET_UNIQUE_ID),
                onClick = { onDiscardPodClicked() }
            )
        )
    }

    // endregion

    // region Action handlers

    private fun onActivatePodClicked() {
        viewModelScope.launch {
            _events.tryEmit(OmnipodOverviewEvent.StartActivation(activationType()))
        }
    }

    private fun activationType(): ActivationType =
        if (podStateManager.activationProgress.isAtLeast(ActivationProgress.PRIME_COMPLETED)) ActivationType.SHORT else ActivationType.LONG

    /** The first step of a pod change: the active pod off first, else the activation of a new one (or of a pod part way through it). */
    fun patchChangeEvent(): OmnipodOverviewEvent =
        if (podStateManager.isActivationCompleted) OmnipodOverviewEvent.StartDeactivation
        else OmnipodOverviewEvent.StartActivation(activationType())

    private fun onDiscardPodClicked() {
        _events.tryEmit(
            OmnipodOverviewEvent.ConfirmDiscardPod(
                rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_discard_pod),
                rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_discard_pod_confirmation)
            )
        )
    }

    fun confirmDiscardPod() {
        omnipodDashPumpPlugin.removePod()
    }

    // endregion

    // region Helpers

    private fun buildPodStatusText(): String {
        return if (podStateManager.activationProgress == ActivationProgress.NOT_STARTED) {
            rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_no_active_pod)
        } else if (!podStateManager.isActivationCompleted) {
            if (!podStateManager.isUniqueIdSet) {
                rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_waiting_for_activation)
            } else {
                if (podStateManager.activationProgress.isBefore(ActivationProgress.PRIME_COMPLETED)) {
                    rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_waiting_for_activation)
                } else {
                    rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_waiting_for_cannula_insertion)
                }
            }
        } else {
            if (podStateManager.podStatus!!.isRunning()) {
                if (podStateManager.isSuspended) {
                    rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_suspended)
                } else {
                    rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_running)
                }
            } else {
                podStateManager.podStatus.toString()
            }
        }
    }

    private fun buildPodStatusLevel(): StatusLevel = when {
        !podStateManager.isActivationCompleted || podStateManager.isPodKaput || podStateManager.isSuspended -> StatusLevel.CRITICAL
        podStateManager.activeCommand != null                                                               -> StatusLevel.WARNING
        else                                                                                                -> StatusLevel.NORMAL
    }

    private fun buildLastBolus(): Pair<String?, StatusLevel> {
        podStateManager.activeCommand?.let {
            val requestedBolus = it.requestedBolus
            if (requestedBolus != null) {
                var text = ch.insulinAmountAgoString(
                    PumpInsulin(omnipodDashPumpPlugin.model().determineCorrectBolusSize(requestedBolus)),
                    it.createdRealtime
                )
                text = rh.gs(InterfacesStrings.value_with_detail, text, rh.gs(OmnipodCommonStrings.omnipod_common_uncertain))
                return text to StatusLevel.CRITICAL
            }
        }
        podStateManager.lastBolus?.let {
            val bolusSize = it.deliveredUnits() ?: it.requestedUnits
            val text = ch.insulinAmountAgoString(
                PumpInsulin(omnipodDashPumpPlugin.model().determineCorrectBolusSize(bolusSize)),
                it.startTime
            )
            val level = if (!it.deliveryComplete) StatusLevel.WARNING else StatusLevel.NORMAL
            return text to level
        }
        return null to StatusLevel.NORMAL
    }

    private fun buildTempBasalText(): String {
        val tempBasal = podStateManager.tempBasal
        if (podStateManager.isActivationCompleted && podStateManager.tempBasalActive && tempBasal != null) {
            return ch.basalTbrString(
                rate = PumpRate(tempBasal.rate),
                startTime = tempBasal.startTime,
                durationInMin = tempBasal.durationInMinutes.toInt()
            )
        }
        return PLACEHOLDER
    }

    private fun buildReservoir(): Pair<String, StatusLevel> {
        val reservoirLevel = podStateManager.pulsesRemaining?.let { PumpInsulin(it * PodConstants.POD_PULSE_BOLUS_UNITS) }
        return reservoirLevel?.let {
            val lowThreshold = PodConstants.DEFAULT_MAX_RESERVOIR_ALERT_THRESHOLD.toDouble()
            val text = ch.insulinAmountString(it)
            val level = if (ch.fromPump(it) < lowThreshold) StatusLevel.CRITICAL else StatusLevel.NORMAL
            text to level
        } ?: (rh.gs(CoreUiStrings.overview_reservoir_concentration_value_over, ch.insulinAmountString(PumpInsulin(50.0))) to StatusLevel.NORMAL)
    }

    private fun translatedActiveAlert(alert: AlertType): String {
        val id = when (alert) {
            AlertType.LOW_RESERVOIR       -> OmnipodCommonStrings.omnipod_common_alert_low_reservoir
            AlertType.EXPIRATION          -> OmnipodCommonStrings.omnipod_common_alert_expiration_advisory
            AlertType.EXPIRATION_IMMINENT -> OmnipodCommonStrings.omnipod_common_alert_expiration
            AlertType.USER_SET_EXPIRATION -> OmnipodCommonStrings.omnipod_common_alert_expiration_advisory
            AlertType.AUTO_OFF            -> OmnipodCommonStrings.omnipod_common_alert_shutdown_imminent
            AlertType.SUSPEND_IN_PROGRESS -> OmnipodCommonStrings.omnipod_common_alert_delivery_suspended
            AlertType.SUSPEND_ENDED       -> OmnipodCommonStrings.omnipod_common_alert_delivery_suspended
            else                          -> OmnipodCommonStrings.omnipod_common_alert_unknown_alert
        }
        return rh.gs(id)
    }

    private fun isQueueEmpty(): Boolean = commandQueue.size() == 0 && commandQueue.performing() == null

    // endregion

    private fun runCustomCommandWithErrorDialog(customCommand: CustomCommand, errorMessagePrefix: String) {
        viewModelScope.launch {
            val result = commandQueue.customCommand(customCommand)
            if (!result.success) {
                _events.tryEmit(
                    OmnipodOverviewEvent.ShowErrorDialog(
                        rh.gs(CoreUiStrings.warning),
                        rh.gs(OmnipodCommonStrings.omnipod_common_two_strings_concatenated_by_colon, errorMessagePrefix, result.comment)
                    )
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        scope.cancel()
    }
}
