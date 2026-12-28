package app.aaps.plugins.dexcomg7.driver.gatt

import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.plugins.dexcomg7.driver.gatt.G7CentralGattClient.Companion.AUTHENTICATION
import app.aaps.plugins.dexcomg7.driver.gatt.G7CentralGattClient.Companion.BACKFILL
import app.aaps.plugins.dexcomg7.driver.gatt.G7CentralGattClient.Companion.CONTROL
import app.aaps.plugins.dexcomg7.driver.gatt.G7CentralGattClient.Companion.EXTRA_DATA
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The driver's Bluetooth client on the shared Bluetooth layer, against a sensor that only does what a test tells it. */
class G7CentralGattClientTest {

    private val central = EmulatedBleCentral()
    private val sensor = Sensor().also { central.add(it) }
    private val pauses = mutableListOf<Long>()
    private val profile = DeviceProfileRegistry.GenericFallback.copy(connectTimeoutMs = 2_000, autoConnectTimeoutMs = 2_000)
    private val client = G7CentralGattClient(central, profile, pause = { pauses += it })

    private class Sensor : EmulatedPeripheral {

        override val device = DeviceId(ADDRESS)
        override var services = GattServices(
            mapOf(
                AUTHENTICATION to setOf(CharacteristicProperty.WRITE, CharacteristicProperty.INDICATE),
                EXTRA_DATA to setOf(CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.NOTIFY),
                CONTROL to setOf(CharacteristicProperty.WRITE, CharacteristicProperty.NOTIFY, CharacteristicProperty.INDICATE),
                BACKFILL to setOf(CharacteristicProperty.NOTIFY),
            )
        )

        /** False: out of range, so a connect waits. */
        var answers = true

        /** Not null: the bond waits for this. */
        var bondGate: CompletableDeferred<Unit>? = null
        var refusesSubscription: CharacteristicId? = null

        /** What happened, in order. */
        val log = MutableStateFlow<List<String>>(emptyList())
        val writes = MutableStateFlow<List<Triple<CharacteristicId, ByteArray, WriteType>>>(emptyList())
        val links = MutableStateFlow<List<PeripheralLink>>(emptyList())
        val link: PeripheralLink get() = links.value.last()

        override fun advertisement(): Advertisement? = null

        override suspend fun onConnect(link: PeripheralLink): Boolean {
            if (!answers) return false
            links.update { it + link }
            return true
        }

        override suspend fun onSubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit> {
            if (characteristic == refusesSubscription) return BleResult.Failed(BleFailure(BleFailure.Kind.REFUSED))
            log.update { it + "on ${nameOf(characteristic)}" }
            return BleResult.Ok(Unit)
        }

        override suspend fun onUnsubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit> {
            log.update { it + "off ${nameOf(characteristic)}" }
            return BleResult.Ok(Unit)
        }

        override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit> {
            writes.update { it + Triple(characteristic, data, type) }
            return BleResult.Ok(Unit)
        }

        override suspend fun onBond(): BleResult<Unit> {
            bondGate?.await()
            log.update { it + "bonded" }
            return BleResult.Ok(Unit)
        }

        private fun nameOf(characteristic: CharacteristicId) = when (characteristic) {
            AUTHENTICATION -> "auth"
            EXTRA_DATA     -> "extra"
            CONTROL        -> "control"
            else           -> "backfill"
        }
    }

    private fun connect() = client.connect(ADDRESS, autoConnect = false)

    private fun <T> eventually(flow: MutableStateFlow<T>, reached: (T) -> Boolean) = runBlocking { withTimeout(5.seconds) { flow.first(reached) } }

    @Test
    fun `a connect turns on ExtraData and then Authentication`() {
        connect()

        assertTrue(client.isConnected())
        assertEquals(listOf("on extra", "on auth"), sensor.log.value)
        assertNull(client.lastLinkDownStatus())
    }

    @Test
    fun `a connect with no time limit waits until Bluetooth is on`() {
        val client = G7CentralGattClient(central, DeviceProfileRegistry.Apple, pause = {})
        central.setAdapterState(AdapterState.OFF)
        val connecting = CoroutineScope(Dispatchers.Default).async { client.connect(ADDRESS, autoConnect = true) }
        runBlocking {
            delay(100.milliseconds)
            assertFalse(connecting.isCompleted)
            central.setAdapterState(AdapterState.ON)
            withTimeout(5.seconds) { connecting.await() }
        }

        assertTrue(client.isConnected())
    }

    @Test
    fun `a connect with no time limit ends when the session stops`() {
        sensor.answers = false
        val client = G7CentralGattClient(central, DeviceProfileRegistry.Apple, pause = {})
        val connecting = CoroutineScope(Dispatchers.Default).async { runCatching { client.connect(ADDRESS, autoConnect = true) } }
        runBlocking {
            delay(100.milliseconds)
            client.disconnect()
            assertTrue(withTimeout(5.seconds) { connecting.await() }.isFailure)
        }

        assertFalse(client.isConnected())
    }

    @Test
    fun `an address in lower case is the same sensor`() {
        client.connect(" ${ADDRESS.lowercase()} ", autoConnect = true)

        assertTrue(client.isConnected())
    }

    @Test
    fun `what the sensor sends is sorted by its characteristic`() {
        connect()
        client.enableControlIndications()
        client.enableBackfillNotifications()

        sensor.link.send(EXTRA_DATA, byteArrayOf(1))
        sensor.link.send(CONTROL, byteArrayOf(2))
        sensor.link.send(BACKFILL, byteArrayOf(3))
        sensor.link.send(AUTHENTICATION, byteArrayOf(4))

        assertContentEquals(byteArrayOf(2), client.awaitControlNotify(1_000))
        assertContentEquals(byteArrayOf(3), client.awaitBackfillNotify(1_000))
        val first = assertNotNull(client.awaitKeksNotify(1_000))
        val second = assertNotNull(client.awaitKeksNotify(1_000))
        assertEquals(listOf(G7KeksNotifySource.EXTRA_DATA, G7KeksNotifySource.AUTHENTICATION), listOf(first.source, second.source))
        assertContentEquals(byteArrayOf(1), first.payload)
        assertContentEquals(byteArrayOf(4), second.payload)
        assertNull(client.awaitControlNotify(20))
    }

    @Test
    fun `data of an old link is not read on the next one`() {
        connect()
        client.enableControlIndications()
        sensor.link.send(CONTROL, byteArrayOf(1))
        client.disconnect()
        connect()
        client.enableControlIndications()

        assertNull(client.awaitControlNotify(100))
        sensor.link.send(CONTROL, byteArrayOf(2))
        assertContentEquals(byteArrayOf(2), client.awaitControlNotify(1_000))
    }

    @Test
    fun `ExtraData goes in pieces of 20 bytes without a response and the rest with one`() {
        connect()
        val message = ByteArray(45) { it.toByte() }
        pauses.clear()

        client.writeExtraData(message)
        client.writeAuthentication(byteArrayOf(1))
        client.writeControl(byteArrayOf(2))

        val writes = sensor.writes.value
        assertEquals(listOf(EXTRA_DATA, EXTRA_DATA, EXTRA_DATA, AUTHENTICATION, CONTROL), writes.map { it.first })
        assertEquals(listOf(20, 20, 5, 1, 1), writes.map { it.second.size })
        assertContentEquals(message, writes.take(3).fold(ByteArray(0)) { all, write -> all + write.second })
        assertEquals(List(3) { WriteType.WITHOUT_RESPONSE } + List(2) { WriteType.WITH_RESPONSE }, writes.map { it.third })
        assertEquals(listOf(40L, 40L, 500L), pauses)
    }

    @Test
    fun `a link that the sensor ends gives its status and ends a wait at once`() {
        connect()
        client.enableControlIndications()
        val start = TimeSource.Monotonic.markNow()
        val drop = CoroutineScope(Dispatchers.Default).async {
            delay(50.milliseconds)
            sensor.link.send(CONTROL, byteArrayOf(9))
            sensor.link.drop(19)
        }

        // What came before the end is still read.
        assertContentEquals(byteArrayOf(9), client.awaitControlNotify(20_000))
        assertNull(client.awaitControlNotify(20_000))

        runBlocking { drop.await() }
        assertTrue(start.elapsedNow() < 10.seconds)
        assertFalse(client.isConnected())
        assertEquals(19, client.lastLinkDownStatus())
        assertFailsWith<IllegalStateException> { client.writeControl(byteArrayOf(1)) }
    }

    @Test
    fun `the status of an old link is gone after the next connect`() {
        connect()
        sensor.link.drop(19)
        assertEquals(19, client.lastLinkDownStatus())

        connect()

        assertNull(client.lastLinkDownStatus())
    }

    @Test
    fun `a sensor that does not answer fails the connect and can be connected later`() {
        sensor.answers = false
        assertFailsWith<IllegalStateException> { G7CentralGattClient(central, profile.copy(connectTimeoutMs = 100), pause = {}).connect(ADDRESS, autoConnect = false) }
        assertFalse(client.isConnected())

        sensor.answers = true
        connect()
        assertTrue(client.isConnected())
    }

    @Test
    fun `a sensor with no Authentication is not kept connected`() {
        sensor.services = GattServices(sensor.services.characteristics - AUTHENTICATION)

        assertFailsWith<IllegalStateException> { connect() }

        assertFalse(client.isConnected())
        assertFalse(sensor.link.isUp)
    }

    @Test
    fun `a refused subscription ends the connect and closes the link`() {
        sensor.refusesSubscription = AUTHENTICATION

        assertFailsWith<IllegalStateException> { connect() }

        assertFalse(sensor.link.isUp)
    }

    @Test
    fun `a disconnect ends a connect that waits for the sensor`() {
        sensor.answers = false
        val slow = G7CentralGattClient(central, profile.copy(connectTimeoutMs = 60_000), pause = {})
        val start = TimeSource.Monotonic.markNow()
        val connecting = CoroutineScope(Dispatchers.Default).async { runCatching { slow.connect(ADDRESS, autoConnect = false) } }
        runBlocking { delay(200.milliseconds) }

        slow.disconnect()

        assertTrue(runBlocking { withTimeout(10.seconds) { connecting.await() } }.isFailure)
        assertTrue(start.elapsedNow() < 20.seconds)
        assertFalse(slow.isConnected())
    }

    @Test
    fun `the login notifications are off while the bond is made`() {
        connect()
        val gate = CompletableDeferred<Unit>().also { sensor.bondGate = it }
        val bonding = CoroutineScope(Dispatchers.Default).async { client.bond(10_000) }

        eventually(sensor.log) { it.takeLast(2).toSet() == setOf("off extra", "off auth") }
        assertFalse(client.isBonded())
        gate.complete(Unit)

        assertTrue(runBlocking { withTimeout(10.seconds) { bonding.await() } })
        assertTrue(client.isBonded())
        assertEquals(listOf("bonded", "on extra", "on auth"), sensor.log.value.takeLast(3))
        sensor.link.send(AUTHENTICATION, byteArrayOf(5))
        assertContentEquals(byteArrayOf(5), client.awaitKeksNotify(1_000)?.payload)
    }

    @Test
    fun `a sensor that is bonded is not bonded again`() {
        connect()
        assertTrue(client.bond(5_000))
        sensor.log.value = emptyList()

        assertTrue(client.bond(5_000))

        assertEquals(emptyList(), sensor.log.value)
    }

    @Test
    fun `a link that ends while the bond is made ends the wait for it`() {
        connect()
        sensor.bondGate = CompletableDeferred()
        val start = TimeSource.Monotonic.markNow()
        val bonding = CoroutineScope(Dispatchers.Default).async { client.bond(60_000) }
        eventually(sensor.log) { "off auth" in it }

        sensor.link.drop(19)

        assertFalse(runBlocking { withTimeout(10.seconds) { bonding.await() } })
        assertTrue(start.elapsedNow() < 20.seconds)
    }

    @Test
    fun `the bond can be removed between two links`() {
        assertFalse(client.removeBond())
        connect()
        assertTrue(client.bond(5_000))
        client.disconnect()

        assertTrue(client.removeBond())

        assertFalse(client.isBonded())
        assertEquals(BondState.NONE, runBlocking { central.bonding.bondState(sensor.device).first() })
    }

    private companion object {

        const val ADDRESS = "AA:BB:CC:DD:EE:01"
    }
}
