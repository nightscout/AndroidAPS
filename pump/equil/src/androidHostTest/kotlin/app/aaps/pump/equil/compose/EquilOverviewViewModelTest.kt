package app.aaps.pump.equil.compose

import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventQueueChanged
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.pump.equil.EquilPumpPlugin
import app.aaps.pump.equil.EquilStrings
import app.aaps.pump.equil.data.RunMode
import app.aaps.pump.equil.events.EventEquilDataChanged
import app.aaps.pump.equil.events.EventEquilModeChanged
import app.aaps.pump.equil.manager.EquilManager
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Unit test for the shared Equil overview state logic. [EquilOverviewViewModel] extends
 * androidx.lifecycle.ViewModel and uses viewModelScope, and assembles a PumpOverviewUiState via
 * buildUiState() (evaluated eagerly as the stateIn initial value at construction). This covers the
 * not-paired (empty) state and a configured/paired state exercising the info-row + status-banner
 * level logic. Rendering itself is covered by core:ui's PumpOverviewScreenTest.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class EquilOverviewViewModelTest {

    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var ch: ConcentrationHelper
    @Mock private lateinit var commandQueue: CommandQueue
    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var rxBus: RxBus

    private val equilPumpPlugin: EquilPumpPlugin = mock()
    private val equilManager: EquilManager = mock()

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        Dispatchers.setMain(UnconfinedTestDispatcher())

        // init { } subscribes to these via launchIn(viewModelScope), and PumpCommunicationStatus
        // subscribes to the two core events at construction. Unstubbed -> construction NPEs.
        whenever(rxBus.toFlow(EventEquilDataChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventEquilModeChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventPumpStatusChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventQueueChanged::class)).thenReturn(emptyFlow())

        // formatting collaborators used by buildPairedInfoRows / buildStatusBanner
        whenever(ch.insulinAmountString(any())).thenReturn("0 U")
        whenever(ch.basalRateString(any(), any(), any())).thenReturn("0.00 U/h")
        whenever(dateUtil.dateAndTimeAndSecondsString(any())).thenReturn("time")
        whenever(equilPumpPlugin.baseBasalRate).thenReturn(PumpRate(0.0))
        whenever(equilManager.isActivationCompleted()).thenReturn(true)

        // Every info-row / action label the VM builds. Unstubbed rh.gs -> null -> non-null String NPE.
        doReturn("Pair").whenever(rh).gs(EquilStrings.equil_pair)
        doReturn("Dressing").whenever(rh).gs(EquilStrings.equil_dressing)
        doReturn("Unbind").whenever(rh).gs(EquilStrings.equil_unbind)
        doReturn("History").whenever(rh).gs(CoreUiStrings.history)
        doReturn("Serial").whenever(rh).gs(EquilStrings.equil_serialnumber)
        doReturn("Firmware").whenever(rh).gs(EquilStrings.equil_firmware_version)
        doReturn("Mode").whenever(rh).gs(EquilStrings.equil_mode)
        doReturn("Running").whenever(rh).gs(EquilStrings.equil_mode_running)
        doReturn("Suspended").whenever(rh).gs(EquilStrings.equil_mode_suspended)
        doReturn("Stopped").whenever(rh).gs(EquilStrings.equil_mode_stopped)
        doReturn("Init error").whenever(rh).gs(EquilStrings.equil_init_insulin_error)
        doReturn("Reservoir").whenever(rh).gs(EquilStrings.equil_insulin_reservoir)
        doReturn("Basal speed").whenever(rh).gs(EquilStrings.equil_basal_speed)
        doReturn("Total delivered").whenever(rh).gs(EquilStrings.equil_total_delivered)
        doReturn("Resume").whenever(rh).gs(EquilStrings.equil_common_overview_button_resume_delivery)
        doReturn("Suspend").whenever(rh).gs(EquilStrings.equil_common_overview_button_suspend_delivery)
        doReturn("Last connection").whenever(rh).gs(CoreUiStrings.last_connection_label)
        doReturn("Battery").whenever(rh).gs(CoreUiStrings.battery_label)
        doReturn("Refresh").whenever(rh).gs(CoreUiStrings.refresh)
        doReturn("User request").whenever(rh).gs(CoreUiStrings.user_request)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() = EquilOverviewViewModel(
        rh, aapsLogger, dateUtil, ch, equilPumpPlugin, equilManager,
        commandQueue, preferences, rxBus
    )

    @Test
    fun nullEquilState_isNotPaired_offersOnlyPair() {
        whenever(equilManager.equilState).thenReturn(null)

        val state = createViewModel().uiState.value

        assertThat(state.infoRows).isEmpty()
        assertThat(state.statusBanner).isNull()
        assertThat(state.queueStatus).isNull()
        assertThat(state.primaryActions).isEmpty()
        assertThat(state.managementActions.map { it.label }).containsExactly("Pair")
    }

    @Test
    fun stateWithoutSerialNumber_isNotPaired() {
        whenever(equilManager.equilState).thenReturn(EquilManager.EquilState().apply { serialNumber = ""; runMode = RunMode.RUN })

        val state = createViewModel().uiState.value

        assertThat(state.infoRows).isEmpty()
        assertThat(state.managementActions.map { it.label }).containsExactly("Pair")
    }

    @Test
    fun pairedWithoutRunMode_offersOnlyRefresh() {
        // Activation is mocked as completed, so only Refresh is offered (no run mode to suspend or resume).
        whenever(equilManager.equilState).thenReturn(EquilManager.EquilState().apply { serialNumber = "SN123" })

        val state = createViewModel().uiState.value

        assertThat(state.primaryActions.map { it.label }).containsExactly("Refresh")
        assertThat(state.managementActions.map { it.label }).containsExactly("Dressing", "History", "Unbind")
    }

    @Test
    fun paired_suspended_buildsInfoRows_andWarningLevels() {
        val equilState = EquilManager.EquilState().apply {
            serialNumber = "SN123"
            firmwareVersion = "1.0"
            runMode = RunMode.SUSPEND
            lastDataTime = 0L
            battery = 40
            currentInsulin = 0
            startInsulin = -1        // -1 -> total delivered "-" (skips a ch call)
            tempBasal = null         // skips temp-basal row (isTempBasalRunning not called)
            bolusRecord = null       // skips last-bolus row
        }
        whenever(equilManager.equilState).thenReturn(equilState)

        val state = createViewModel().uiState.value

        assertThat(state.infoRows).isNotEmpty()
        val modeRow = state.infoRows.filterIsInstance<PumpInfoRow>().first { it.label == "Mode" }
        assertThat(modeRow.value).isEqualTo("Suspended")
        assertThat(modeRow.level).isEqualTo(StatusLevel.WARNING)

        // paired + suspended -> WARNING status banner
        assertThat(state.statusBanner?.text).isEqualTo("Suspended")
        assertThat(state.statusBanner?.level).isEqualTo(StatusLevel.WARNING)

        // paired -> management offers Dressing / History / Unbind (not Pair)
        assertThat(state.managementActions.map { it.label }).containsExactly("Dressing", "History", "Unbind")
        // suspended -> primary actions offer Refresh and Resume
        assertThat(state.primaryActions.map { it.label }).containsExactly("Refresh", "Resume").inOrder()
    }

    @Test
    fun refresh_readsPumpStatus() = runTest {
        whenever(equilManager.equilState).thenReturn(EquilManager.EquilState().apply { serialNumber = "SN123"; runMode = RunMode.RUN })
        val refresh = createViewModel().uiState.value.primaryActions.first { it.label == "Refresh" }

        refresh.onClick()

        // A pump alarm is then read from the history now, not at the next loop run.
        verify(commandQueue).readStatus("User request")
    }
}
