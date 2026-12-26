package app.aaps.plugins.dexcomg7.driver.scan

import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.plugins.dexcomg7.driver.identity.G7AdvCandidate
import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The scanner on the shared Bluetooth layer. */
class G7CentralScannerTest {

    private val central = EmulatedBleCentral()

    private class Device(
        address: String,
        var name: String?,
        val rssi: Int = -60,
        val family: Boolean = true,
        var dexcomData: ByteArray? = null,
    ) : EmulatedPeripheral {

        override val device = DeviceId(address)
        override val services = GattServices(emptyMap())

        override fun advertisement() = Advertisement(
            device = device,
            name = name,
            rssi = rssi,
            serviceUuids = if (family) listOf(G7CentralScanner.ADVERTISED) else listOf(BleUuid.of("180f")),
            manufacturerData = dexcomData?.let { mapOf(G7AdvSlot.DEXCOM_COMPANY_ID to it) }.orEmpty(),
            serviceData = emptyMap(),
        )

        override suspend fun onConnect(link: PeripheralLink) = false
        override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit>? = null
    }

    /** Remembers the scans asked for, and can show an old adapter state as Android does after a permission was given. */
    private class Recording(private val real: BleCentral, private val shownState: AdapterState? = null) : BleCentral by real {

        val filters = MutableStateFlow<List<ScanFilter>>(emptyList())

        override val adapterState: StateFlow<AdapterState> get() = shownState?.let { MutableStateFlow(it) } ?: real.adapterState

        override fun scan(filter: ScanFilter): Flow<Advertisement> {
            filters.update { it + filter }
            return real.scan(filter)
        }
    }

    private class Heard : G7ScanListener {

        val results = MutableStateFlow<List<G7ScanResult>>(emptyList())
        override fun onDevice(result: G7ScanResult) = results.update { it + result }
        fun names() = results.value.map { it.name }
        fun await(reached: (List<G7ScanResult>) -> Boolean) = runBlocking { withTimeout(5.seconds) { results.first(reached) } }
    }

    @BeforeTest
    @AfterTest
    fun freshBudget() = G7ScanBudget.reset()

    @Test
    fun `a wait finds its sensor and tells which others it heard`() {
        central.add(Device(OTHER, "DX02AB", rssi = -50))
        central.add(Device(STELO, "DX01AB"))
        central.add(Device(G6, "Dexcom65"))
        central.add(Device(OWN, "DX02CD"))

        val result = G7CentralScanner(central, null).awaitTarget(OWN.lowercase(), 5_000)

        assertEquals("DX02CD", result.target?.name)
        assertEquals(listOf(OTHER), result.foreign.map { it.address })
    }

    @Test
    fun `a wait finds its sensor when that does not advertise the family service`() {
        central.add(Device(OWN, null, family = false))

        assertNotNull(G7CentralScanner(central, null).awaitTarget(OWN, 5_000).target)
    }

    @Test
    fun `a wait that hears nothing ends after its time`() {
        val start = TimeSource.Monotonic.markNow()

        val result = G7CentralScanner(central, null).awaitTarget(OWN, 200)

        assertNull(result.target)
        assertTrue(result.foreign.isEmpty())
        assertTrue(start.elapsedNow() in 200.milliseconds..5.seconds)
    }

    @Test
    fun `with Bluetooth off the wait lasts until it is on again`() {
        central.setAdapterState(AdapterState.OFF)
        val start = TimeSource.Monotonic.markNow()
        assertNull(G7CentralScanner(central, null).awaitTarget(OWN, 300).target)
        assertTrue(start.elapsedNow() >= 300.milliseconds)

        val on = CoroutineScope(Dispatchers.Default).async {
            delay(100.milliseconds)
            central.setAdapterState(AdapterState.ON)
        }
        val second = TimeSource.Monotonic.markNow()
        assertNull(G7CentralScanner(central, null).awaitTarget(OWN, 60_000).target)
        assertTrue(second.elapsedNow() < 20.seconds)
        runBlocking { on.await() }
    }

    /** Android tells no app about a new permission, so the state stays old until something scans. */
    @Test
    fun `a permission that was given later is seen by the scan`() {
        central.add(Device(OWN, "DX02CD"))
        val stale = Recording(central, shownState = AdapterState.UNAUTHORIZED)

        assertNotNull(G7CentralScanner(stale, null).awaitTarget(OWN, 5_000).target)
    }

    @Test
    fun `without the permission the wait does not end at once`() {
        central.setAdapterState(AdapterState.UNAUTHORIZED)
        val start = TimeSource.Monotonic.markNow()

        assertNull(G7CentralScanner(central, null).awaitTarget(OWN, 300).target)

        assertTrue(start.elapsedNow() >= 300.milliseconds)
    }

    @Test
    fun `the wizard hears each sensor once and again when something changed`() {
        val sensor = Device(OWN, "DX02CD").also { central.add(it) }
        central.add(Device(OTHER, null))
        central.add(Device(STELO, "DX01AB"))
        central.add(Device(G6, "Dexcom65"))
        central.add(Device("AA:BB:CC:DD:EE:09", "Galaxy Watch", family = false))
        val heard = Heard()
        val scanner = G7CentralScanner(central, null)

        scanner.startScan(heard)
        heard.await { it.size == 2 }
        runBlocking { delay(200.milliseconds) }
        assertTrue(scanner.isScanning())
        assertEquals(setOf("DX02CD", null), heard.names().toSet())
        assertEquals(2, heard.results.value.size)

        sensor.dexcomData = byteArrayOf(0x34, 0x12, 0)
        heard.await { it.size == 3 }
        assertEquals(0x1234, heard.results.value.last().serialCrc16)

        scanner.stopScan()
        assertFalse(scanner.isScanning())
    }

    @Test
    fun `with a known sensor a neighbour with no name is not shown`() {
        central.add(Device(OTHER, null))
        central.add(Device(OWN, null))
        val heard = Heard()
        val scanner = G7CentralScanner(central, G7StoredSession(G7SensorIdentity(pin = "1234"), lastMac = OWN))

        scanner.startScan(heard)
        heard.await { it.isNotEmpty() }
        runBlocking { delay(200.milliseconds) }
        scanner.stopScan()

        assertEquals(listOf(OWN), heard.results.value.map { it.address })
    }

    @Test
    fun `the end of the wizard scan does not end a wait for the sensor`() {
        val scanner = G7CentralScanner(central, null)
        scanner.startScan(Heard())
        val waiting = CoroutineScope(Dispatchers.Default).async { scanner.awaitTarget(OWN, 60_000) }
        runBlocking { delay(100.milliseconds) }

        scanner.stopScan()
        central.add(Device(OWN, "DX02CD"))

        assertNotNull(runBlocking { withTimeout(10.seconds) { waiting.await() } }.target)
    }

    @Test
    fun `a scan is counted only where the system has a limit`() {
        G7CentralScanner(central, null).awaitTarget(OWN, 10)
        assertEquals(0, G7ScanBudget.startsInWindow(0L))

        // Four waits take the whole budget, so the fifth would wait: the back-off is not reached here.
        val recording = Recording(central)
        val limited = G7CentralScanner(recording, null, limit = { true })
        repeat(G7ScanBudget.MAX_STARTS_PER_WINDOW) { limited.awaitTarget(OWN, 10) }

        assertEquals(G7ScanBudget.MAX_STARTS_PER_WINDOW, recording.filters.value.size)
        assertTrue(recording.filters.value.all { it.services == listOf(G7CentralScanner.ADVERTISED) && it.orDevice == DeviceId(OWN) })
    }

    @Test
    fun `after five silent waits one scan without a filter asks whether the system still answers`() {
        val recording = Recording(central)
        val scanner = G7CentralScanner(recording, null, limit = { true })

        repeat(5) {
            G7ScanBudget.reset()
            scanner.awaitTarget(OWN, 10)
        }

        assertEquals(6, recording.filters.value.size)
        assertEquals(ScanFilter(), recording.filters.value.last())
    }

    @Test
    fun `no scan without a filter while the screen is off`() {
        val recording = Recording(central)
        val scanner = G7CentralScanner(recording, null, limit = { false })

        repeat(5) {
            G7ScanBudget.reset()
            scanner.awaitTarget(OWN, 10)
        }

        assertTrue(recording.filters.value.none { it == ScanFilter() })
    }

    // ---- The rules on their own ---------------------------------------------------------------------------------

    @Test
    fun `only DX02 and DXCM names are of the family and never the DX01 Stelo`() {
        listOf("DX02AB", "DXCM99").forEach { assertTrue(G7AdvCandidate.nameMatchesSoft(it), it) }
        listOf(null, "", "DX01AB", "DexcomONE", "Dexcom65", "Eversense365", "Galaxy Watch").forEach { assertFalse(G7AdvCandidate.nameMatchesSoft(it), "$it") }
    }

    @Test
    fun `a device with the family service counts unless it has another name`() {
        listOf(null, "", "DX021H", "DXCM99").forEach { assertTrue(G7CentralScanner.isG7FamilyAdvertisement(it), "$it") }
        listOf("Dexcom65", "Galaxy Watch").forEach { assertFalse(G7CentralScanner.isG7FamilyAdvertisement(it), it) }
    }

    @Test
    fun `the probe comes at each fifth silent wait`() {
        assertEquals(listOf(5, 10), (0..12).filter { G7CentralScanner.shouldProbe(it) })
    }

    @Test
    fun `two silent probes in a row back off and the count starts again`() {
        val first = G7CentralScanner.nextSilentScanState(previous = 0, heardAnything = false)
        assertFalse(first.backOff)
        val second = G7CentralScanner.nextSilentScanState(first.silentScans, heardAnything = false)
        assertTrue(second.backOff)
        assertEquals(0, second.silentScans)

        // Not only once: a sensor that is away for hours keeps the app scanning less.
        val third = G7CentralScanner.nextSilentScanState(second.silentScans, heardAnything = false)
        assertTrue(G7CentralScanner.nextSilentScanState(third.silentScans, heardAnything = false).backOff)

        val heard = G7CentralScanner.nextSilentScanState(first.silentScans, heardAnything = true)
        assertFalse(heard.backOff)
        assertEquals(0, heard.silentScans)
    }

    @Test
    fun `only the codes of a refused scan back off`() {
        assertEquals(listOf(2, 3, 5, 6), (0..10).filter { G7CentralScanner.shouldBackOff(it) })
        assertFalse(G7CentralScanner.shouldBackOff(null))
    }

    @Test
    fun `the strongest other sensor is the one in the log`() {
        val weak = G7ScanResult(address = OTHER, name = "DX021H", rssi = -88)
        val strong = G7ScanResult(address = STELO, name = "DX021H", rssi = -51)

        assertEquals(strong, G7AdvWaitResult(foreign = listOf(weak, strong)).strongestForeign())
        assertNull(G7AdvWaitResult().strongestForeign())
    }

    private companion object {

        const val OWN = "AA:BB:CC:DD:EE:01"
        const val OTHER = "AA:BB:CC:DD:EE:02"
        const val STELO = "AA:BB:CC:DD:EE:03"
        const val G6 = "AA:BB:CC:DD:EE:04"
    }
}
