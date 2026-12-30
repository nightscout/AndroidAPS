package app.aaps.pump.danars.compose

import app.aaps.core.data.model.EB
import app.aaps.core.data.model.TB
import app.aaps.core.data.ue.Action
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.pump.ble.BleBonding
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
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
import app.aaps.core.ui.compose.pump.StatusBanner
import app.aaps.pump.dana.DanaLogSources
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.DanaStrings
import app.aaps.pump.dana.events.EventDanaRNewStatus
import app.aaps.pump.dana.keys.DanaStringNonKey
import app.aaps.pump.danars.DanaRSPlugin
import app.aaps.pump.danars.awaitUntil
import app.aaps.pump.danars.services.BLEComm
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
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
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.time.Duration

/**
 * Unit test for [DanaRSOverviewViewModel], the DanaRS variant of the shared Dana overview VM. It
 * extends [app.aaps.pump.dana.compose.DanaOverviewViewModel] and only overrides the variant-specific
 * hooks (BLE unpair + not-paired banner + pair/unpair management actions). The base state assembly is
 * covered in dana's DanaOverviewViewModelTest; here we drive construction through the RS subclass and
 * exercise its distinctive [DanaRSOverviewViewModel.performUnpair] BLE-bond clearing logic.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DanaRSOverviewViewModelTest {

    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var rh: TextResolver
    @Mock private lateinit var rxBus: RxBus
    @Mock private lateinit var commandQueue: CommandQueue
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var activePlugin: ActivePlugin
    @Mock private lateinit var ch: ConcentrationHelper
    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var uel: UserEntryLogger
    @Mock private lateinit var preferences: Preferences

    private val danaPump: DanaPump = mock()
    private val activePump: PumpWithConcentration = mock()
    private val danaRSPlugin: DanaRSPlugin = mock()
    private val bonding = FakeBonding()

    /** A new pump status, which makes the screen state built again. */
    private val newStatus = MutableSharedFlow<EventDanaRNewStatus>(extraBufferCapacity = 1)
    private val central: BleCentral = mock()
    private val bleComm: BLEComm = mock()

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        Dispatchers.setMain(UnconfinedTestDispatcher())

        // pumpDataFlow field-initializer combines these non-null StateFlow getters -> must be stubbed.
        whenever(danaPump.lastConnectionFlow).thenReturn(MutableStateFlow(0L))
        whenever(danaPump.reservoirRemainingUnitsFlow).thenReturn(MutableStateFlow(0.0))
        whenever(danaPump.batteryRemainingFlow).thenReturn(MutableStateFlow<Int?>(null))
        whenever(danaPump.lastBolusTimeFlow).thenReturn(MutableStateFlow<Long?>(null))
        whenever(danaPump.lastBolusAmountFlow).thenReturn(MutableStateFlow<Double?>(null))
        whenever(danaPump.temporaryBasalToString()).thenReturn("")

        // rx / persistence wiring touched at construction
        whenever(rxBus.toFlow(EventPumpStatusChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventQueueChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventDanaRNewStatus::class)).thenReturn(newStatus)
        whenever(rxBus.toFlow(EventInitializationChanged::class)).thenReturn(emptyFlow())
        whenever(persistenceLayer.observeChanges(EB::class)).thenReturn(emptyFlow())
        whenever(persistenceLayer.observeChanges(TB::class)).thenReturn(emptyFlow())

        // formatting collaborators (called during buildUiState before the isConfigured branch)
        whenever(ch.basalRateString(any(), any(), any())).thenReturn("0.00 U/h")
        whenever(ch.fromPump(any(), any())).thenReturn(0.0)
        whenever(ch.insulinAmountString(any())).thenReturn("0 U")

        whenever(activePlugin.activePump).thenReturn(activePump)
        whenever(activePump.baseBasalRate).thenReturn(PumpRate(0.0))
        whenever(central.bonding).thenReturn(bonding)

        whenever(rh.gs(CoreUiStrings.refresh)).thenReturn("Refresh")
        whenever(rh.gs(CoreUiStrings.pump_history)).thenReturn("History")
        whenever(rh.gs(CoreUiStrings.pairing)).thenReturn("Pair")
        whenever(rh.gs(CoreUiStrings.pump_unpair)).thenReturn("Unpair")
        whenever(rh.gs(CoreUiStrings.battery_label)).thenReturn("Battery")
        whenever(rh.gs(CoreUiStrings.daily_units)).thenReturn("Daily units")
        whenever(rh.gs(CoreUiStrings.max_daily_units)).thenReturn("Max daily units")
        whenever(rh.gs(CoreUiStrings.base_basal_rate_label)).thenReturn("Base basal")
        whenever(rh.gs(CoreUiStrings.tempbasal_label)).thenReturn("Temp basal")
        whenever(rh.gs(CoreUiStrings.extended_bolus_label)).thenReturn("Extended bolus")
        whenever(rh.gs(DanaStrings.basal_bolus_step)).thenReturn("Basal/bolus step")
        // texts with values: base basal with profile number, battery, steps, last connection
        whenever(rh.gs(any<TextRef>(), anyVararg())).thenReturn("formatted")
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() = DanaRSOverviewViewModel(
        aapsLogger, rh, rxBus, commandQueue, dateUtil, danaPump,
        activePlugin, ch, persistenceLayer, danaRSPlugin, uel, preferences, central, bleComm
    )

    @Test
    fun notConfigured_hasNoInfoRows_andOffersPairing() {
        whenever(activePump.isConfigured()).thenReturn(false)
        whenever(activePump.isInitialized()).thenReturn(false)

        val state = createViewModel().uiState.value

        assertThat(state.infoRows).isEmpty()
        assertThat(state.statusBanner).isNull()
        assertThat(state.primaryActions.map { it.label }).containsExactly("Refresh", "History")
        assertThat(state.managementActions.map { it.label }).containsExactly("Pair")
    }

    @Test
    fun configured_buildsInfoRows_andOffersUnpair() {
        whenever(activePump.isConfigured()).thenReturn(true)
        whenever(activePump.isInitialized()).thenReturn(true)
        whenever(danaPump.serialNumber).thenReturn("")       // empty -> serial row skipped
        whenever(danaPump.batteryRemaining).thenReturn(40)   // 27..51 -> WARNING

        val state = createViewModel().uiState.value

        assertThat(state.infoRows).isNotEmpty()
        val batteryRow = state.infoRows.filterIsInstance<PumpInfoRow>().first { it.label == "Battery" }
        assertThat(batteryRow.level).isEqualTo(StatusLevel.WARNING)
        // configured -> RS management offers Unpair, not Pair
        assertThat(state.managementActions.map { it.label }).contains("Unpair")
    }

    @Test
    fun performUnpair_clearsPairingRemovesKeysAndResetsPump() {
        // blank MAC -> no bond to remove
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn("")

        createViewModel().performUnpair()

        verify(uel).log(Action.CLEAR_PAIRING_KEYS, DanaLogSources.Dana)
        verify(danaRSPlugin).clearPairing()
        verify(preferences).remove(DanaStringNonKey.MacAddress)
        verify(preferences).remove(DanaStringNonKey.RsName)
        // A pump keeps its serial after an unpair, and so does the emulated one: it can be paired again as the same pump
        verify(preferences, never()).remove(DanaStringNonKey.EmulatorDeviceName)
        verify(bleComm).updatePairingState(any())
        assertThat(bonding.removed).isEmpty()
        verify(danaRSPlugin).changePump()
    }

    @Test
    fun performUnpair_removesTheBondOfThePump() {
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn(ADDRESS)

        createViewModel().performUnpair()

        assertThat(bonding.removed).containsExactly(DeviceId(ADDRESS))
    }

    @Test
    fun aPumpWithNoBondAsksToPairFirst() {
        configuredWithAddress()
        bonding.state = BondState.NONE
        val viewModel = createViewModel()

        onScreen(viewModel) {
            assertThat(awaitUntil { viewModel.uiState.value.statusBanner != null }).isTrue()
            assertThat(viewModel.uiState.value.statusBanner).isEqualTo(StatusBanner("Pair first", StatusLevel.CRITICAL))
        }
    }

    /** No Bluetooth, or a stored address that is none: shown as not paired, not as an error of the screen. */
    @Test
    fun aPumpThePhoneCannotUseAsksToPairFirst() {
        configuredWithAddress()
        bonding.unusable = true
        val viewModel = createViewModel()

        onScreen(viewModel) {
            assertThat(awaitUntil { viewModel.uiState.value.statusBanner != null }).isTrue()
            assertThat(viewModel.uiState.value.statusBanner).isEqualTo(StatusBanner("Pair first", StatusLevel.CRITICAL))
        }
    }

    @Test
    fun aBondedPumpHasNoBanner() = theBannerGoesWhenTheBondIs(BondState.BONDED)

    /** As before the move to the shared Bluetooth code: a bond that is being made counts. */
    @Test
    fun aPumpThatIsBondingHasNoBanner() = theBannerGoesWhenTheBondIs(BondState.BONDING)

    /** No bond first, so the banner shows. Then the bond is [state], and the next pump status builds the screen again. */
    private fun theBannerGoesWhenTheBondIs(state: BondState) {
        configuredWithAddress()
        bonding.state = BondState.NONE
        val viewModel = createViewModel()

        onScreen(viewModel) {
            assertThat(awaitUntil { viewModel.uiState.value.statusBanner != null }).isTrue()
            bonding.state = state
            newStatus.tryEmit(EventDanaRNewStatus())
            assertThat(awaitUntil { viewModel.uiState.value.statusBanner == null }).isTrue()
        }
    }

    private fun configuredWithAddress() {
        whenever(activePump.isConfigured()).thenReturn(true)
        whenever(activePump.isInitialized()).thenReturn(true)
        whenever(danaPump.serialNumber).thenReturn("")
        whenever(preferences.get(DanaStringNonKey.MacAddress)).thenReturn(ADDRESS)
        whenever(rh.gs(DanaStrings.pairfirst)).thenReturn("Pair first")
    }

    /**
     * Runs [block] while a screen collects the state: only then is the banner built (see
     * `DanaOverviewViewModel.buildInitialState`), on a thread of its own.
     */
    private fun onScreen(viewModel: DanaRSOverviewViewModel, block: () -> Unit) {
        val screen = CoroutineScope(UnconfinedTestDispatcher())
        screen.launch { viewModel.uiState.collect {} }
        try {
            block()
        } finally {
            screen.cancel()
        }
    }

    /** The phone's bonds, with the one of the pump in [state]. */
    private class FakeBonding : BleBonding {

        var state = BondState.BONDED

        /** The phone cannot use the device: the state cannot be read, as on a phone with no Bluetooth. */
        var unusable = false
        val removed = mutableListOf<DeviceId>()

        override fun bondState(device: DeviceId): Flow<BondState> =
            if (unusable) flow { throw BleException(BleFailure(BleFailure.Kind.NOT_SUPPORTED)) } else flowOf(state)

        override suspend fun createBond(device: DeviceId, timeout: Duration, pin: String?): BleResult<Unit> = BleResult.Ok(Unit)

        override suspend fun removeBond(device: DeviceId): BleResult<Unit> {
            removed += device
            state = BondState.NONE
            return BleResult.Ok(Unit)
        }
    }

    private companion object {

        const val ADDRESS = "00:11:22:33:44:55"
    }
}
