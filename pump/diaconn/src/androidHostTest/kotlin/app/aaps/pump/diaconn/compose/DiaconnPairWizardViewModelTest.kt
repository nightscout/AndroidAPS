package app.aaps.pump.diaconn.compose

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleBonding
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.ScannedDevice
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.pump.ScanProblem
import app.aaps.core.ui.compose.pump.WizardScan
import app.aaps.pump.diaconn.events.EventDiaconnG8DeviceChange
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import app.aaps.pump.diaconn.service.DiaconnGatt
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import kotlin.time.Duration

/**
 * The pairing wizard of the Diaconn G8. It scans and bonds through the driver's Bluetooth central, so the emulated pump
 * is found the same way as a real one. The central itself has its own tests.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DiaconnPairWizardViewModelTest {

    /** A central that hands out what the test advertises, and keeps what was asked of it. */
    private class FakeCentral : BleCentral {

        override val adapterState = MutableStateFlow(AdapterState.ON)
        val advertisements = MutableSharedFlow<Advertisement>(extraBufferCapacity = 10)
        val filters = mutableListOf<ScanFilter>()

        /** Scans that run now. */
        var scanning = 0
        val bonds = mutableListOf<DeviceId>()

        /** What was asked of the bonding, in order. */
        val bondCalls = mutableListOf<String>()

        /** False: as a phone that refuses to remove a bond. */
        var canRemoveBond = true

        override val bonding: BleBonding = object : BleBonding {
            override fun bondState(device: DeviceId): Flow<BondState> = flowOf(if (device in bonds) BondState.BONDED else BondState.NONE)

            override suspend fun createBond(device: DeviceId, timeout: Duration, pin: String?): BleResult<Unit> {
                bondCalls += "create"
                bonds += device
                return BleResult.Ok(Unit)
            }

            override suspend fun removeBond(device: DeviceId): BleResult<Unit> {
                bondCalls += "remove"
                if (canRemoveBond) bonds -= device
                return BleResult.Ok(Unit)
            }
        }

        override fun scan(filter: ScanFilter): Flow<Advertisement> = flow {
            filters += filter
            scanning++
            try {
                advertisements.collect { emit(it) }
            } finally {
                scanning--
            }
        }

        override suspend fun connect(device: DeviceId, options: ConnectOptions): BleResult<BleLink> = error("The wizard does not connect")
    }

    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var rxBus: RxBus

    private val central = FakeCentral()
    private lateinit var dispatcher: TestDispatcher
    private lateinit var sut: DiaconnPairWizardViewModel

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        sut = DiaconnPairWizardViewModel(aapsLogger, preferences, rxBus, central)
        dispatcher.scheduler.runCurrent()
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun advertise(name: String?, address: String) {
        central.advertisements.tryEmit(Advertisement(DeviceId(address), name, rssi = -60, serviceUuids = listOf(DiaconnGatt.SERVICE), manufacturerData = emptyMap(), serviceData = emptyMap()))
        dispatcher.scheduler.runCurrent()
    }

    @Test
    fun defaultState_isBleScanWithNoDevices() {
        val state = sut.uiState.value

        assertThat(state.step).isEqualTo(DiaconnPairStep.BLE_SCAN)
        assertThat(state.devices).isEmpty()
    }

    @Test
    fun selectDevice_movesToComplete_persistsAddressAndName_bondsAndBroadcasts() {
        sut.startScan()
        dispatcher.scheduler.runCurrent()
        val device = ScannedDevice(name = "DIACONN-12345", address = "AA:BB:CC:DD:EE:FF")

        sut.selectDevice(device)
        dispatcher.scheduler.runCurrent()

        assertThat(sut.uiState.value.step).isEqualTo(DiaconnPairStep.COMPLETE)
        verify(preferences).put(DiaconnStringNonKey.Address, "AA:BB:CC:DD:EE:FF")
        verify(preferences).put(DiaconnStringNonKey.Name, "DIACONN-12345")
        assertThat(central.bonds).containsExactly(DeviceId("AA:BB:CC:DD:EE:FF"))
        assertThat(central.scanning).isEqualTo(0)
        verify(rxBus).send(any<EventDiaconnG8DeviceChange>())
    }

    /**
     * Acceptance D10: a pump that has lost its side of the bond does not answer the old one, and a connect asks for a new
     * bond only when the phone has none. The old bond goes before the pump is stored, so its status read uses the new one.
     */
    @Test
    fun anOldBondIsRemovedBeforeThePumpIsStoredAndBonded() {
        val device = ScannedDevice(name = "DIACONN-12345", address = "AA:BB:CC:DD:EE:FF")
        central.bonds += DeviceId(device.address)

        sut.selectDevice(device)
        dispatcher.scheduler.runCurrent()

        assertThat(central.bondCalls).containsExactly("remove", "create").inOrder()
        assertThat(central.bonds).containsExactly(DeviceId(device.address))
        assertThat(sut.uiState.value.step).isEqualTo(DiaconnPairStep.COMPLETE)
    }

    /** No bond to remove: the pairing bonds at once. */
    @Test
    fun withNoOldBondNothingIsRemoved() {
        sut.selectDevice(ScannedDevice(name = "DIACONN-12345", address = "AA:BB:CC:DD:EE:FF"))
        dispatcher.scheduler.runCurrent()

        assertThat(central.bondCalls).containsExactly("create")
    }

    /** A phone that keeps the old bond: the pairing goes on with it after the wait, as for Dana RS. */
    @Test
    fun aBondThatStaysEndsTheWaitAndThePairingGoesOn() {
        val device = ScannedDevice(name = "DIACONN-12345", address = "AA:BB:CC:DD:EE:FF")
        central.bonds += DeviceId(device.address)
        central.canRemoveBond = false

        sut.selectDevice(device)
        dispatcher.scheduler.runCurrent()
        assertThat(sut.uiState.value.step).isEqualTo(DiaconnPairStep.BLE_SCAN)
        verify(preferences, never()).put(DiaconnStringNonKey.Address, device.address)

        dispatcher.scheduler.advanceTimeBy(BOND_REMOVE_WAIT_MS + 1)
        dispatcher.scheduler.runCurrent()

        assertThat(sut.uiState.value.step).isEqualTo(DiaconnPairStep.COMPLETE)
        verify(preferences).put(DiaconnStringNonKey.Address, device.address)
    }

    /** Only Diaconn pumps advertise the Nordic UART service, as the version 1 scan filtered. */
    @Test
    fun theScanAsksForTheServiceOfThePump() {
        sut.startScan()
        dispatcher.scheduler.runCurrent()

        assertThat(sut.scanState.value.scanning).isTrue()
        assertThat(central.scanning).isEqualTo(1)
        assertThat(central.filters.single().services).containsExactly(DiaconnGatt.SERVICE)
    }

    // The scan ends by itself, so the step can say what it found and offer "Scan again".
    @Test
    fun theScanStopsByItselfAfterItsTime() {
        sut.startScan()
        dispatcher.scheduler.runCurrent()
        dispatcher.scheduler.advanceTimeBy(WizardScan.DEFAULT_DURATION.inWholeMilliseconds + 1)
        dispatcher.scheduler.runCurrent()

        assertThat(sut.scanState.value.scanning).isFalse()
        assertThat(central.scanning).isEqualTo(0)
    }

    // A scan that is not allowed says so at once, instead of "Scanning…" for ever.
    @Test
    fun aScanThatIsNotAllowedEndsAtOnceAndSaysWhy() {
        central.adapterState.value = AdapterState.UNAUTHORIZED
        sut.startScan()
        dispatcher.scheduler.runCurrent()

        assertThat(sut.scanState.value.scanning).isFalse()
        assertThat(sut.scanState.value.problem).isEqualTo(ScanProblem.NOT_ALLOWED)
        assertThat(central.filters).isEmpty()
    }

    // A pump seen twice in one scan is listed once.
    @Test
    fun aDeviceTheScanFindsIsListedOnce() {
        sut.startScan()
        dispatcher.scheduler.runCurrent()

        advertise("DIACONN-12345", "AA:BB:CC:DD:EE:FF")
        advertise("DIACONN-12345", "AA:BB:CC:DD:EE:FF")

        assertThat(sut.uiState.value.devices.map { it.name to it.address }).containsExactly("DIACONN-12345" to "AA:BB:CC:DD:EE:FF")
    }

    /** The version 1 scan listed only a device with a name. */
    @Test
    fun aDeviceWithNoNameIsNotListed() {
        sut.startScan()
        dispatcher.scheduler.runCurrent()

        advertise(null, "AA:BB:CC:DD:EE:FF")
        advertise("", "11:22:33:44:55:66")

        assertThat(sut.uiState.value.devices).isEmpty()
    }

    private companion object {

        /** The wait of the wizard for an old bond to go: 5 s, as for Dana RS. */
        const val BOND_REMOVE_WAIT_MS = 5_000L
    }
}
