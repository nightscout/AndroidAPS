package app.aaps.pump.danars.compose

import androidx.lifecycle.viewModelScope
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleBonding
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.PairingState
import app.aaps.core.interfaces.pump.ble.PairingStep
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.ScannedDevice
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.pump.ScanProblem
import app.aaps.core.ui.compose.pump.WizardScan
import app.aaps.pump.dana.keys.DanaStringNonKey
import app.aaps.pump.danars.DanaRSPlugin
import app.aaps.pump.danars.services.BLEComm
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import org.mockito.kotlin.verifyBlocking

@OptIn(ExperimentalCoroutinesApi::class)
internal class DanaRSPairWizardViewModelTest {

    /** The phone's bonding: each read of a bond state gives the next of [states], and the last one stays. */
    private class FakeBonding : BleBonding {

        private val reads = AtomicInteger()

        var states: List<BondState> = listOf(BondState.BONDED)
            set(value) {
                field = value
                reads.set(0)
            }

        /** What the wizard asked for, in order: "remove" or "create", with the device. */
        val calls: MutableList<Pair<String, DeviceId>> = Collections.synchronizedList(mutableListOf())

        override fun bondState(device: DeviceId): Flow<BondState> = flow { emit(states[minOf(reads.getAndIncrement(), states.lastIndex)]) }

        override suspend fun createBond(device: DeviceId, timeout: Duration, pin: String?): BleResult<Unit> {
            calls += "create" to device
            return BleResult.Ok(Unit)
        }

        override suspend fun removeBond(device: DeviceId): BleResult<Unit> {
            calls += "remove" to device
            return BleResult.Ok(Unit)
        }
    }

    private val aapsLogger: AAPSLogger = mock()
    private val rh: TextResolver = mock()
    private val preferences: Preferences = mock()
    private val config: Config = mock()
    private val pumpSync: PumpSync = mock()
    private val commandQueue: CommandQueue = mock()
    private val bleComm: BLEComm = mock()
    private val danaRSPlugin: DanaRSPlugin = mock()
    private val adapterState = MutableStateFlow(AdapterState.ON)
    private val bonding = FakeBonding()

    /** What a scan finds, and how many scans started and ended. */
    private val found = MutableSharedFlow<Advertisement>(extraBufferCapacity = 8)
    private val scansStarted = AtomicInteger()
    private val scansEnded = AtomicInteger()

    private val bleCentral = object : BleCentral {
        override val adapterState: StateFlow<AdapterState> = this@DanaRSPairWizardViewModelTest.adapterState
        override val bonding: BleBonding = this@DanaRSPairWizardViewModelTest.bonding
        override fun scan(filter: ScanFilter): Flow<Advertisement> =
            found.onStart { scansStarted.incrementAndGet() }.onCompletion { scansEnded.incrementAndGet() }

        override suspend fun connect(device: DeviceId, options: ConnectOptions): BleResult<BleLink> =
            BleResult.Failed(BleFailure(BleFailure.Kind.NOT_SUPPORTED))
    }

    private fun advertisement(device: ScannedDevice) =
        Advertisement(DeviceId(device.address), device.name, device.rssi, serviceUuids = emptyList(), manufacturerData = emptyMap(), serviceData = emptyMap())

    // A real flow so the pairing state machine can be driven: it is only reachable by emitting onto pairingState
    // (see onPairingStateChanged).
    private val pairingStateFlow = MutableStateFlow(PairingState(step = PairingStep.IDLE))

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var sut: DanaRSPairWizardViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        whenever(bleComm.pairingState).thenReturn(pairingStateFlow)
        doReturn("error").whenever(rh).gs(any<TextRef>())
        // No pump paired before, as the preferences give it without a value
        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn("")
        sut = createSut(CoroutineScope(Dispatchers.Unconfined)) // runs the finish work right away
    }

    /** Every wizard a test made, so [tearDown] can stop its work. */
    private val created = mutableListOf<DanaRSPairWizardViewModel>()

    private fun createSut(appScope: CoroutineScope) =
        DanaRSPairWizardViewModel(aapsLogger, rh, bleComm, danaRSPlugin, preferences, config, pumpSync, commandQueue, appScope, bleCentral)
            .also { created += it }

    /**
     * Stops the work of every wizard before the test ends. `selectDevice` and `retry` pair on `Dispatchers.IO`, and
     * the wait for the old bond to go runs for up to 5 s of real time. Left running, it called the adapter mock after
     * the next test class had cleared all mocks (`TestBase` does that after each test). The exception then failed a
     * test of that class with `UncaughtExceptionsBeforeTest`: `DanaRSServiceIntegrationTest` on CI.
     */
    @AfterEach
    fun tearDown() {
        val jobs = created.map { it.viewModelScope.coroutineContext.job }
        jobs.forEach { it.cancel() }
        runCurrent() // the collectors on the test Main end their cancellation here
        runBlocking { withTimeout(STOP_TIMEOUT_MS) { jobs.joinAll() } }
        Dispatchers.resetMain()
    }

    /** Runs the init collectors and any tasks scheduled at the current virtual time — but not the
     *  pairing timeout's delay(), so a step assertion isn't clobbered by a fired timeout. */
    private fun runCurrent() = testDispatcher.scheduler.runCurrent()

    private val device = ScannedDevice(name = "UHH00002TI", address = "00:11:22:33:44:55")

    // ---- initial state / setters (existing coverage) ------------------------------------------

    @Test
    fun `default uiState starts on the BLE scan step`() {
        val state = sut.uiState.value
        assertThat(state.step).isEqualTo(WizardStep.BLE_SCAN)
        assertThat(state.devices).isEmpty()
        assertThat(state.password).isEmpty()
    }

    @Test
    fun `password and pin setters update the state`() {
        sut.updatePassword("1a2b")
        sut.updatePin1("0123456789ab")
        sut.updatePin2("00112233")

        val state = sut.uiState.value
        assertThat(state.password).isEqualTo("1a2b")
        assertThat(state.pin1).isEqualTo("0123456789ab")
        assertThat(state.pin2).isEqualTo("00112233")
    }

    @Test
    fun `submitPassword ignores a malformed password`() {
        sut.updatePassword("12") // too short
        sut.submitPassword()

        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.BLE_SCAN)
    }

    @Test
    fun `submitPassword with a valid 4 hex code advances to pairing progress`() {
        sut.updatePassword("1a2b")
        sut.submitPassword()

        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.PAIRING_PROGRESS)
    }

    @Test
    fun `reset returns the wizard to its initial state`() {
        sut.updatePassword("1a2b")
        sut.reset()

        val state = sut.uiState.value
        assertThat(state.step).isEqualTo(WizardStep.BLE_SCAN)
        assertThat(state.password).isEmpty()
    }

    // ---- scan / select --------------------------------------------------------------------------

    @Test
    fun `startScan clears devices and starts the scan`() {
        sut.startScan()
        runCurrent()

        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.BLE_SCAN)
        assertThat(sut.uiState.value.devices).isEmpty()
        assertThat(sut.scanState.value.scanning).isTrue()
        assertThat(scansStarted.get()).isEqualTo(1)
    }

    /** The scan ends by itself, so the step can say what it found and offer "Scan again". */
    @Test
    fun `the scan stops by itself after its time`() {
        sut.startScan()
        runCurrent()
        testDispatcher.scheduler.advanceTimeBy(WizardScan.DEFAULT_DURATION.inWholeMilliseconds + 1)
        runCurrent()

        assertThat(sut.scanState.value.scanning).isFalse()
        assertThat(sut.scanState.value.problem).isNull()
        assertThat(scansEnded.get()).isEqualTo(1)
    }

    /** With Bluetooth off nothing can be found: the step says so at once, instead of "Scanning…" for ever. */
    @Test
    fun `with Bluetooth off the scan ends at once and says why`() {
        adapterState.value = AdapterState.OFF
        sut.startScan()
        runCurrent()

        assertThat(sut.scanState.value.scanning).isFalse()
        assertThat(sut.scanState.value.problem).isEqualTo(ScanProblem.BLUETOOTH_OFF)
        assertThat(scansStarted.get()).isEqualTo(0)
    }

    @Test
    fun `selectDevice stops scanning and moves to pairing progress`() {
        sut.startScan()
        runCurrent()

        sut.selectDevice(device)
        runCurrent()

        val state = sut.uiState.value
        assertThat(state.selectedDevice).isEqualTo(device)
        assertThat(state.step).isEqualTo(WizardStep.PAIRING_PROGRESS)
        assertThat(scansEnded.get()).isEqualTo(1)
        verify(commandQueue).clear()
        verify(danaRSPlugin).mDeviceName = device.name
    }

    @Test
    fun `a scanned device with a matching serial-number name is added to the list`() {
        sut.startScan()
        runCurrent()
        found.tryEmit(advertisement(device))
        runCurrent()

        assertThat(sut.uiState.value.devices).containsExactly(device)
    }

    /** A device advertises again and again: it is listed once. */
    @Test
    fun `a device found again is listed once`() {
        sut.startScan()
        runCurrent()
        repeat(3) { found.tryEmit(advertisement(device)) }
        runCurrent()

        assertThat(sut.uiState.value.devices).containsExactly(device)
    }

    @Test
    fun `a scanned device whose name is not a Dana serial number is ignored`() {
        sut.startScan()
        runCurrent()
        found.tryEmit(advertisement(ScannedDevice(name = "SomeOtherPump", address = "AA:BB:CC:DD:EE:FF")))
        runCurrent()

        assertThat(sut.uiState.value.devices).isEmpty()
    }

    // ---- PIN submission -------------------------------------------------------------------------

    @Test
    fun `submitPin ignores malformed PIN input`() {
        sut.updatePin1("short")   // not 12 hex chars
        sut.updatePin2("00112233")
        sut.submitPin()

        // Never advances, and never reaches the checksum/finishV3Pairing path.
        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.BLE_SCAN)
        verify(bleComm, never()).finishV3Pairing()
    }

    // ---- finish / cancel / retry ----------------------------------------------------------------

    @Test
    fun `finishWizard without a selected device does nothing`() {
        sut.finishWizard()

        verify(preferences, never()).put(eq(DanaStringNonKey.MacAddress), any())
        verify(danaRSPlugin, never()).changePump(any())
    }

    @Test
    fun `finishWizard persists the pump and triggers the connection flow`() {
        sut.selectDevice(device) // sets selectedDevice

        sut.finishWizard()

        verify(preferences).put(DanaStringNonKey.MacAddress, device.address)
        verify(preferences).put(DanaStringNonKey.RsName, device.name)
        verifyBlocking(pumpSync) { connectNewPump(true) }
        verify(danaRSPlugin).changePump("")
    }

    /**
     * Registered again as any pump: PumpSync puts back what the pump still runs when its history is read. Not doing it
     * only for the same name never helped, as the unpair before a pairing removes the name.
     */
    @Test
    fun `the same pump paired again is registered again`() {
        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn(device.name)
        sut.selectDevice(device)

        sut.finishWizard()

        verify(preferences).put(DanaStringNonKey.MacAddress, device.address)
        verify(preferences).put(DanaStringNonKey.RsName, device.name)
        verifyBlocking(pumpSync) { connectNewPump(true) }
        verify(danaRSPlugin).changePump(device.name)
    }

    @Test
    fun `another pump paired in place of the old one is a new pump`() {
        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn("CFL00001TJ")
        sut.selectDevice(device)

        sut.finishWizard()

        verifyBlocking(pumpSync) { connectNewPump(true) }
        // The old pump's name, not the new one the handshake set: the plugin ends the alerts of the old pump
        verify(danaRSPlugin).changePump("CFL00001TJ")
    }

    @Test
    fun `a pump paired after an unpair is a new pump`() {
        // The unpair removes the name
        whenever(preferences.get(DanaStringNonKey.RsName)).thenReturn("")
        sut.selectDevice(device)

        sut.finishWizard()

        verifyBlocking(pumpSync) { connectNewPump(true) }
        verify(danaRSPlugin).changePump("")
    }

    @Test
    fun `finishWizard pressed again does not change the pump again`() {
        sut.selectDevice(device)

        sut.finishWizard()
        sut.finishWizard()
        sut.finishWizard()

        verify(danaRSPlugin, times(1)).changePump(any())
        verifyBlocking(pumpSync, times(1)) { connectNewPump(true) }
    }

    @Test
    fun `finishWizard does not do the pump work on the calling thread`() {
        // connectNewPump() waits for the database. On the main thread it blocked the Finish button up to an ANR.
        val appDispatcher = StandardTestDispatcher()
        val sut = createSut(CoroutineScope(appDispatcher))
        sut.selectDevice(device)

        sut.finishWizard()
        verifyBlocking(pumpSync, never()) { connectNewPump(true) }
        verify(danaRSPlugin, never()).changePump(any())

        appDispatcher.scheduler.runCurrent()
        verifyBlocking(pumpSync) { connectNewPump(true) }
        verify(danaRSPlugin).changePump(any())
    }

    @Test
    fun `finishWizard works again after the wizard is reset`() {
        sut.selectDevice(device)
        sut.finishWizard()

        sut.reset()
        sut.selectDevice(device)
        sut.finishWizard()

        verify(danaRSPlugin, times(2)).changePump(any())
    }

    @Test
    fun `cancel stops scanning and returns the pairing state to idle`() {
        sut.startScan()
        runCurrent()

        sut.cancel()
        runCurrent()

        assertThat(scansEnded.get()).isEqualTo(1)
        verify(bleComm).updatePairingState(PairingState(step = PairingStep.IDLE))
    }

    @Test
    fun `retry with a selected device reconnects`() {
        sut.selectDevice(device)

        sut.retry()

        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.PAIRING_PROGRESS)
    }

    @Test
    fun `retry without a selected device restarts scanning`() {
        sut.retry()
        runCurrent()

        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.BLE_SCAN)
        assertThat(scansStarted.get()).isAtLeast(1)
    }

    // ---- bonding (awaitBond) --------------------------------------------------------------------

    /** Puts the wizard in PAIRING_PROGRESS without starting a connection. */
    private fun enterPairingProgress() {
        sut.updatePassword("1a2b")
        sut.submitPassword()
    }

    private val deviceId = DeviceId(device.address)

    @Test
    fun `awaitBond returns at once when the device is already bonded`() = runTest(testDispatcher) {
        enterPairingProgress()

        assertThat(sut.awaitBond(device.address)).isTrue()
        assertThat(bonding.calls).isEmpty()
    }

    @Test
    fun `awaitBond starts bonding and waits until it is done`() = runTest(testDispatcher) {
        enterPairingProgress()
        bonding.states = listOf(BondState.NONE, BondState.BONDING, BondState.BONDING, BondState.BONDED)

        assertThat(sut.awaitBond(device.address)).isTrue()
        assertThat(bonding.calls).containsExactly("create" to deviceId)
    }

    @Test
    fun `awaitBond fails when bonding goes back to none`() = runTest(testDispatcher) {
        enterPairingProgress()
        bonding.states = listOf(BondState.NONE, BondState.BONDING, BondState.NONE)

        assertThat(sut.awaitBond(device.address)).isFalse()
    }

    @Test
    fun `awaitBond gives up after the timeout`() = runTest(testDispatcher) {
        enterPairingProgress()
        bonding.states = listOf(BondState.BONDING)

        assertThat(sut.awaitBond(device.address)).isFalse()
    }

    @Test
    fun `awaitBond stops when the wizard leaves pairing`() = runTest(testDispatcher) {
        enterPairingProgress()
        bonding.states = listOf(BondState.BONDING)

        val result = async { sut.awaitBond(device.address) }
        advanceTimeBy(1_000)
        sut.reset()

        assertThat(result.await()).isFalse()
    }

    // ---- a new pairing starts from a new bond ---------------------------------------------------------

    /**
     * The phone kept a bond from an earlier pairing that the pump no longer had. A connection asks for a bond only
     * when there is none, so the Dana-i dropped the link after each pump check and could never be paired.
     */
    @Test
    fun `a selected pump is paired with a new bond and not the one left from an earlier pairing`() = runTest(testDispatcher) {
        enterPairingProgress()
        // old bond, removed, none when bonding starts, the new bond
        bonding.states = listOf(BondState.BONDED, BondState.NONE, BondState.NONE, BondState.NONE, BondState.BONDED)

        sut.connectWhenBonded(device.address, "PairWizard", freshBond = true)

        assertThat(bonding.calls).containsExactly("remove" to deviceId, "create" to deviceId).inOrder()
        verify(bleComm).connect("PairWizard", device.address)
    }

    @Test
    fun `a pump the phone has no bond with is only bonded`() = runTest(testDispatcher) {
        enterPairingProgress()
        bonding.states = listOf(BondState.NONE, BondState.NONE, BondState.BONDED)

        sut.connectWhenBonded(device.address, "PairWizard", freshBond = true)

        assertThat(bonding.calls).containsExactly("create" to deviceId)
        verify(bleComm).connect("PairWizard", device.address)
    }

    /** A retry comes after the new bond was made, so it keeps it. */
    @Test
    fun `a retry keeps the bond it has`() = runTest(testDispatcher) {
        enterPairingProgress()

        sut.connectWhenBonded(device.address, "PairWizardRetry", freshBond = false)

        assertThat(bonding.calls).isEmpty()
        verify(bleComm).connect("PairWizardRetry", device.address)
    }

    @Test
    fun `a bond that cannot be removed does not stop the pairing`() = runTest(testDispatcher) {
        enterPairingProgress()
        // BONDED for ever, as a central that cannot remove a bond

        sut.connectWhenBonded(device.address, "PairWizard", freshBond = true)

        assertThat(bonding.calls).containsExactly("remove" to deviceId)
        verify(bleComm).connect("PairWizard", device.address)
    }

    @Test
    fun `selecting a pump removes its old bond`() {
        sut.selectDevice(device)

        runBlocking { withTimeout(2_000) { while (bonding.calls.none { it == "remove" to deviceId }) delay(10) } }
    }

    // ---- pairing state machine (onPairingStateChanged) ------------------------------------------

    @Test
    fun `CONNECTING moves the wizard to pairing progress`() {
        drivePairing(PairingStep.CONNECTING)
        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.PAIRING_PROGRESS)
    }

    @Test
    fun `WAITING_FOR_PASSWORD shows the password step`() {
        drivePairing(PairingStep.WAITING_FOR_PASSWORD)
        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.ENTER_PASSWORD)
    }

    @Test
    fun `WAITING_FOR_PIN shows the PIN step`() {
        drivePairing(PairingStep.WAITING_FOR_PIN)
        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.ENTER_PIN)
    }

    @Test
    fun `CONNECTED completes the wizard`() {
        drivePairing(PairingStep.CONNECTED)
        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.COMPLETE)
    }

    @Test
    fun `ERROR surfaces the error step and message`() {
        drivePairing(PairingStep.ERROR, message = "boom")
        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.ERROR)
        assertThat(sut.uiState.value.errorMessage).isEqualTo("boom")
    }

    @Test
    fun `IDLE while pairing is treated as a failure`() {
        drivePairing(PairingStep.CONNECTING)        // now in PAIRING_PROGRESS
        drivePairing(PairingStep.IDLE)              // a drop mid-pairing
        assertThat(sut.uiState.value.step).isEqualTo(WizardStep.ERROR)
    }

    /** Starts the collectors, emits [step] onto the pairing flow, and drains the current tasks. */
    private fun drivePairing(step: PairingStep, message: String? = null) {
        runCurrent()
        pairingStateFlow.value = PairingState(step = step, errorMessage = message)
        runCurrent()
    }

    private companion object {

        /** The work on `Dispatchers.IO` stops at its next wait, which is at most 0.5 s away. */
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
