package app.aaps.implementation.pump.ble

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import java.time.Duration as JavaDuration
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The Android part of the v2 Bluetooth layer, on Robolectric's Bluetooth: how the GATT callbacks become the ends of the
 * link's operations. The rules of the link itself (one operation at a time, time limits) are tested on `QueuedBleLink`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidBleCentralTest {

    private val context: Application = ApplicationProvider.getApplicationContext()
    private val adapter: BluetoothAdapter = context.getSystemService(BluetoothManager::class.java).adapter
    private val remote: BluetoothDevice get() = adapter.getRemoteDevice(ADDRESS)
    /**
     * Reads no bond state, so a test sees what the broadcasts alone do. Robolectric's createBond() makes the device
     * BONDED at once, where a real system says BONDING, so a read would end every bond wait at its first look.
     */
    private val central = AndroidBleCentral(context, AAPSLoggerTest()).apply { bondReadInterval = 1.hours }

    /** Reads the bond state as in the app. */
    private val readingCentral = AndroidBleCentral(context, AAPSLoggerTest())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val service = BleUuid.of("fff0")
    private val notify = CharacteristicId(service, BleUuid.of("fff1"))
    private val write = CharacteristicId(service, BleUuid.of("fff2"))
    private val read = CharacteristicId(service, BleUuid.of("fff3"))

    @Before
    fun setUp() {
        shadowOf(adapter).setEnabled(true)
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true)
        shadowOf(context).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        shadowOf(remote).setName("PUMP-1")
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    // ---- Connect ------------------------------------------------------------------------------------------------

    @Test
    fun aConnectGivesALinkWithTheServicesOfTheDevice() {
        val (link, _) = connected()

        assertThat(link.state.value).isEqualTo(LinkState.Up)
        assertThat(link.services.characteristics[notify]).containsExactly(CharacteristicProperty.NOTIFY)
        assertThat(link.services.characteristics[write]).containsExactly(CharacteristicProperty.WRITE, CharacteristicProperty.WRITE_WITHOUT_RESPONSE)
        assertThat(link.services.characteristics[read]).containsExactly(CharacteristicProperty.READ)
        assertThat(link.maxWriteLength(WriteType.WITHOUT_RESPONSE)).isEqualTo(20)
    }

    @Test
    fun aDeviceThatDoesNotAnswerTimesOutAndItsGattIsClosed() = runBlocking {
        val result = central.connect(DEVICE, ConnectOptions(timeout = 300.milliseconds))

        assertThat(failureOf(result).kind).isEqualTo(BleFailure.Kind.TIMEOUT)
        assertThat(shadowOf(shadowOf(remote).bluetoothGatts.single()).isClosed).isTrue()
    }

    /** Status 133, the usual Android failure. A GATT left open after it blocks the next connects. */
    @Test
    fun aConnectThatFailsGivesTheStatusAndClosesItsGatt() = runBlocking {
        val result = scope.async { central.connect(DEVICE) }
        val gatt = awaitGatt()

        shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, 133, BluetoothProfile.STATE_DISCONNECTED)

        val failure = failureOf(result.await())
        assertThat(failure.kind).isEqualTo(BleFailure.Kind.REFUSED)
        assertThat(failure.platformStatus).isEqualTo(133)
        assertThat(shadowOf(gatt).isClosed).isTrue()
    }

    @Test
    fun aBadAddressIsNotSupported() = runBlocking {
        assertThat(failureOf(central.connect(DeviceId("not an address"))).kind).isEqualTo(BleFailure.Kind.NOT_SUPPORTED)
    }

    // ---- The link -----------------------------------------------------------------------------------------------

    @Test
    fun aSubscriptionIsConfirmedAndTheDataArrives() = runBlocking {
        val (link, gatt) = connected()

        assertThat(link.subscribe(notify, timeout = 1.seconds)).isEqualTo(BleResult.Ok(Unit))
        shadowOf(gatt).gattCallback.onCharacteristicChanged(gatt, characteristic(gatt, notify), byteArrayOf(1, 2, 3))

        val incoming = withTimeout(1.seconds) { link.incoming.first() }
        assertThat(incoming.characteristic).isEqualTo(notify)
        assertThat(incoming.data).isEqualTo(byteArrayOf(1, 2, 3))
    }

    @Test
    fun anUnsubscribeTurnsTheNotificationsOffOnTheDevice() = runBlocking {
        val (link, gatt) = connected()
        val cccd = characteristic(gatt, notify).getDescriptor(CCCD)
        assertThat(link.subscribe(notify, timeout = 1.seconds)).isEqualTo(BleResult.Ok(Unit))
        @Suppress("DEPRECATION")
        assertThat(cccd.value).isEqualTo(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)

        assertThat(link.unsubscribe(notify, timeout = 1.seconds)).isEqualTo(BleResult.Ok(Unit))

        @Suppress("DEPRECATION")
        assertThat(cccd.value).isEqualTo(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)
    }

    /**
     * A Dexcom sensor was seen to store link parameters with a latency of 40: each answer then took 2.5 s, and the sensor
     * hung up before its reading. The callback is hidden in the SDK, so the test calls it by name, as Android does.
     */
    @Test
    fun aLinkThatMaySkipEventsIsAskedBackToNormalAtMostThreeTimes() {
        val (_, gatt) = connected(ConnectOptions(timeout = 5.seconds, androidNormalParameters = true))

        assertThat(asksForNormal(gatt, latency = 0)).isFalse()
        repeat(3) { assertThat(asksForNormal(gatt, latency = 40)).isTrue() }
        assertThat(asksForNormal(gatt, latency = 40)).isFalse()
    }

    /** Every other driver keeps the parameters its device chose. */
    @Test
    fun aLinkKeepsItsParametersWhenTheDriverDoesNotAsk() {
        val (_, gatt) = connected()

        assertThat(asksForNormal(gatt, latency = 40)).isFalse()
    }

    @Test
    fun theLinkParametersAreReadableInTheLog() {
        assertThat(linkParametersText(interval = 48, latency = 40, timeout = 600, status = 0)).isEqualTo("link interval=60.0ms latency=40 timeout=6000ms status=0")
    }

    /** The system makes this connect while the phone may sleep; a connect the driver waits for needs no lock of its own. */
    @Test
    fun aLinkFromABackgroundConnectKeepsTheProcessorAwakeForAMoment() {
        ShadowPowerManager.clearWakeLocks()
        connected()
        assertThat(ShadowPowerManager.getLatestWakeLock()).isNull()

        connected(ConnectOptions(timeout = 5.seconds, androidAutoConnect = true))

        assertThat(ShadowPowerManager.getLatestWakeLock().isHeld).isTrue()
    }

    @Test
    fun aWriteReachesTheDevice() = runBlocking {
        val (link, gatt) = connected()

        assertThat(link.write(write, byteArrayOf(4, 5), WriteType.WITH_RESPONSE, 1.seconds)).isEqualTo(BleResult.Ok(Unit))
        assertThat(shadowOf(gatt).latestWrittenBytes).isEqualTo(byteArrayOf(4, 5))
    }

    @Test
    fun aReadReturnsTheValue() = runBlocking {
        val (link, gatt) = connected()
        val result = scope.async { link.read(read, 2.seconds) }
        awaitStarted()

        shadowOf(gatt).gattCallback.onCharacteristicRead(gatt, characteristic(gatt, read), byteArrayOf(9, 8), BluetoothGatt.GATT_SUCCESS)

        assertThat((result.await() as BleResult.Ok).value).isEqualTo(byteArrayOf(9, 8))
    }

    @Test
    fun theDeviceGoingAwayEndsTheLinkAndClosesTheGatt() = runBlocking {
        val (link, gatt) = connected()

        shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, 8, BluetoothProfile.STATE_DISCONNECTED)

        val state = link.state.value as LinkState.Lost
        assertThat(state.failure.platformStatus).isEqualTo(8)
        assertThat(shadowOf(gatt).isClosed).isTrue()
        assertThat(failureOf(link.write(write, byteArrayOf(1), WriteType.WITHOUT_RESPONSE)).kind).isEqualTo(BleFailure.Kind.NO_LINK)
    }

    @Test
    fun closeClosesTheGatt() = runBlocking {
        val (link, gatt) = connected()

        link.close()

        assertThat(link.state.value).isEqualTo(LinkState.Closed)
        assertThat(shadowOf(gatt).isClosed).isTrue()
    }

    /**
     * Android keeps the physical link for up to 4 s after the GATT is closed. A connect in that time got the old link
     * back, the device saw no new connection, and a real Dana-i2 never answered on it. So a connect waits for the end.
     */
    @Test
    fun aConnectWaitsUntilTheSystemReportsTheLastLinkDown() = runBlocking {
        val (link, _) = connected()
        link.close()

        scope.launch { central.connect(DEVICE, ConnectOptions(timeout = 5.seconds)) }
        Thread.sleep(300)
        assertThat(shadowOf(remote).bluetoothGatts).hasSize(1)

        linkDown()
        await("the second GATT") { shadowOf(remote).bluetoothGatts.size == 2 }
    }

    @Test
    fun aConnectGoesOnWhenTheLastLinkStaysUp() = runBlocking {
        central.linkDownWait = 300.milliseconds
        val (link, _) = connected()
        link.close()

        scope.launch { central.connect(DEVICE, ConnectOptions(timeout = 5.seconds)) }

        await("the second GATT") { shadowOf(remote).bluetoothGatts.size == 2 }
    }

    @Test
    fun aLinkTheDeviceEndedIsNotWaitedFor() = runBlocking {
        val (_, gatt) = connected()
        shadowOf(gatt).gattCallback.onConnectionStateChange(gatt, 8, BluetoothProfile.STATE_DISCONNECTED)

        scope.launch { central.connect(DEVICE, ConnectOptions(timeout = 5.seconds)) }
        Thread.sleep(300)

        assertThat(shadowOf(remote).bluetoothGatts).hasSize(2)
    }

    /**
     * Bluetooth switched off ends the link, also when Android sends no connection state for it. On a Pixel 9a no state
     * came, the link stayed up for the app, and its next write went into the dead link 13 minutes later (2026-12-11).
     */
    @Test
    fun bluetoothSwitchedOffEndsTheLinkWithNoReportOfIt() = runBlocking {
        val (link, _) = connected()

        bluetoothSwitched(BluetoothAdapter.STATE_TURNING_OFF)

        val state = link.state.value
        assertThat(state).isInstanceOf(LinkState.Lost::class.java)
        assertThat((state as LinkState.Lost).failure.kind).isEqualTo(BleFailure.Kind.BLUETOOTH_OFF)
        assertThat(failureOf(link.write(write, byteArrayOf(1), WriteType.WITHOUT_RESPONSE)).kind).isNotNull()
    }

    @Test
    fun bluetoothSwitchedOffEndsAConnectThatStillRuns() = runBlocking {
        val result = scope.async { central.connect(DEVICE, ConnectOptions(timeout = 5.seconds)) }
        awaitGatt()

        bluetoothSwitched(BluetoothAdapter.STATE_OFF)

        assertThat(failureOf(withTimeout(2_000) { result.await() }).kind).isEqualTo(BleFailure.Kind.BLUETOOTH_OFF)
    }

    /** A link closed just before Bluetooth went off is gone with it: the next connect does not wait for its report. */
    @Test
    fun afterBluetoothSwitchedOffAConnectDoesNotWaitForAnOldLink() = runBlocking {
        val (link, _) = connected()
        link.close()

        bluetoothSwitched(BluetoothAdapter.STATE_OFF)
        scope.launch { central.connect(DEVICE, ConnectOptions(timeout = 5.seconds)) }

        await("the second GATT") { shadowOf(remote).bluetoothGatts.size == 2 }
    }

    // ---- Scan ---------------------------------------------------------------------------------------------------

    @Test
    fun aScanFindsTheDeviceAndStopsWhenTheCollectorStops() = runBlocking {
        val found = CopyOnWriteArrayList<Advertisement>()
        val collector = scope.launch { central.scan(ScanFilter(namePrefix = "PUMP")).collect { found += it } }
        val scanner = shadowOf(adapter.bluetoothLeScanner)
        await("the scan started") { scanner.scanCallbacks.isNotEmpty() }

        @Suppress("DEPRECATION")
        scanner.scanCallbacks.single().onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, ScanResult(remote, null, -60, 0L))

        await("the device found") { found.isNotEmpty() }
        assertThat(found.single().device).isEqualTo(DEVICE)
        assertThat(found.single().name).isEqualTo("PUMP-1")
        assertThat(found.single().rssi).isEqualTo(-60)
        collector.cancel()
        await("the scan stopped") { scanner.scanCallbacks.isEmpty() }
    }

    /** The system must look for both, or a sleeping phone does not hear the one that is missing in the filters. */
    @Test
    fun aScanForAServiceOrOneDeviceAsksTheSystemForBoth() = runBlocking {
        val scanner = shadowOf(adapter.bluetoothLeScanner)
        val collector = scope.launch { central.scan(ScanFilter(services = listOf(service), orDevice = DEVICE)).collect { } }
        await("the scan started") { scanner.activeScans.isNotEmpty() }

        val filters = scanner.activeScans.single().scanFilters()

        assertThat(filters.mapNotNull { it.serviceUuid?.uuid }).containsExactly(UUID.fromString(service.value))
        assertThat(filters.mapNotNull { it.deviceAddress }).containsExactly(ADDRESS)
        collector.cancel()
    }

    /** A CGM scans most of the time while it waits for its sensor: a pump's scan must not wait for the end of that one. */
    @Test
    fun twoScansRunSideBySideAndEachEndsAlone() = runBlocking {
        val scanner = shadowOf(adapter.bluetoothLeScanner)
        val cgm = scope.launch { central.scan(ScanFilter(namePrefix = "SENSOR")).collect { fail("not for the first scan: $it") } }
        await("the first scan started") { scanner.scanCallbacks.size == 1 }
        val found = CopyOnWriteArrayList<Advertisement>()
        val pump = scope.launch { central.scan(ScanFilter(namePrefix = "PUMP")).collect { found += it } }
        await("the second scan started") { scanner.scanCallbacks.size == 2 }

        @Suppress("DEPRECATION")
        scanner.scanCallbacks.forEach { it.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, ScanResult(remote, null, -60, 0L)) }
        await("the device found") { found.isNotEmpty() }

        pump.cancel()
        await("only the second scan stopped") { scanner.scanCallbacks.size == 1 }
        assertThat(cgm.isActive).isTrue()
        cgm.cancel()
        await("both scans stopped") { scanner.scanCallbacks.isEmpty() }
    }

    /**
     * Android's startScan waits until the system has registered the scanner, which takes seconds on a busy Bluetooth
     * stack, and a screen collects a scan on the main thread: the app did not answer (ANR, Crashlytics 2026-11, on the
     * Eversense pairing screen). The scan checks its permission just before startScan, so that check shows the thread.
     */
    @Test
    fun aScanStartsOffTheThreadThatCollectsIt() = runBlocking {
        val scanCheckedOn = AtomicReference<Thread>()
        val recording = object : ContextWrapper(context) {
            override fun checkPermission(permission: String, pid: Int, uid: Int): Int {
                if (permission == Manifest.permission.BLUETOOTH_SCAN) scanCheckedOn.set(Thread.currentThread())
                return super.checkPermission(permission, pid, uid)
            }
        }
        val collectorThread = Executors.newSingleThreadExecutor { Thread(it, COLLECTOR_THREAD) }.asCoroutineDispatcher()
        try {
            val collector = scope.launch(collectorThread) { AndroidBleCentral(recording, AAPSLoggerTest()).scan(ScanFilter(namePrefix = "PUMP")).collect { } }
            await("the scan started") { shadowOf(adapter.bluetoothLeScanner).scanCallbacks.isNotEmpty() }

            assertThat(scanCheckedOn.get()).isNotNull()
            assertThat(scanCheckedOn.get().name).isNotEqualTo(COLLECTOR_THREAD)
            collector.cancel()
            await("the scan stopped") { shadowOf(adapter.bluetoothLeScanner).scanCallbacks.isEmpty() }
        } finally {
            collectorThread.close()
        }
    }

    /** Medtrum finds its patch by the serial in its manufacturer data; Omnipod its pod by the service UUIDs. */
    @Test
    fun theAdvertisementCarriesTheServicesAndTheManufacturerData() = runBlocking {
        val found = CopyOnWriteArrayList<Advertisement>()
        val collector = scope.launch { central.scan(ScanFilter(manufacturerId = MANUFACTURER)).collect { found += it } }
        val scanner = shadowOf(adapter.bluetoothLeScanner)
        await("the scan started") { scanner.scanCallbacks.isNotEmpty() }
        val record = byteArrayOf(
            3, 0x03, 0xf0.toByte(), 0xff.toByte(),                        // complete 16-bit service UUIDs: fff0
            6, 0xff.toByte(), 0x79, 0x47, 0x11, 0x22, 0x33,               // manufacturer 0x4779, data 11 22 33
            7, 0x09, 'P'.code.toByte(), 'U'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), '-'.code.toByte(), '2'.code.toByte()
        )

        @Suppress("DEPRECATION")
        scanner.scanCallbacks.single().onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, ScanResult(remote, parse(record), -40, 0L))

        await("the device found") { found.isNotEmpty() }
        val advertisement = found.single()
        assertThat(advertisement.name).isEqualTo("PUMP-2")
        assertThat(advertisement.serviceUuids).containsExactly(service)
        assertThat(advertisement.manufacturerData[MANUFACTURER]).isEqualTo(byteArrayOf(0x11, 0x22, 0x33))
        collector.cancel()
    }

    /**
     * A real Equil 5.4 (2026-12-11) sends two blocks of company 0x000D: its state in the advertisement, its device info in
     * the scan response. Android's own map keeps only the last one; the blocks keep both, in order.
     */
    @Test
    fun twoManufacturerBlocksOfOneCompanyAreBothKept() = runBlocking {
        val found = CopyOnWriteArrayList<Advertisement>()
        val collector = scope.launch { central.scan(ScanFilter(services = listOf(BleUuid.of("f000")))).collect { found += it } }
        val scanner = shadowOf(adapter.bluetoothLeScanner)
        await("the scan started") { scanner.scanCallbacks.isNotEmpty() }
        val status = ByteArray(20) { it.toByte() }
        val deviceInfo = byteArrayOf(0x0A, 0x00, 0x0B, 0x01, 0x0B, 0x0D)
        val record = byteArrayOf(2, 0x01, 0x06) +                                            // flags
            byteArrayOf(3, 0x02, 0x00, 0xf0.toByte()) +                                        // 16-bit service UUIDs: f000
            byteArrayOf(23, 0xff.toByte(), 0x0D, 0x00) + status +                              // company 0x000D: the state
            byteArrayOf(17, 0x09) + "Equil - A12345  ".toByteArray(Charsets.US_ASCII) +        // the name, as the pump pads it
            byteArrayOf(2, 0x0A, 0x00) +                                                       // transmit power
            byteArrayOf(9, 0xff.toByte(), 0x0D, 0x00) + deviceInfo                             // company 0x000D: the device info

        @Suppress("DEPRECATION")
        scanner.scanCallbacks.single().onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, ScanResult(remote, parse(record), -40, 0L))

        await("the device found") { found.isNotEmpty() }
        val advertisement = found.single()
        assertThat(advertisement.manufacturerBlocks.map { it.companyId }).containsExactly(0x000D, 0x000D).inOrder()
        assertThat(advertisement.manufacturerBlocks[0].data).isEqualTo(status)
        assertThat(advertisement.manufacturerBlocks[1].data).isEqualTo(deviceInfo)
        assertThat(advertisement.manufacturerData[0x000D]).isEqualTo(deviceInfo)
        collector.cancel()
    }

    @Test
    fun aRecordFilledUpWithZerosOrCutShortGivesTheBlocksBeforeIt() {
        val block = byteArrayOf(5, 0xff.toByte(), 0x79, 0x47, 0x11, 0x22)

        assertThat(manufacturerBlocksOf(block + ByteArray(10)).single().data).isEqualTo(byteArrayOf(0x11, 0x22))
        assertThat(manufacturerBlocksOf(block + byteArrayOf(9, 0xff.toByte(), 0x0D)).single().companyId).isEqualTo(0x4779)
        assertThat(manufacturerBlocksOf(ByteArray(0))).isEmpty()
    }

    // ---- The adapter and the permissions -------------------------------------------------------------------------

    @Test
    fun withBluetoothOffNothingStarts() = runBlocking {
        shadowOf(adapter).setEnabled(false)

        assertThat(failureOf(central.connect(DEVICE)).kind).isEqualTo(BleFailure.Kind.BLUETOOTH_OFF)
        try {
            central.scan(ScanFilter()).first()
            fail("a scan with Bluetooth off")
        } catch (e: BleException) {
            assertThat(e.failure.kind).isEqualTo(BleFailure.Kind.BLUETOOTH_OFF)
        }
        assertThat(central.adapterState.value).isEqualTo(AdapterState.OFF)
        assertThat(shadowOf(remote).bluetoothGatts).isEmpty()
    }

    @Test
    fun withoutThePermissionNothingIsTouched() = runBlocking {
        shadowOf(context).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)

        assertThat(failureOf(central.connect(DEVICE)).kind).isEqualTo(BleFailure.Kind.NOT_AUTHORIZED)
        assertThat(central.adapterState.value).isEqualTo(AdapterState.UNAUTHORIZED)
        assertThat(shadowOf(remote).bluetoothGatts).isEmpty()
    }

    @Test
    fun withoutTheScanPermissionNoScanStarts() = runBlocking {
        shadowOf(context).denyPermissions(Manifest.permission.BLUETOOTH_SCAN)

        try {
            central.scan(ScanFilter()).first()
            fail("a scan with no permission")
        } catch (e: BleException) {
            assertThat(e.failure.kind).isEqualTo(BleFailure.Kind.NOT_AUTHORIZED)
        }
        assertThat(shadowOf(adapter.bluetoothLeScanner).scanCallbacks).isEmpty()
    }

    // ---- Bonding ------------------------------------------------------------------------------------------------

    /** BONDING is not bonded: a pump that needs an encrypted link must get no command before the system says BONDED. */
    @Test
    fun aBondIsOkOnlyWhenTheSystemReportsBonded() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_NONE)
        shadowOf(remote).setCreatedBond(true)
        val result = scope.async { central.bonding!!.createBond(DEVICE, 5.seconds) }
        awaitBondReceiver()

        bondBroadcast(BluetoothDevice.BOND_BONDING)
        bondBroadcast(BluetoothDevice.BOND_BONDING)
        assertThat(result.isActive).isTrue()
        bondBroadcast(BluetoothDevice.BOND_BONDED)

        assertThat(result.await()).isEqualTo(BleResult.Ok(Unit))
    }

    @Test
    fun aBondThatEndsInNoneFails() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_NONE)
        shadowOf(remote).setCreatedBond(true)
        val result = scope.async { central.bonding!!.createBond(DEVICE, 5.seconds) }
        awaitBondReceiver()

        bondBroadcast(BluetoothDevice.BOND_BONDING)
        bondBroadcast(BluetoothDevice.BOND_NONE)

        assertThat(failureOf(result.await()).kind).isEqualTo(BleFailure.Kind.REFUSED)
    }

    /** Aaruy: the PIN comes from the device name, and the user is not asked for it. The answer ends with the bond. */
    @Test
    fun aBondWithAPinAnswersThePinRequest() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_NONE)
        shadowOf(remote).setCreatedBond(true)
        val result = scope.async { central.bonding.createBond(DEVICE, 5.seconds, pin = "123456") }
        awaitBondReceiver()
        assertExported(BluetoothDevice.ACTION_PAIRING_REQUEST)

        pairingRequest(BluetoothDevice.PAIRING_VARIANT_PIN)
        assertThat(shadowOf(remote).pin).isEqualTo("123456".encodeToByteArray())
        bondBroadcast(BluetoothDevice.BOND_BONDED)

        assertThat(result.await()).isEqualTo(BleResult.Ok(Unit))
        assertThat(shadowOf(context).registeredReceivers.none { it.intentFilter.hasAction(BluetoothDevice.ACTION_PAIRING_REQUEST) }).isTrue()
    }

    /** A request for something other than a PIN is left to the system's dialog. */
    @Test
    fun aPinIsGivenOnlyForAPinRequest() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_NONE)
        shadowOf(remote).setCreatedBond(true)
        val result = scope.async { central.bonding.createBond(DEVICE, 5.seconds, pin = "123456") }
        awaitBondReceiver()

        pairingRequest(BluetoothDevice.PAIRING_VARIANT_PASSKEY_CONFIRMATION)
        assertThat(shadowOf(remote).pin).isNull()
        bondBroadcast(BluetoothDevice.BOND_NONE)
        assertThat(failureOf(result.await()).kind).isEqualTo(BleFailure.Kind.REFUSED)
    }

    private fun pairingRequest(variant: Int) {
        context.sendOrderedBroadcast(
            Intent(BluetoothDevice.ACTION_PAIRING_REQUEST)
                .putExtra(BluetoothDevice.EXTRA_DEVICE, remote)
                .putExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, variant),
            null
        )
        shadowOf(Looper.getMainLooper()).idleFor(JavaDuration.ofMillis(50))
        Thread.sleep(50)
    }

    /** Carelevo accepts the bond only between the connect and the discovery. */
    @Test
    fun aConnectThatBondsFirstWaitsForBondedBeforeTheDiscovery() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_NONE)
        shadowOf(remote).setCreatedBond(true)
        val result = scope.async { central.connect(DEVICE, ConnectOptions(timeout = 5.seconds, androidBondBeforeDiscovery = true)) }
        val gatt = awaitGatt()
        shadowOf(gatt).addDiscoverableService(BluetoothGattService(UUID.fromString(service.value), BluetoothGattService.SERVICE_TYPE_PRIMARY))
        shadowOf(remote).simulateGattConnectionChange(BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        awaitBondReceiver()

        bondBroadcast(BluetoothDevice.BOND_BONDING)
        assertThat(result.isActive).isTrue()
        assertThat(gatt.services).isEmpty()
        bondBroadcast(BluetoothDevice.BOND_BONDED)

        assertThat(withTimeout(5.seconds) { result.await() } is BleResult.Ok).isTrue()
        assertThat(gatt.services).isNotEmpty()
    }

    /**
     * Seen on a real phone: the system had the bond 3 s before its broadcast reached the app, and the patch had dropped
     * the link 2.4 s after the bond. The discovery must start from the system's own state, not wait for the broadcast.
     */
    @Test
    fun aConnectThatBondsFirstStartsTheDiscoveryWhenTheSystemIsBondedBeforeItsBroadcast() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_NONE)
        shadowOf(remote).setCreatedBond(true) // the system has the bond at once; no broadcast is sent
        val result = scope.async { readingCentral.connect(DEVICE, ConnectOptions(timeout = 5.seconds, androidBondBeforeDiscovery = true)) }
        val gatt = awaitGatt()
        shadowOf(gatt).addDiscoverableService(BluetoothGattService(UUID.fromString(service.value), BluetoothGattService.SERVICE_TYPE_PRIMARY))
        shadowOf(remote).simulateGattConnectionChange(BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)

        assertThat(withTimeout(2.seconds) { result.await() } is BleResult.Ok).isTrue()
        assertThat(gatt.services).isNotEmpty()
    }

    /** The same wait with the broadcasts alone never ends: the read is what ends it. */
    @Test
    fun aBondReadFromTheSystemIsOkWithoutItsBroadcast() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_NONE)
        shadowOf(remote).setCreatedBond(true) // the system has the bond at once; no broadcast is sent

        assertThat(withTimeoutOrNull(500.milliseconds) { central.bonding!!.createBond(DEVICE, 5.seconds) }).isNull()

        shadowOf(remote).setBondState(BluetoothDevice.BOND_NONE)
        assertThat(withTimeout(2.seconds) { readingCentral.bonding!!.createBond(DEVICE, 5.seconds) }).isEqualTo(BleResult.Ok(Unit))
    }

    @Test
    fun aConnectWhoseBondFailsFailsAndClosesItsGatt() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_NONE)
        shadowOf(remote).setCreatedBond(true)
        val result = scope.async { central.connect(DEVICE, ConnectOptions(timeout = 5.seconds, androidBondBeforeDiscovery = true)) }
        val gatt = awaitGatt()
        shadowOf(remote).simulateGattConnectionChange(BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        awaitBondReceiver()

        bondBroadcast(BluetoothDevice.BOND_BONDING)
        bondBroadcast(BluetoothDevice.BOND_NONE)

        assertThat(failureOf(withTimeout(5.seconds) { result.await() }).kind).isEqualTo(BleFailure.Kind.REFUSED)
        assertThat(shadowOf(gatt).isClosed).isTrue()
    }

    /** A Dexcom sensor bonds in the middle of its login. A discovery while the bond of the link before still runs fails. */
    @Test
    fun aConnectWaitsForABondThatRunsBeforeTheDiscovery() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_BONDING)
        val result = scope.async { central.connect(DEVICE, ConnectOptions(timeout = 5.seconds, androidWaitForRunningBond = true)) }
        val gatt = awaitGatt()
        shadowOf(gatt).addDiscoverableService(BluetoothGattService(UUID.fromString(service.value), BluetoothGattService.SERVICE_TYPE_PRIMARY))
        shadowOf(remote).simulateGattConnectionChange(BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        Thread.sleep(300)
        assertThat(gatt.services).isEmpty()
        assertThat(result.isActive).isTrue()

        shadowOf(remote).setBondState(BluetoothDevice.BOND_BONDED)

        assertThat(withTimeout(2.seconds) { result.await() } is BleResult.Ok).isTrue()
        assertThat(gatt.services).isNotEmpty()
    }

    @Test
    fun aBondOnALinkOverLeAsksForLe() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_NONE)
        shadowOf(remote).setCreatedBond(true)
        connected(ConnectOptions(timeout = 5.seconds, androidBondOverLe = true))

        assertThat(withTimeout(2.seconds) { readingCentral.bonding!!.createBond(DEVICE, 5.seconds) }).isEqualTo(BleResult.Ok(Unit))
    }

    @Test
    fun aDeviceBondedBeforeIsOkAtOnce() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_BONDED)

        assertThat(central.bonding!!.createBond(DEVICE, 1.seconds)).isEqualTo(BleResult.Ok(Unit))
    }

    /**
     * The Bluetooth process sends with its own uid, not the system uid, so on a real phone a not-exported receiver never
     * hears BONDED and the pairing waits until its time limit. Robolectric delivers either way: only the flag shows it.
     */
    @Test
    fun theBondReceiverIsExportedSoTheBluetoothProcessCanReachIt() = runBlocking {
        shadowOf(remote).setBondState(BluetoothDevice.BOND_NONE)
        shadowOf(remote).setCreatedBond(true)
        val result = scope.async { central.bonding!!.createBond(DEVICE, 5.seconds) }
        awaitBondReceiver()

        assertExported(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        result.cancel()
    }

    /** The same rule for Bluetooth turned off or on. */
    @Test
    fun theAdapterReceiverIsExportedSoTheBluetoothProcessCanReachIt() {
        central.adapterState

        assertExported(BluetoothAdapter.ACTION_STATE_CHANGED)
    }

    // ---- Helpers ------------------------------------------------------------------------------------------------

    /** Connected and discovered, with the service of a pump. */
    private fun connected(options: ConnectOptions = ConnectOptions(timeout = 5.seconds)): Pair<BleLink, BluetoothGatt> = runBlocking {
        val before = shadowOf(remote).bluetoothGatts.size
        val result = scope.async { central.connect(DEVICE, options) }
        await("a new GATT") { shadowOf(remote).bluetoothGatts.size > before }
        val gatt = awaitGatt()
        val pumpService = BluetoothGattService(UUID.fromString(service.value), BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val notifying = BluetoothGattCharacteristic(UUID.fromString(notify.characteristic.value), BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0)
        notifying.addDescriptor(BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
        pumpService.addCharacteristic(notifying)
        pumpService.addCharacteristic(
            BluetoothGattCharacteristic(
                UUID.fromString(write.characteristic.value),
                BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
            )
        )
        pumpService.addCharacteristic(BluetoothGattCharacteristic(UUID.fromString(read.characteristic.value), BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ))
        shadowOf(gatt).addDiscoverableService(pumpService)
        shadowOf(gatt).allowCharacteristicNotification(notifying)
        shadowOf(remote).simulateGattConnectionChange(BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        val link = (withTimeout(5.seconds) { result.await() } as? BleResult.Ok)?.value ?: throw AssertionError("no link: ${result.await()}")
        link to gatt
    }

    private fun awaitGatt(): BluetoothGatt {
        await("a GATT") { shadowOf(remote).bluetoothGatts.isNotEmpty() }
        return shadowOf(remote).bluetoothGatts.last()
    }

    /**
     * Android reports the link's parameters after each change, with a callback that is hidden in the SDK. True when the
     * central then asks for the normal ones: the shadow keeps the last priority asked for, so it is set to another first.
     */
    private fun asksForNormal(gatt: BluetoothGatt, latency: Int): Boolean {
        gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        assertThat(shadowOf(gatt).connectionPriority).isEqualTo(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        val callback = shadowOf(gatt).gattCallback
        val int = Int::class.javaPrimitiveType
        callback.javaClass.getMethod("onConnectionUpdated", BluetoothGatt::class.java, int, int, int, int)
            .apply { isAccessible = true }
            .invoke(callback, gatt, 48, latency, 600, BluetoothGatt.GATT_SUCCESS)
        return shadowOf(gatt).connectionPriority == BluetoothGatt.CONNECTION_PRIORITY_BALANCED
    }

    /** Robolectric shows no started read, so give the operation a moment to reach the stack. */
    private fun awaitStarted() = Thread.sleep(100)

    /** What the system sends when the physical link to the device is gone. */
    private fun linkDown() {
        context.sendBroadcast(Intent(BluetoothDevice.ACTION_ACL_DISCONNECTED).putExtra(BluetoothDevice.EXTRA_DEVICE, remote))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** What the system sends when Bluetooth is switched off, with no connection state for the links. */
    private fun bluetoothSwitched(state: Int) {
        context.sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, state))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun characteristic(gatt: BluetoothGatt, id: CharacteristicId): BluetoothGattCharacteristic =
        gatt.getService(UUID.fromString(id.service.value)).getCharacteristic(UUID.fromString(id.characteristic.value))

    /** A real system reports the bond only after createBond(), which comes after the receiver is registered. */
    private fun awaitBondReceiver() =
        await("the bond receiver") { shadowOf(context).registeredReceivers.any { it.intentFilter.hasAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED) } }

    private fun assertExported(action: String) {
        val receivers = shadowOf(context).registeredReceivers.filter { it.intentFilter.hasAction(action) }
        assertThat(receivers).isNotEmpty()
        receivers.forEach { assertThat(it.flags and Context.RECEIVER_EXPORTED).isEqualTo(Context.RECEIVER_EXPORTED) }
    }

    private fun bondBroadcast(state: Int) {
        context.sendBroadcast(
            Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                .putExtra(BluetoothDevice.EXTRA_DEVICE, remote)
                .putExtra(BluetoothDevice.EXTRA_BOND_STATE, state)
        )
        shadowOf(Looper.getMainLooper()).idleFor(JavaDuration.ofMillis(50))
        Thread.sleep(50)
    }

    /** Builds a scan record from raw advertising bytes, as the system does. Hidden in the SDK, so by reflection. */
    private fun parse(bytes: ByteArray): ScanRecord =
        ScanRecord::class.java.getMethod("parseFromBytes", ByteArray::class.java).invoke(null, bytes) as ScanRecord

    private fun failureOf(result: BleResult<*>): BleFailure = (result as? BleResult.Failed)?.failure ?: throw AssertionError("not a failure: $result")

    private fun await(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > end) fail("Timeout waiting for: $what")
            shadowOf(Looper.getMainLooper()).idleFor(JavaDuration.ofMillis(10))
            Thread.sleep(5)
        }
    }

    private companion object {

        const val ADDRESS = "00:11:22:AA:BB:CC"
        val DEVICE = DeviceId(ADDRESS)
        const val MANUFACTURER = 0x4779
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        const val COLLECTOR_THREAD = "collector"
    }
}
