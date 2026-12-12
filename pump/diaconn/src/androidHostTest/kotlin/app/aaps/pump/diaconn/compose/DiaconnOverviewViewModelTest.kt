package app.aaps.pump.diaconn.compose

import app.aaps.core.data.model.EB
import app.aaps.core.data.model.TB
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.pump.ble.BleBonding
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.AapsSchedulers
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventQueueChanged
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.pump.diaconn.DiaconnStrings
import app.aaps.pump.diaconn.events.EventDiaconnG8NewStatus
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import com.google.common.truth.Truth.assertThat
import io.reactivex.rxjava3.schedulers.Schedulers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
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
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Unit test for [DiaconnOverviewViewModel] state assembly. Constructs the VM directly with mocked
 * ctor deps and asserts the initial [app.aaps.core.ui.compose.pump.PumpOverviewUiState] produced by
 * buildInitialState(). The rendering itself is covered by core:ui's PumpOverviewScreenTest
 * (DiaconnOverviewScreen just delegates to PumpOverviewScreen).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DiaconnOverviewViewModelTest {

    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var rh: TextResolver
    @Mock private lateinit var rxBus: RxBus
    @Mock private lateinit var aapsSchedulers: AapsSchedulers
    @Mock private lateinit var commandQueue: CommandQueue
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var activePlugin: ActivePlugin
    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var uel: UserEntryLogger
    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var ch: ConcentrationHelper

    private val diaconnG8Pump: DiaconnG8Pump = mock()
    private val activePump: PumpWithConcentration = mock()
    private val bonding: BleBonding = mock()
    private val central: BleCentral = mock()

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        Dispatchers.setMain(UnconfinedTestDispatcher())

        // The pumpDataFlow field-initializer calls combine(...) over these non-null StateFlow getters,
        // so they must be stubbed or construction NPEs. The flows themselves are only collected on
        // subscription — uiState.value returns buildInitialState() until then.
        whenever(diaconnG8Pump.lastConnectionFlow).thenReturn(MutableStateFlow(0L))
        whenever(diaconnG8Pump.systemRemainInsulinFlow).thenReturn(MutableStateFlow(0.0))
        whenever(diaconnG8Pump.systemRemainBatteryFlow).thenReturn(MutableStateFlow<Int?>(null))
        whenever(diaconnG8Pump.lastBolusTimeFlow).thenReturn(MutableStateFlow<Long?>(null))
        whenever(diaconnG8Pump.lastBolusAmountFlow).thenReturn(MutableStateFlow<Double?>(null))

        // rx wiring touched at construction (PumpCommunicationStatus + init subscriptions)
        whenever(rxBus.toFlow(EventPumpStatusChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventQueueChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventDiaconnG8NewStatus::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventInitializationChanged::class)).thenReturn(emptyFlow())
        whenever(aapsSchedulers.io).thenReturn(Schedulers.trampoline())
        whenever(persistenceLayer.observeChanges(EB::class)).thenReturn(emptyFlow())
        whenever(persistenceLayer.observeChanges(TB::class)).thenReturn(emptyFlow())

        // formatting collaborators (called during buildUiState before the isConfigured branch)
        whenever(ch.fromPump(any(), any())).thenReturn(0.0)
        whenever(ch.basalRateString(any(), any(), any())).thenReturn("0.00 U/h")
        whenever(ch.insulinAmountString(any())).thenReturn("0 U")

        whenever(activePlugin.activePump).thenReturn(activePump)
        whenever(activePump.baseBasalRate).thenReturn(PumpRate(0.0))

        // action labels (built regardless of configured state)
        whenever(rh.gs(CoreUiStrings.refresh)).thenReturn("Refresh")
        whenever(rh.gs(CoreUiStrings.pump_history)).thenReturn("History")
        whenever(rh.gs(DiaconnStrings.diaconng8_pump_settings)).thenReturn("Settings")
        whenever(rh.gs(CoreUiStrings.pump_pair)).thenReturn("Pair")
        whenever(rh.gs(CoreUiStrings.pump_unpair)).thenReturn("Unpair")

        // info-row labels rendered in the configured state (unstubbed -> null label -> NPE)
        whenever(rh.gs(CoreUiStrings.serial_number)).thenReturn("Serial number")
        whenever(rh.gs(CoreUiStrings.battery_label)).thenReturn("Battery")
        whenever(rh.gs(CoreUiStrings.daily_units)).thenReturn("Daily units")
        whenever(rh.gs(CoreUiStrings.max_daily_units)).thenReturn("Max daily units")
        whenever(rh.gs(CoreUiStrings.base_basal_rate_label)).thenReturn("Base basal")
        whenever(rh.gs(CoreUiStrings.tempbasal_label)).thenReturn("Temp basal")
        whenever(rh.gs(CoreUiStrings.extended_bolus_label)).thenReturn("Extended bolus")
        whenever(rh.gs(CoreUiStrings.reservoir_label)).thenReturn("Reservoir")
        whenever(rh.gs(CoreUiStrings.firmware)).thenReturn("Firmware")
        whenever(rh.gs(DiaconnStrings.basal_step)).thenReturn("Basal step")
        whenever(rh.gs(DiaconnStrings.bolus_step)).thenReturn("Bolus step")
        whenever(rh.gs(DiaconnStrings.diaconn_g8_pump)).thenReturn("Diaconn G8")
        // texts with values: battery, last connection, steps, firmware
        whenever(rh.gs(any<TextRef>(), anyVararg())).thenReturn("formatted")
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() = DiaconnOverviewViewModel(
        aapsLogger, rh, rxBus, commandQueue, dateUtil, diaconnG8Pump,
        activePlugin, persistenceLayer, uel, preferences, ch, central
    )

    @Test
    fun notConfigured_hasNoInfoRows_andOffersPairing() {
        whenever(activePump.isConfigured()).thenReturn(false)
        whenever(activePump.isInitialized()).thenReturn(false)

        val state = createViewModel().uiState.value

        assertThat(state.infoRows).isEmpty()
        assertThat(state.statusBanner).isNull()
        assertThat(state.primaryActions.map { it.label }).containsExactly("Refresh", "History").inOrder()
        // management offers pump settings + Pair when not configured
        assertThat(state.managementActions.map { it.label }).containsExactly("Settings", "Pair").inOrder()
    }

    @Test
    fun configured_buildsInfoRows_andBatteryWarnLevel() {
        whenever(activePump.isConfigured()).thenReturn(true)
        whenever(activePump.isInitialized()).thenReturn(true)
        whenever(diaconnG8Pump.systemRemainBattery).thenReturn(40)   // 27..51 -> WARNING

        val state = createViewModel().uiState.value

        assertThat(state.infoRows).isNotEmpty()
        val batteryRow = state.infoRows.filterIsInstance<PumpInfoRow>().first { it.label == "Battery" }
        assertThat(batteryRow.level).isEqualTo(StatusLevel.WARNING)
        // configured -> management offers Unpair, not Pair
        assertThat(state.managementActions.map { it.label }).contains("Unpair")
    }

    // A paired pump whose first status read failed (a real G8 with its clock at 00:70): Refresh is the way to try again.
    // History and the pump settings need a pump that is ready.
    @Test
    fun pairedButNotReady_offersRefreshOnly() {
        whenever(activePump.isConfigured()).thenReturn(true)
        whenever(activePump.isInitialized()).thenReturn(false)

        val state = createViewModel().uiState.value

        assertThat(state.primaryActions.filter { it.visible }.map { it.label }).containsExactly("Refresh")
        assertThat(state.managementActions.filter { it.visible }.map { it.label }).containsExactly("Unpair")
    }

    @Test
    fun notPaired_offersNoRefresh() {
        whenever(activePump.isConfigured()).thenReturn(false)
        whenever(activePump.isInitialized()).thenReturn(false)

        val state = createViewModel().uiState.value

        assertThat(state.primaryActions.filter { it.visible }).isEmpty()
    }

    /** Acceptance D10: a pump that has lost its side of the bond does not answer the old one. */
    @Test
    fun anUnpairRemovesThePhonesBond() = runTest {
        whenever(preferences.get(DiaconnStringNonKey.Address)).thenReturn(ADDRESS)
        whenever(central.bonding).thenReturn(bonding)
        whenever(bonding.removeBond(DeviceId(ADDRESS))).thenReturn(BleResult.Ok(Unit))

        createViewModel().performUnpair()

        verify(bonding).removeBond(DeviceId(ADDRESS))
        verify(preferences).remove(DiaconnStringNonKey.Address)
    }

    /** iOS has no app bonding: the system keeps the bond until the user forgets the pump in its settings. */
    @Test
    fun withNoAppBondingTheUserIsToldToForgetThePump() = runTest {
        whenever(preferences.get(DiaconnStringNonKey.Address)).thenReturn(ADDRESS)
        whenever(central.bonding).thenReturn(null)
        val viewModel = createViewModel()
        val events = mutableListOf<DiaconnOverviewEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.toList(events) }

        viewModel.performUnpair()

        assertThat(events).containsExactly(DiaconnOverviewEvent.ForgetInBluetoothSettings)
    }

    @Test
    fun withAppBondingNoHintIsShown() = runTest {
        whenever(preferences.get(DiaconnStringNonKey.Address)).thenReturn(ADDRESS)
        whenever(central.bonding).thenReturn(bonding)
        whenever(bonding.removeBond(DeviceId(ADDRESS))).thenReturn(BleResult.Ok(Unit))
        val viewModel = createViewModel()
        val events = mutableListOf<DiaconnOverviewEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.toList(events) }

        viewModel.performUnpair()

        assertThat(events).isEmpty()
    }

    private companion object {

        const val ADDRESS = "AA:BB:CC:DD:EE:FF"
    }
}
