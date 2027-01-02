package app.aaps.pump.tandem.mobi.ui.wizard

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModelStore
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.common.comm.maint.TandemPairingManager
import app.aaps.pump.tandem.common.comm.maint.TandemPumpRemoval
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.events.EventTandemPairingStatus
import app.aaps.pump.tandem.common.events.PairingError
import app.aaps.pump.tandem.common.events.TandemPairingStatus
import app.aaps.pump.tandem.common.keys.TandemIntPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.util.PumpX2L
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.MockedConstruction
import org.mockito.Mockito
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness

/**
 * Tests for [TandemMobiConnectionWizardViewModel].
 *
 * `Dispatchers.Main` is an [UnconfinedTestDispatcher], so `viewModelScope` and the private main
 * scope run on the test scheduler. Delays (scan timeout 15 s, pairing timeout 30 s) are virtual
 * and we move time with `advanceTimeBy`.
 *
 * The Android BLE builders return null from every setter in a plain JVM test. While a scan starts we
 * replace them with mocks that return themselves (see [withBleBuilders]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TandemMobiConnectionWizardViewModelTest {

    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var tandemPumpUtil: TandemPumpUtil
    @Mock lateinit var resourceHelper: ResourceHelper
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var pumpX2L: PumpX2L
    @Mock lateinit var tandemPumpRemoval: TandemPumpRemoval
    @Mock lateinit var context: Context
    @Mock lateinit var pairingManager: TandemPairingManager
    @Mock lateinit var bluetoothAdapter: BluetoothAdapter
    @Mock lateinit var scanner: BluetoothLeScanner

    private val aapsLogger = AAPSLoggerTest()
    private val testDispatcher = UnconfinedTestDispatcher()
    private val pairingEvents = MutableSharedFlow<EventTandemPairingStatus>(extraBufferCapacity = 16)
    private lateinit var tandemPumpStatus: TandemPumpStatus
    private lateinit var sut: TandemMobiConnectionWizardViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        whenever(rxBus.toFlow(EventTandemPairingStatus::class)).thenReturn(pairingEvents)
        whenever(bluetoothAdapter.bluetoothLeScanner).thenReturn(scanner)
        whenever(tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.PumpPairStatus, -1)).thenReturn(-1)
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpAddress, "")).thenReturn("")
        tandemPumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)

        sut = TandemMobiConnectionWizardViewModel(
            aapsLogger = aapsLogger,
            rxBus = rxBus,
            preferences = preferences,
            tandemPumpUtil = tandemPumpUtil,
            resourceHelper = resourceHelper,
            tandemPumpStatus = tandemPumpStatus,
            pumpSync = pumpSync,
            pumpX2L = pumpX2L,
            tandemPumpRemoval = tandemPumpRemoval,
            context = context,
            appScope = CoroutineScope(testDispatcher)
        )
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** Runs [block] while the BLE filter and settings builders are mocks that return themselves. */
    private fun withBleBuilders(block: () -> Unit) {
        val selfSettings = Mockito.withSettings().defaultAnswer(Mockito.RETURNS_SELF)
        val filterBuilders: MockedConstruction<ScanFilter.Builder> =
            Mockito.mockConstruction(ScanFilter.Builder::class.java, selfSettings)
        val settingsBuilders: MockedConstruction<ScanSettings.Builder> =
            Mockito.mockConstruction(ScanSettings.Builder::class.java, Mockito.withSettings().defaultAnswer(Mockito.RETURNS_SELF))
        try {
            block()
        } finally {
            filterBuilders.close()
            settingsBuilders.close()
        }
    }

    private fun scanResult(address: String, name: String?, rssi: Int): ScanResult {
        val device = mock<BluetoothDevice>()
        whenever(device.address).thenReturn(address)
        whenever(device.name).thenReturn(name)
        val result = mock<ScanResult>()
        whenever(result.device).thenReturn(device)
        whenever(result.rssi).thenReturn(rssi)
        return result
    }

    private fun startScanAndCaptureCallback(): ScanCallback {
        sut.initializeBLEScanner(bluetoothAdapter)
        withBleBuilders { sut.startDeviceScan() }
        val captor = argumentCaptor<ScanCallback>()
        verify(scanner).startScan(anyOrNull<List<ScanFilter>>(), anyOrNull(), captor.capture())
        return captor.firstValue
    }

    // Simple state changes

    @Test
    fun `initial state is empty`() {
        assertThat(sut.state.value).isEqualTo(TandemMobiWizardState())
    }

    @Test
    fun `PIN keeps only digits and at most 6 of them`() {
        sut.onPINChanged("12a3-4 5678")
        assertThat(sut.state.value.enteredPIN).isEqualTo("123456")

        sut.onPINChanged("")
        assertThat(sut.state.value.enteredPIN).isEmpty()
    }

    @Test
    fun `bluetooth permission granted is stored`() {
        sut.onBluetoothPermissionsGranted()
        assertThat(sut.state.value.hasBluetoothPermission).isTrue()
    }

    @Test
    fun `checkBluetoothEnabled reads the adapter`() {
        assertThat(sut.checkBluetoothEnabled(null)).isFalse()
        assertThat(sut.state.value.isBluetoothEnabled).isFalse()

        whenever(bluetoothAdapter.isEnabled).thenReturn(true)
        assertThat(sut.checkBluetoothEnabled(bluetoothAdapter)).isTrue()
        assertThat(sut.state.value.isBluetoothEnabled).isTrue()

        whenever(bluetoothAdapter.isEnabled).thenReturn(false)
        assertThat(sut.checkBluetoothEnabled(bluetoothAdapter)).isFalse()
        assertThat(sut.state.value.isBluetoothEnabled).isFalse()
    }

    @Test
    fun `BLE permission denied stops scanning and shows an error`() {
        sut.onBlePermissionDenied()

        assertThat(sut.state.value.isScanning).isFalse()
        assertThat(sut.state.value.scanError).contains("Bluetooth permissions are required")
    }

    @Test
    fun `selecting a device saves it in preferences and state`() {
        val device = ScannedDevice(address = "AA:BB", name = "Mobi 123", rssi = -50, device = mock())

        sut.onDeviceSelectedFromList(device)

        verify(preferences).put(TandemStringPreferenceKey.PumpAddress, "AA:BB")
        verify(preferences).put(TandemStringPreferenceKey.PumpName, "Mobi 123")
        assertThat(sut.state.value.deviceAddress).isEqualTo("AA:BB")
        assertThat(sut.state.value.deviceName).isEqualTo("Mobi 123")
    }

    @Test
    fun `edit PIN clears the pairing error`() {
        pairingEvents.tryEmit(EventTandemPairingStatus.PairingFailed(PairingError.IncorrectPIN))
        assertThat(sut.state.value.pairingError).isEqualTo(PairingError.IncorrectPIN)

        sut.onEditPIN()

        assertThat(sut.state.value.pairingError).isNull()
    }

    @Test
    fun `cancel and rescan clears PIN, device and error`() {
        sut.setPairingManager(pairingManager)
        sut.onPINChanged("123456")
        sut.onDeviceSelectedFromList(ScannedDevice("AA:BB", "Mobi", -40, mock()))
        pairingEvents.tryEmit(EventTandemPairingStatus.PairingFailed(PairingError.BluetoothError))

        sut.onCancelAndRescan()

        verify(pairingManager).clearPairingData()
        val state = sut.state.value
        assertThat(state.enteredPIN).isEmpty()
        assertThat(state.deviceAddress).isEmpty()
        assertThat(state.deviceName).isEmpty()
        assertThat(state.pairingError).isNull()
    }

    // Existing pump

    @Test
    fun `existing pairing needs status 100 and a serial`() {
        whenever(tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.PumpPairStatus, -1)).thenReturn(100)
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpSerial, "")).thenReturn("1234")
        assertThat(sut.hasExistingPairing()).isTrue()

        whenever(tandemPumpUtil.getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpSerial, "")).thenReturn("")
        assertThat(sut.hasExistingPairing()).isFalse()

        whenever(tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.PumpPairStatus, -1)).thenReturn(80)
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpSerial, "")).thenReturn("1234")
        assertThat(sut.hasExistingPairing()).isFalse()
    }

    @Test
    fun `existing pump info is read from preferences and put in state`() {
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpName, "Unknown")).thenReturn("Mobi")
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpSerial, "Unknown")).thenReturn("1234")
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpAddress, "Unknown")).thenReturn("AA:BB")

        assertThat(sut.getExistingPumpInfo()).isEqualTo(Triple("Mobi", "1234", "AA:BB"))

        sut.loadExistingPumpInfo()
        assertThat(sut.state.value.existingPumpName).isEqualTo("Mobi")
        assertThat(sut.state.value.existingPumpSerial).isEqualTo("1234")
        assertThat(sut.state.value.existingPumpAddress).isEqualTo("AA:BB")
    }

    @Test
    fun `confirm remove existing pump resets the state`() {
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpName, "Unknown")).thenReturn("Mobi")
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpSerial, "Unknown")).thenReturn("1234")
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpAddress, "Unknown")).thenReturn("AA:BB")
        sut.onPINChanged("123456")
        sut.loadExistingPumpInfo()

        sut.onConfirmRemoveExistingPump()

        assertThat(sut.state.value).isEqualTo(TandemMobiWizardState(isRePairing = false))
    }

    @Test
    fun `cancel remove existing pump keeps the state`() {
        sut.onPINChanged("123456")
        val before = sut.state.value

        sut.onCancelRemoveExistingPump()

        assertThat(sut.state.value).isEqualTo(before)
    }

    @Test
    fun `tear down passes the callback to pump removal`() {
        val onDone: () -> Unit = {}

        sut.tearDownExistingPump(onDone)

        verify(tandemPumpRemoval).removePump(onDone)
    }

    // Pairing manager

    @Test
    fun `createPairingManager with empty address returns the current manager`() {
        assertThat(sut.createPairingManager("")).isNull()

        sut.setPairingManager(pairingManager)
        assertThat(sut.createPairingManager("")).isSameInstanceAs(pairingManager)
    }

    @Test
    fun `createPairingManager keeps the manager for the same address`() {
        whenever(pairingManager.btAddress).thenReturn("AA:BB")
        sut.setPairingManager(pairingManager)

        assertThat(sut.createPairingManager("AA:BB")).isSameInstanceAs(pairingManager)
        verify(pairingManager, never()).shutdownPairingManager()
    }

    @Test
    fun `createPairingManager for a new address stops the old manager and makes a new one`() {
        whenever(pairingManager.btAddress).thenReturn("AA:BB")
        // pumpX2 reads the pairing code from shared preferences when it makes a pump object.
        whenever(context.getSharedPreferences(any(), any())).thenReturn(mock<SharedPreferences>())
        sut.setPairingManager(pairingManager)
        sut.needsPairingReset = true

        val created = sut.createPairingManager("CC:DD")

        verify(pairingManager).shutdownPairingManager()
        assertThat(created).isNotNull()
        assertThat(created).isNotSameInstanceAs(pairingManager)
        assertThat(created!!.btAddress).isEqualTo("CC:DD")
        assertThat(sut.needsPairingReset).isFalse()
        // The new manager is now the current one.
        assertThat(sut.createPairingManager("")).isSameInstanceAs(created)
    }

    // Pairing events

    @Test
    fun `pairing events update progress and pump status`() {
        pairingEvents.tryEmit(EventTandemPairingStatus.PairingStarted)
        assertThat(sut.state.value.pairingStatus).isEqualTo(0)
        assertThat(tandemPumpStatus.lastPairingStatus).isEqualTo(TandemPairingStatus.PairingInProgress)

        pairingEvents.tryEmit(EventTandemPairingStatus.WaitingForCode)
        assertThat(sut.state.value.pairingStatus).isEqualTo(40)

        pairingEvents.tryEmit(EventTandemPairingStatus.PairingInProgress(60, "Authenticating"))
        assertThat(sut.state.value.pairingStatus).isEqualTo(80)
        assertThat(sut.state.value.pairingLabel).isEqualTo("Authenticating")

        pairingEvents.tryEmit(EventTandemPairingStatus.PairingSuccess("1234", "Mobi", TandemPumpApiVersion.VERSION_3_5_MOBI))
        val state = sut.state.value
        assertThat(state.pairingStatus).isEqualTo(100)
        assertThat(state.pairedPumpSerial).isEqualTo("1234")
        assertThat(state.pairedPumpName).isEqualTo("Mobi")
        assertThat(state.pairedPumpApiVersion).isEqualTo(TandemPumpApiVersion.VERSION_3_5_MOBI)
        assertThat(tandemPumpStatus.lastPairingStatus).isEqualTo(TandemPairingStatus.PairingSuccess)
    }

    @Test
    fun `pairing failed stores the error and counts the retry`() {
        pairingEvents.tryEmit(EventTandemPairingStatus.PairingFailed(PairingError.IncorrectPIN))
        assertThat(sut.state.value.pairingError).isEqualTo(PairingError.IncorrectPIN)
        assertThat(sut.state.value.retryCount).isEqualTo(1)
        assertThat(tandemPumpStatus.lastPairingStatus).isEqualTo(TandemPairingStatus.PairingFailed)

        pairingEvents.tryEmit(EventTandemPairingStatus.PairingFailed(PairingError.ConnectionTimeout))
        assertThat(sut.state.value.pairingError).isEqualTo(PairingError.ConnectionTimeout)
        assertThat(sut.state.value.retryCount).isEqualTo(2)
    }

    // Pairing with code

    @Test
    fun `a PIN that is not 6 digits does not start pairing`() = runTest(testDispatcher) {
        sut.setPairingManager(pairingManager)

        sut.startPairingWithCode("12345")

        verify(pairingManager, never()).startPairingWithCode(any())
        assertThat(sut.state.value.pairingError).isNull()
    }

    @Test
    fun `pairing without a pairing manager gives an unknown error`() = runTest(testDispatcher) {
        sut.startPairingWithCode("123456")
        runCurrent()

        assertThat(sut.state.value.pairingError).isEqualTo(PairingError.UnknownError)
    }

    @Test
    fun `pairing reads the pair status until it is 100`() = runTest(testDispatcher) {
        sut.setPairingManager(pairingManager)
        whenever(tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.PumpPairStatus, -1))
            .thenReturn(20, 50, 100)

        sut.startPairingWithCode("123456")
        verify(pairingManager).startPairingWithCode("123456")

        advanceTimeBy(1_001)
        assertThat(sut.state.value.pairingStatus).isEqualTo(20)
        advanceTimeBy(1_000)
        assertThat(sut.state.value.pairingStatus).isEqualTo(50)
        advanceTimeBy(1_000)
        assertThat(sut.state.value.pairingStatus).isEqualTo(100)

        // The loop has stopped: more time does not read the status again.
        advanceTimeBy(40_000)
        verify(tandemPumpUtil, times(3)).getIntPreferenceOrDefault(TandemIntPreferenceKey.PumpPairStatus, -1)
        assertThat(sut.state.value.pairingError).isNull()
    }

    @Test
    fun `pairing that does not finish in 30 seconds gives a timeout error`() = runTest(testDispatcher) {
        sut.setPairingManager(pairingManager)
        whenever(tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.PumpPairStatus, -1)).thenReturn(50)

        sut.startPairingWithCode("123456")

        advanceTimeBy(29_500)
        assertThat(sut.state.value.pairingError).isNull()

        advanceTimeBy(1_000)
        assertThat(sut.state.value.pairingError).isEqualTo(PairingError.ConnectionTimeout)
        assertThat(sut.state.value.pairingStatus).isEqualTo(50)
    }

    @Test
    fun `a pairing error event stops the timeout loop`() = runTest(testDispatcher) {
        sut.setPairingManager(pairingManager)
        whenever(tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.PumpPairStatus, -1)).thenReturn(50)
        sut.startPairingWithCode("123456")
        advanceTimeBy(2_500)

        pairingEvents.tryEmit(EventTandemPairingStatus.PairingFailed(PairingError.IncorrectPIN))
        advanceTimeBy(40_000)

        // The error from the event stays. It is not changed to a timeout.
        assertThat(sut.state.value.pairingError).isEqualTo(PairingError.IncorrectPIN)
        verify(tandemPumpUtil, times(3)).getIntPreferenceOrDefault(TandemIntPreferenceKey.PumpPairStatus, -1)
    }

    @Test
    fun `retry clears pairing data and the error and pairs again with the same PIN`() = runTest(testDispatcher) {
        sut.setPairingManager(pairingManager)
        whenever(tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.PumpPairStatus, -1)).thenReturn(100)
        sut.onPINChanged("654321")
        pairingEvents.tryEmit(EventTandemPairingStatus.PairingFailed(PairingError.IncorrectPIN))

        sut.onRetryPairing()
        advanceTimeBy(1_001)

        verify(pairingManager).clearPairingData()
        verify(pairingManager).startPairingWithCode("654321")
        assertThat(sut.state.value.pairingError).isNull()
        assertThat(sut.state.value.pairingStatus).isEqualTo(100)
    }

    // BLE scan

    @Test
    fun `scan without a scanner shows a bluetooth error`() {
        sut.initializeBLEScanner(null)

        withBleBuilders { sut.startDeviceScan() }

        assertThat(sut.state.value.isScanning).isFalse()
        assertThat(sut.state.value.scanError).contains("Bluetooth is unavailable")
    }

    @Test
    fun `scan without permission shows a permission error`() {
        doThrow(SecurityException("no permission")).whenever(scanner)
            .startScan(anyOrNull<List<ScanFilter>>(), anyOrNull(), any<ScanCallback>())
        sut.initializeBLEScanner(bluetoothAdapter)

        withBleBuilders { sut.startDeviceScan() }

        assertThat(sut.state.value.isScanning).isFalse()
        assertThat(sut.state.value.scanError).contains("Missing BLUETOOTH_SCAN permission")
    }

    @Test
    fun `scan results are listed by signal, strongest first`() {
        whenever(tandemPumpUtil.getStringPreferenceOrDefault(TandemStringPreferenceKey.PumpAddress, "")).thenReturn("BB")

        val callback = startScanAndCaptureCallback()
        assertThat(sut.state.value.isScanning).isTrue()
        assertThat(sut.state.value.scanError).isNull()

        callback.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, scanResult("AA", "Mobi A", -80))
        callback.onBatchScanResults(listOf(scanResult("BB", null, -40), scanResult("CC", "Mobi C", -60)))
        // The same address again only updates the entry.
        callback.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, scanResult("AA", "Mobi A", -50))

        val devices = sut.state.value.scannedDevices
        assertThat(devices.map { it.address }).containsExactly("BB", "AA", "CC").inOrder()
        assertThat(devices[0].name).isEqualTo("Tandem (?)")
        assertThat(devices[0].isCurrentlySelected).isTrue()
        assertThat(devices[1].rssi).isEqualTo(-50)
        assertThat(devices[1].isCurrentlySelected).isFalse()
    }

    @Test
    fun `a new scan clears the old results`() {
        val callback = startScanAndCaptureCallback()
        callback.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, scanResult("AA", "Mobi A", -80))
        assertThat(sut.state.value.scannedDevices).hasSize(1)

        withBleBuilders { sut.startDeviceScan() }

        assertThat(sut.state.value.scannedDevices).isEmpty()
        assertThat(sut.state.value.isScanning).isTrue()
    }

    @Test
    fun `scan failure shows the error code`() {
        val callback = startScanAndCaptureCallback()

        callback.onScanFailed(ScanCallback.SCAN_FAILED_INTERNAL_ERROR)

        assertThat(sut.state.value.isScanning).isFalse()
        assertThat(sut.state.value.scanError).isEqualTo("Scan failed: ${ScanCallback.SCAN_FAILED_INTERNAL_ERROR}")
    }

    @Test
    fun `scan stops by itself after 15 seconds`() = runTest(testDispatcher) {
        val callback = startScanAndCaptureCallback()

        advanceTimeBy(14_000)
        assertThat(sut.state.value.isScanning).isTrue()
        verify(scanner, never()).stopScan(any<ScanCallback>())

        advanceTimeBy(1_500)
        assertThat(sut.state.value.isScanning).isFalse()
        verify(scanner).stopScan(callback)
    }

    @Test
    fun `scan timeout does nothing when the scan was already stopped`() = runTest(testDispatcher) {
        val callback = startScanAndCaptureCallback()
        sut.stopDeviceScan()
        verify(scanner, times(1)).stopScan(callback)

        advanceTimeBy(16_000)

        verify(scanner, times(1)).stopScan(callback)
    }

    @Test
    fun `stop scan without permission does not throw`() {
        val callback = startScanAndCaptureCallback()
        doThrow(SecurityException("no permission")).whenever(scanner).stopScan(callback)

        sut.stopDeviceScan()

        assertThat(sut.state.value.isScanning).isFalse()
    }

    @Test
    fun `stop scan before any scan only clears the scanning flag`() {
        sut.stopDeviceScan()

        assertThat(sut.state.value.isScanning).isFalse()
        verify(scanner, never()).stopScan(any<ScanCallback>())
    }

    // Clean up

    @Test
    fun `onCleared stops the scan, shuts down pairing and ignores later events`() {
        val callback = startScanAndCaptureCallback()
        sut.setPairingManager(pairingManager)
        val store = ViewModelStore()
        store.put("wizard", sut)

        store.clear()

        verify(scanner).stopScan(callback)
        verify(pairingManager).shutdownPairingManager()
        assertThat(sut.createPairingManager("")).isNull()

        pairingEvents.tryEmit(EventTandemPairingStatus.WaitingForCode)
        assertThat(sut.state.value.pairingStatus).isEqualTo(-1)
    }
}
