package app.aaps.pump.omnipod.omnipod5.ui.compose

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventQueueChanged
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.queue.command.CommandResumeDelivery
import app.aaps.pump.omnipod.common.ui.OmnipodTimeAgo
import app.aaps.pump.omnipod.omnipod5.O5PumpPlugin
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings
import org.mockito.kotlin.mock
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import java.time.Duration

/**
 * Mirrors `DashOverviewViewModelTest`'s pattern for
 * O5's [O5OverviewViewModel] - covers [app.aaps.core.ui.compose.pump.PumpOverviewUiState]
 * assembly (the initial value produced by `buildUiState()`), including action visibility
 * before activation and while delivery is running or suspended.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class O5OverviewViewModelTest {

    @Mock private lateinit var rh: TextResolver
    @Mock private lateinit var podStateManager: O5PodStateManager
    @Mock private lateinit var commandQueue: CommandQueue
    @Mock private lateinit var rxBus: RxBus
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var config: Config
    @Mock private lateinit var ch: ConcentrationHelper

    /** The platform text of a time ago, as the Android port gives it for these two cases. */
    private val timeAgo = OmnipodTimeAgo { millis -> if (millis < 10_000) "moments ago" else "$millis ms ago" }
    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        Dispatchers.setMain(UnconfinedTestDispatcher())

        whenever(rxBus.toFlow(EventPumpStatusChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventQueueChanged::class)).thenReturn(emptyFlow())

        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.NOT_STARTED)

        whenever(rh.gs(any<TextRef>())).thenReturn("label")
        whenever(rh.gs(any<TextRef>(), any(), any())).thenReturn("label")
        whenever(dateUtil.dateAndTimeString(any())).thenReturn("date")
        whenever(ch.insulinAmountString(any())).thenReturn("0 U")
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() = O5OverviewViewModel(rh, mock<O5PumpPlugin>(), podStateManager, commandQueue, rxBus, dateUtil, config, ch, timeAgo)

    @ParameterizedTest
    @CsvSource(
        "ALARM_EMPTY_RESERVOIR, RESERVOIR_EMPTY",
        "ALARM_ALERT0, AUTO_OFF",
        "ALARM_PUMP_EXPIRED, POD_EXPIRED",
        "ALARM_OCCLUDED, OCCLUDED",
        "ALARM_SYNC_WITHOUT_CLOSED_LOOP, POD_ERROR"
    )
    fun faultCategory_showsTheWordsOfTheOmnipod5App(alarm: AlarmType, category: PdmFaultCategory) {
        val ref = "19-00006-02251-152"
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.alarmType).thenReturn(alarm)
        whenever(podStateManager.pdmRef).thenReturn(ref)
        whenever(rh.gs(any<TextRef>())).thenAnswer { invocation ->
            val text = invocation.getArgument<TextRef>(0)
            if (text == OmnipodCommonStrings.omnipod_common_pdm_notification_label) "PDM Notification" else text.toString()
        }
        whenever(rh.gs(eq(OmnipodCommonStrings.omnipod_common_pdm_notification_format), any(), any())).thenAnswer { "${it.arguments[1]}|${it.arguments[2]}" }

        val row = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>().single { it.label == "PDM Notification" }

        assertThat(row.value).isEqualTo("${O5PodFaultTexts.title(category)}|${O5PodFaultTexts.text(category, ref)}")
    }

    @ParameterizedTest
    @EnumSource(AlarmType::class, names = ["NONE", "UNKNOWN", "ALARM_OCCLUDED"])
    fun missingReference_doesNotShowPdmRow(alarm: AlarmType) {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.alarmType).thenReturn(alarm)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pdm_notification_label)).thenReturn("PDM Notification")

        val rows = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>()

        assertThat(rows.none { it.label == "PDM Notification" }).isTrue()
    }

    @Test
    fun faultCode_usesUnsignedValue_andKeepsFaultTime() {
        val alarm = AlarmType.ALARM_SYNC_WITHOUT_CLOSED_LOOP
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.alarmType).thenReturn(alarm)
        whenever(podStateManager.alarmTime).thenReturn(100)
        whenever(podStateManager.minutesSinceActivation).thenReturn(100)
        whenever(rh.gs(CoreUiStrings.errors)).thenReturn("Errors")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description, 152, alarm.toString())).thenReturn("Pod Fault: 152 $alarm")
        whenever(rh.gs(Omnipod5Strings.omnipod_5_pod_fault_time_label)).thenReturn("Fault Occurred")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_two_strings_concatenated_by_colon, "Fault Occurred", "moments ago")).thenReturn("Fault Occurred: moments ago")

        val row = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>().single { it.label == "Errors" }

        assertThat(row.value).isEqualTo("Pod Fault: 152 $alarm\nFault Occurred: moments ago")
        assertThat(row.level).isEqualTo(StatusLevel.CRITICAL)
    }

    // An alarm status response with fault code 0 gives NONE. It is not a fault, so there is no error to show.
    @Test
    fun faultCodeNone_isNoError() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.alarmType).thenReturn(AlarmType.NONE)
        whenever(rh.gs(CoreUiStrings.errors)).thenReturn("Errors")

        val row = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>().single { it.label == "Errors" }

        assertThat(row.level).isEqualTo(StatusLevel.NORMAL)
    }

    // A real Dash pod with LUMP_OF_COAL stored the fault code NONE. Only "Deactivate Pod" is left for such a pod, and the
    // Errors row must tell why.
    @Test
    fun lumpOfCoalPodWithFaultCodeNone_tellsThatTheActivationTimeIsExceeded() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PRIME_COMPLETED)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.LUMP_OF_COAL)
        whenever(podStateManager.alarmType).thenReturn(AlarmType.NONE)
        whenever(rh.gs(CoreUiStrings.errors)).thenReturn("Errors")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_error_pod_fault_activation_time_exceeded)).thenReturn("Activation time exceeded")

        val row = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>().single { it.label == "Errors" }

        assertThat(row.value).isEqualTo("Activation time exceeded")
        assertThat(row.level).isEqualTo(StatusLevel.CRITICAL)
    }

    // The pod does not send its fault code by itself. The Errors row must still tell that the pod stopped.
    @Test
    fun alarmPodWithoutFaultCode_tellsThatDeliveryStopped() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PRIME_COMPLETED)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.ALARM)
        whenever(rh.gs(CoreUiStrings.errors)).thenReturn("Errors")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_fault_text)).thenReturn("Insulin delivery stopped")

        val row = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>().single { it.label == "Errors" }

        assertThat(row.value).isEqualTo("Insulin delivery stopped")
        assertThat(row.level).isEqualTo(StatusLevel.CRITICAL)
    }

    @Test
    fun preActivation_buildsPlaceholderRows_criticalPodStatus_andOffersActivate() {
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_status)).thenReturn("Pod status")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_expiry_date)).thenReturn("Pod expires")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_hard_end_date)).thenReturn("Pod hard end")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_activate_pod)).thenReturn("Activate pod")
        whenever(rh.gs(CoreUiStrings.refresh)).thenReturn("Refresh")

        val state = createViewModel().uiState.value

        assertThat(state.infoRows).isNotEmpty()
        assertThat(state.statusBanner).isNull()
        assertThat(state.queueStatus).isNull()

        val podStatusRow = state.infoRows.filterIsInstance<PumpInfoRow>().first { it.label == "Pod status" }
        assertThat(podStatusRow.level).isEqualTo(StatusLevel.CRITICAL)

        val podExpiresIndex = state.infoRows.indexOfFirst { it is PumpInfoRow && it.label == "Pod expires" }
        val podHardEndRow = state.infoRows.filterIsInstance<PumpInfoRow>().first { it.label == "Pod hard end" }
        assertThat(podHardEndRow.value).isEqualTo("-")
        assertThat(state.infoRows.indexOf(podHardEndRow)).isEqualTo(podExpiresIndex + 1)

        val refresh = state.primaryActions.first { it.label == "Refresh" }
        assertThat(refresh.enabled).isFalse()
        val activate = state.managementActions.first { it.label == "Activate pod" }
        assertThat(activate.visible).isTrue()
    }

    @Test
    fun activePod_hardEndIsEightHoursAfterExpiry() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.podLifeInHours).thenReturn(16.toShort())
        whenever(podStateManager.minutesSinceActivation).thenReturn(0.toShort())
        whenever(podStateManager.lastStatusResponseReceived).thenReturn(System.currentTimeMillis())
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_expiry_date)).thenReturn("Pod expires")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_hard_end_date)).thenReturn("Pod hard end")
        whenever(dateUtil.dateAndTimeString(any())).thenAnswer { invocation -> invocation.getArgument<Long>(0).toString() }

        val rows = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>()
        val expiryValue = rows.first { it.label == "Pod expires" }.value.toLong()
        val hardEndValue = rows.first { it.label == "Pod hard end" }.value.toLong()

        assertThat(hardEndValue - expiryValue).isEqualTo(Duration.ofHours(8).toMillis())
    }

    @Test
    fun noConnectionAttemptsYet_showsPlaceholderBluetoothQuality() {
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_bluetooth_connection_quality)).thenReturn("BT quality")
        whenever(podStateManager.connectionAttempts).thenReturn(0)

        val state = createViewModel().uiState.value

        val btQualityRow = state.infoRows.filterIsInstance<PumpInfoRow>().first { it.label == "BT quality" }
        assertThat(btQualityRow.value).isEqualTo("-")
    }

    @Test
    fun connectionQuality_reportsSuccessfulOverAttemptedRatio() {
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_bluetooth_connection_quality)).thenReturn("BT quality")
        whenever(podStateManager.connectionAttempts).thenReturn(10)
        whenever(podStateManager.successfulConnections).thenReturn(8)

        val state = createViewModel().uiState.value

        val btQualityRow = state.infoRows.filterIsInstance<PumpInfoRow>().first { it.label == "BT quality" }
        assertThat(btQualityRow.value).contains("8/10")
    }

    @Test
    fun activatedPod_offersDeactivateNotActivate() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_activate_pod)).thenReturn("Activate pod")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_deactivate_pod)).thenReturn("Deactivate pod")

        val state = createViewModel().uiState.value

        val activate = state.managementActions.first { it.label == "Activate pod" }
        assertThat(activate.visible).isFalse()
        val deactivate = state.managementActions.first { it.label == "Deactivate pod" }
        assertThat(deactivate.visible).isTrue()
    }

    // Before the activation is complete only "Activate pod" is shown, so the user can go on with the activation.
    @Test
    fun healthyPodPartWayThroughActivation_offersActivateNotDeactivate() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PRIME_COMPLETED)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.CLUTCH_DRIVE_ENGAGED)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_activate_pod)).thenReturn("Activate pod")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_deactivate_pod)).thenReturn("Deactivate pod")

        val state = createViewModel().uiState.value

        assertThat(state.managementActions.first { it.label == "Activate pod" }.visible).isTrue()
        assertThat(state.managementActions.first { it.label == "Deactivate pod" }.visible).isFalse()
    }

    // A pod with LUMP_OF_COAL cannot finish its activation. Before, the only button was "Activate pod", which failed again.
    @Test
    fun lumpOfCoalPodPartWayThroughActivation_offersDeactivateNotActivate() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PRIME_COMPLETED)
        whenever(podStateManager.isPodActivationTimeExceeded).thenReturn(true)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_activate_pod)).thenReturn("Activate pod")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_deactivate_pod)).thenReturn("Deactivate pod")

        val state = createViewModel().uiState.value

        assertThat(state.managementActions.first { it.label == "Activate pod" }.visible).isFalse()
        assertThat(state.managementActions.first { it.label == "Deactivate pod" }.visible).isTrue()
    }

    // The pod does not send its fault code by itself, so it can report ALARM before the code is read. Such a pod cannot
    // finish its activation either.
    @Test
    fun alarmPodWithoutFaultCodePartWayThroughActivation_offersDeactivateNotActivate() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PRIME_COMPLETED)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.ALARM)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_activate_pod)).thenReturn("Activate pod")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_deactivate_pod)).thenReturn("Deactivate pod")

        val state = createViewModel().uiState.value

        assertThat(state.managementActions.first { it.label == "Activate pod" }.visible).isFalse()
        assertThat(state.managementActions.first { it.label == "Deactivate pod" }.visible).isTrue()
    }

    // An alarm status response with fault code 0 gives NONE. It is not a fault, so the user can go on with the activation.
    @Test
    fun faultCodeNonePartWayThroughActivation_stillOffersActivate() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PRIME_COMPLETED)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.CLUTCH_DRIVE_ENGAGED)
        whenever(podStateManager.alarmType).thenReturn(AlarmType.NONE)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_activate_pod)).thenReturn("Activate pod")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_deactivate_pod)).thenReturn("Deactivate pod")

        val state = createViewModel().uiState.value

        assertThat(state.managementActions.first { it.label == "Activate pod" }.visible).isTrue()
        assertThat(state.managementActions.first { it.label == "Deactivate pod" }.visible).isFalse()
    }

    @Test
    fun suspendedActivePod_offersResumeNotSuspend() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.RUNNING_ABOVE_MIN_VOLUME)
        whenever(podStateManager.deliverySuspended).thenReturn(true)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_button_resume_delivery)).thenReturn("Resume")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_button_suspend_delivery)).thenReturn("Suspend")

        val state = createViewModel().uiState.value

        val resume = state.primaryActions.first { it.label == "Resume" }
        assertThat(resume.visible).isTrue()
        assertThat(resume.enabled).isTrue()
        assertThat(state.primaryActions.none { it.label == "Suspend" }).isTrue()
    }

    @Test
    fun runningActivePod_offersNeitherSuspendNorResume() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.RUNNING_ABOVE_MIN_VOLUME)
        whenever(podStateManager.deliverySuspended).thenReturn(false)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_button_resume_delivery)).thenReturn("Resume")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_button_suspend_delivery)).thenReturn("Suspend")

        val state = createViewModel().uiState.value

        assertThat(state.primaryActions.first { it.label == "Resume" }.visible).isFalse()
        assertThat(state.primaryActions.none { it.label == "Suspend" }).isTrue()
    }

    @Test
    fun suspendedActivePod_busyQueue_disablesResume() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.RUNNING_ABOVE_MIN_VOLUME)
        whenever(podStateManager.deliverySuspended).thenReturn(true)
        whenever(commandQueue.size()).thenReturn(1)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_button_resume_delivery)).thenReturn("Resume")

        val resume = createViewModel().uiState.value.primaryActions.first { it.label == "Resume" }

        assertThat(resume.visible).isTrue()
        assertThat(resume.enabled).isFalse()
    }

    @Test
    fun activePod_resumeQueued_keepsResumeVisible() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.RUNNING_ABOVE_MIN_VOLUME)
        whenever(podStateManager.deliverySuspended).thenReturn(false)
        whenever(commandQueue.isCustomCommandInQueue(CommandResumeDelivery::class)).thenReturn(true)
        whenever(commandQueue.size()).thenReturn(1)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_button_resume_delivery)).thenReturn("Resume")

        val resume = createViewModel().uiState.value.primaryActions.first { it.label == "Resume" }

        assertThat(resume.visible).isTrue()
        assertThat(resume.enabled).isFalse()
    }

    @Test
    fun preActivation_suspendedState_doesNotOfferResume() {
        whenever(podStateManager.deliverySuspended).thenReturn(true)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_button_resume_delivery)).thenReturn("Resume")

        val resume = createViewModel().uiState.value.primaryActions.first { it.label == "Resume" }

        assertThat(resume.visible).isFalse()
    }

    @Test
    fun above50Reservoir_showsOver50RatherThanAnExactAmount() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.reservoirPulsesRemaining).thenReturn(null)
        whenever(rh.gs(CoreUiStrings.reservoir_label)).thenReturn("Reservoir")
        whenever(rh.gs(eq(CoreUiStrings.overview_reservoir_concentration_value_over), eq("0 U"))).thenReturn(">50 U")

        val row = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>().first { it.label == "Reservoir" }

        assertThat(row.value).isEqualTo(">50 U")
        assertThat(row.level).isEqualTo(StatusLevel.NORMAL)
    }

    @Test
    fun measuredReservoir_showsMeasuredAmount() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.reservoirPulsesRemaining).thenReturn(250)
        whenever(rh.gs(CoreUiStrings.reservoir_label)).thenReturn("Reservoir")
        whenever(ch.insulinAmountString(any())).thenReturn("12.5 U")
        whenever(ch.fromPump(any<PumpInsulin>(), eq(false))).thenReturn(12.5)

        val row = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>().first { it.label == "Reservoir" }

        assertThat(row.value).isEqualTo("12.5 U")
        assertThat(row.level).isEqualTo(StatusLevel.CRITICAL)
    }
}
