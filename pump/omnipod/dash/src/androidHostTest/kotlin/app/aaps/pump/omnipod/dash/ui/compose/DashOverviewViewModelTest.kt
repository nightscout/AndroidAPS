package app.aaps.pump.omnipod.dash.ui.compose

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventQueueChanged
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.pump.omnipod.common.EventOmnipodDashPumpValuesChanged
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.ui.OmnipodTimeAgo
import app.aaps.pump.omnipod.dash.OmnipodDashPumpPlugin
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
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * Unit test for [DashOverviewViewModel]'s [PumpOverviewUiState] assembly (the initial value produced
 * by buildUiState()). The screen rendering itself is covered by core:ui's PumpOverviewScreenTest.
 *
 * Most tests keep the pod in the pre-activation ("not initialized", activationProgress = NOT_STARTED)
 * state which is the least stub-heavy branch of buildInfoRows(): it emits placeholder rows and never
 * dereferences the pod's optional fields (basalProgram, lastBolus, time, expiry, ...) nor the pump
 * plugin's model()/determineCorrect* helpers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DashOverviewViewModelTest {

    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var podStateManager: OmnipodDashPodStateManager
    @Mock private lateinit var commandQueue: CommandQueue
    @Mock private lateinit var rxBus: RxBus
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var profileFunction: ProfileFunction
    @Mock private lateinit var notificationManager: NotificationManager
    @Mock private lateinit var uiInteraction: UiInteraction
    @Mock private lateinit var config: Config
    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var ch: ConcentrationHelper
    private val decimalFormatter: DecimalFormatter = mock { on { to2Decimal(any<Double>()) } doAnswer { it.getArgument<Double>(0).toString() } }
    private val timeAgo = OmnipodTimeAgo { "a while ago" }

    private val omnipodDashPumpPlugin: OmnipodDashPumpPlugin = mock()

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        Dispatchers.setMain(UnconfinedTestDispatcher())

        // rx wiring touched at construction: PumpCommunicationStatus subscribes to these two, and the
        // omnipodRefresh field launches a collector on EventOmnipodDashPumpValuesChanged.
        whenever(rxBus.toFlow(EventPumpStatusChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventQueueChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventOmnipodDashPumpValuesChanged::class)).thenReturn(emptyFlow())

        // buildUiState() reads activationProgress heavily; NOT_STARTED keeps the simple pre-activation branch.
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.NOT_STARTED)

        // Every info-row / action label goes through rh.gs(Int); unstubbed returns null -> non-null String NPE.
        whenever(rh.gs(any<Int>())).thenReturn("label")
        whenever(rh.gs(any<TextRef>())).thenReturn("label")
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() = DashOverviewViewModel(
        rh, podStateManager, omnipodDashPumpPlugin, commandQueue, rxBus, dateUtil,
        preferences, profileFunction, notificationManager, uiInteraction, config,
        aapsLogger, ch, decimalFormatter, timeAgo
    )

    @Test
    fun preActivation_buildsPlaceholderRows_criticalPodStatus_andOffersActivate() {
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_pod_status)).thenReturn("Pod status")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_activate_pod)).thenReturn("Activate pod")
        whenever(rh.gs(CoreUiStrings.refresh)).thenReturn("Refresh")

        val state = createViewModel().uiState.value

        // Dash always renders the info section (unlike the Dana not-configured empty state).
        assertThat(state.infoRows).isNotEmpty()
        assertThat(state.statusBanner).isNull()
        assertThat(state.queueStatus).isNull()

        // Pre-activation pod is not activation-completed -> pod status row is CRITICAL.
        val podStatusRow = state.infoRows.filterIsInstance<PumpInfoRow>().first { it.label == "Pod status" }
        assertThat(podStatusRow.level).isEqualTo(StatusLevel.CRITICAL)

        // Refresh needs a set unique id (false here) -> disabled; management offers "Activate pod".
        val refresh = state.primaryActions.first { it.label == "Refresh" }
        assertThat(refresh.enabled).isFalse()
        val activate = state.managementActions.first { it.label == "Activate pod" }
        assertThat(activate.visible).isTrue()
    }

    /**
     * A pod that faults part way through activation (after it got its unique id) can only be removed with
     * "Deactivate": when deactivation fails, the wizard offers "Discard". "Discard" itself is not shown at
     * this point, so without "Deactivate" the pod could not be removed at all (#1217).
     */
    @Test
    fun pairedPodPartWayThroughActivation_offersDeactivate() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PRIME_COMPLETED)
        whenever(podStateManager.isUniqueIdSet).thenReturn(true)
        whenever(podStateManager.uniqueId).thenReturn(123L)
        whenever(podStateManager.bluetoothAddress).thenReturn("00:11:22:33:44:55")
        // From SET_UNIQUE_ID on, the info rows also format values (firmware, durations, reservoir).
        whenever(rh.gs(any<Int>(), anyVararg<Any>())).thenReturn("value")
        whenever(rh.gs(any<TextRef>(), anyVararg<Any>())).thenReturn("value")
        whenever(ch.insulinAmountString(any())).thenReturn("50 U")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_deactivate_pod)).thenReturn("Deactivate pod")

        val state = createViewModel().uiState.value

        val deactivate = state.managementActions.first { it.label == "Deactivate pod" }
        assertThat(deactivate.visible).isTrue()
        assertThat(deactivate.enabled).isTrue()
    }

    private fun stubPodPartWayThroughActivation(podStatus: PodStatus) {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PRIME_COMPLETED)
        whenever(podStateManager.isUniqueIdSet).thenReturn(true)
        whenever(podStateManager.uniqueId).thenReturn(123L)
        whenever(podStateManager.bluetoothAddress).thenReturn("00:11:22:33:44:55")
        whenever(podStateManager.podStatus).thenReturn(podStatus)
        whenever(rh.gs(any<Int>(), anyVararg<Any>())).thenReturn("value")
        whenever(rh.gs(any<TextRef>(), anyVararg<Any>())).thenReturn("value")
        whenever(ch.insulinAmountString(any())).thenReturn("50 U")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_activate_pod)).thenReturn("Activate pod")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_deactivate_pod)).thenReturn("Deactivate pod")
    }

    // Between the two parts of the activation the user can go on or give up, so both are shown.
    @Test
    fun healthyPodPartWayThroughActivation_offersActivateAndDeactivate() {
        stubPodPartWayThroughActivation(PodStatus.CLUTCH_DRIVE_ENGAGED)

        val state = createViewModel().uiState.value

        assertThat(state.managementActions.first { it.label == "Activate pod" }.visible).isTrue()
        assertThat(state.managementActions.first { it.label == "Deactivate pod" }.visible).isTrue()
    }

    // A pod with LUMP_OF_COAL cannot finish its activation. "Activate pod" only failed again, beside "Deactivate pod".
    @Test
    fun lumpOfCoalPodPartWayThroughActivation_offersOnlyDeactivate() {
        stubPodPartWayThroughActivation(PodStatus.LUMP_OF_COAL)

        val state = createViewModel().uiState.value

        assertThat(state.managementActions.first { it.label == "Activate pod" }.visible).isFalse()
        assertThat(state.managementActions.first { it.label == "Deactivate pod" }.visible).isTrue()
    }

    // A pod can report ALARM before its fault code is read. It cannot finish its activation either.
    @Test
    fun alarmPodWithoutFaultCodePartWayThroughActivation_offersOnlyDeactivate() {
        stubPodPartWayThroughActivation(PodStatus.ALARM)

        val state = createViewModel().uiState.value

        assertThat(state.managementActions.first { it.label == "Activate pod" }.visible).isFalse()
        assertThat(state.managementActions.first { it.label == "Deactivate pod" }.visible).isTrue()
    }

    // An alarm status response with fault code 0 gives NONE. It is not a fault, so the user can go on with the activation.
    @Test
    fun faultCodeNonePartWayThroughActivation_stillOffersActivate() {
        stubPodPartWayThroughActivation(PodStatus.CLUTCH_DRIVE_ENGAGED)
        whenever(podStateManager.alarmType).thenReturn(AlarmType.NONE)

        val state = createViewModel().uiState.value

        assertThat(state.managementActions.first { it.label == "Activate pod" }.visible).isTrue()
    }

    // The fault code is a signed byte. Shown as it is, a code from 0x80 on was a negative number (-128 for 128).
    @Test
    fun faultCode_usesUnsignedValue() {
        val alarm = AlarmType.ALARM_BASAL_UNDERINFUSION
        stubPodPartWayThroughActivation(PodStatus.ALARM)
        whenever(podStateManager.alarmType).thenReturn(alarm)
        whenever(rh.gs(CoreUiStrings.errors)).thenReturn("Errors")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description, 128, alarm.toString())).thenReturn("Pod Fault: 128 $alarm")

        val row = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>().single { it.label == "Errors" }

        assertThat(row.value).isEqualTo("Pod Fault: 128 $alarm")
        assertThat(row.level).isEqualTo(StatusLevel.CRITICAL)
    }

    // An alarm status response with fault code 0 gives NONE. It is not a fault, so there is no error to show.
    @Test
    fun faultCodeNone_isNoError() {
        stubPodPartWayThroughActivation(PodStatus.CLUTCH_DRIVE_ENGAGED)
        whenever(podStateManager.alarmType).thenReturn(AlarmType.NONE)
        whenever(rh.gs(CoreUiStrings.errors)).thenReturn("Errors")

        val row = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>().single { it.label == "Errors" }

        assertThat(row.level).isEqualTo(StatusLevel.NORMAL)
    }

    // A real Dash pod with LUMP_OF_COAL stored the fault code NONE. Only "Deactivate Pod" is left for it, and the Errors row
    // must tell why.
    @Test
    fun lumpOfCoalPodWithFaultCodeNone_tellsThatTheActivationTimeIsExceeded() {
        stubPodPartWayThroughActivation(PodStatus.LUMP_OF_COAL)
        whenever(podStateManager.alarmType).thenReturn(AlarmType.NONE)
        whenever(rh.gs(CoreUiStrings.errors)).thenReturn("Errors")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_error_pod_fault_activation_time_exceeded)).thenReturn("Activation time exceeded")

        val row = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>().single { it.label == "Errors" }

        assertThat(row.value).isEqualTo("Activation time exceeded")
        assertThat(row.level).isEqualTo(StatusLevel.CRITICAL)
    }

    // A pod can report ALARM before its fault code is read. The Errors row must still tell that the pod stopped.
    @Test
    fun alarmPodWithoutFaultCode_tellsThatDeliveryStopped() {
        stubPodPartWayThroughActivation(PodStatus.ALARM)
        whenever(rh.gs(CoreUiStrings.errors)).thenReturn("Errors")
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_fault_text)).thenReturn("Insulin delivery stopped")

        val row = createViewModel().uiState.value.infoRows.filterIsInstance<PumpInfoRow>().single { it.label == "Errors" }

        assertThat(row.value).isEqualTo("Insulin delivery stopped")
        assertThat(row.level).isEqualTo(StatusLevel.CRITICAL)
    }

    @Test
    fun noPairedPod_hidesDeactivate() {
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_pod_management_button_deactivate_pod)).thenReturn("Deactivate pod")

        val state = createViewModel().uiState.value

        val deactivate = state.managementActions.first { it.label == "Deactivate pod" }
        assertThat(deactivate.visible).isFalse()
    }

    @Test
    fun poorConnectionQuality_marksBluetoothRowCritical() {
        // 50% success over >50 attempts -> connPct(50) < 70 && attempts > 50 -> CRITICAL.
        whenever(podStateManager.connectionSuccessRatio()).thenReturn(0.5f)
        whenever(podStateManager.successfulConnectionAttemptsAfterRetries).thenReturn(60)
        whenever(rh.gs(OmnipodCommonStrings.omnipod_common_overview_bluetooth_connection_quality)).thenReturn("BT quality")

        val state = createViewModel().uiState.value

        val btQualityRow = state.infoRows.filterIsInstance<PumpInfoRow>().first { it.label == "BT quality" }
        assertThat(btQualityRow.level).isEqualTo(StatusLevel.CRITICAL)
    }
}
