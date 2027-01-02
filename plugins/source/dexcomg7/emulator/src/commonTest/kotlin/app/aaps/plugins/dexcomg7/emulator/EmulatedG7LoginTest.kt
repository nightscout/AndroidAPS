package app.aaps.plugins.dexcomg7.emulator

import app.aaps.plugins.dexcomg7.driver.G7DisplaySlot
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.gatt.G7KeksNotify
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCerts
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.plugins.dexcomg7.driver.parse.G7EGlucoseTx
import app.aaps.plugins.dexcomg7.driver.session.AuthResult
import app.aaps.plugins.dexcomg7.driver.session.G7SessionAuthKeks
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/** The driver's own login against the emulated sensor's side of it. */
class EmulatedG7LoginTest {

    private val time = TestClock()
    private val phone = TestPhone()
    private val platform = EmulatedG7Platform(phone, time.clock)
    private val sensor = platform.sensors.unpaired(G7SensorKind.RUNNING)
    private val client = platform.testClient()
    private val certs = G7PairingCertsStore(platform.sensorPrefs(G7PairingCertsStore.PREFS_FILE)).load()

    /** @param onAnswer called after each answer of the sensor, before the login reads it */
    private fun login(
        key: ByteArray? = null,
        code: String = sensor.code,
        certs: G7PairingCerts? = this.certs,
        slot: G7DisplaySlot = G7DisplaySlot.PHONE,
        onAnswer: () -> Unit = {},
    ): AuthResult {
        client.connect(sensor.address, autoConnect = false)
        val link = object : G7GattClient by client {
            override fun awaitKeksNotify(timeoutMs: Long): G7KeksNotify? = client.awaitKeksNotify(timeoutMs)?.also { onAnswer() }
        }
        return G7SessionAuthKeks(link, displaySlot = slot) { certs }.authenticate(code, key)
    }

    /** A full login of a sensor that may be paired already. */
    private fun loginAgain(): AuthResult {
        if (sensor.paired) nextReading()
        return login()
    }

    /** The sensor is on the air again with a new reading. */
    private fun nextReading() {
        client.disconnect()
        // A reading at the moment of the last one would be the one that the phone has already.
        time.nowMs += 1.seconds.inWholeMilliseconds
        sensor.readNow()
        time.nowMs += 3.seconds.inWholeMilliseconds
    }

    private fun G7GattClient.glucose(): ByteArray? {
        enableControlIndications()
        writeControl(G7EGlucoseTx.requestShort())
        return awaitControlNotify(1_000)
    }

    @Test
    fun `the first pairing needs the certificates and makes a bond`() {
        val result = login()

        assertEquals("keks_ok", result.message)
        assertEquals(16, result.sharedKey?.size)
        assertTrue(sensor.paired)
        assertTrue(client.isBonded())
        assertNotNull(client.glucose())
    }

    @Test
    fun `a paired sensor takes the saved key`() {
        val key = login().sharedKey
        nextReading()

        assertTrue(login(key).ok)
        assertNotNull(client.glucose())
    }

    @Test
    fun `without certificates the sensor is not paired`() {
        val result = login(certs = null)

        assertTrue(result.certsMissing)
        assertFalse(sensor.paired)
    }

    /** Issue 5958: the sensor took the key and said "not bonded", and the phone had no certificates. */
    @Test
    fun `a running sensor that wants a new bond keeps its key until the certificates are here`() {
        val key = login().sharedKey
        assertTrue(client.removeBond())
        nextReading()

        val stopped = login(key, certs = null)
        assertTrue(stopped.certsMissing)
        assertFalse(stopped.invalidateSharedKey)
        assertFalse(stopped.refusedBySensor)
        nextReading()

        assertTrue(login(key).ok)
        assertTrue(client.isBonded())
        assertNotNull(client.glucose())
    }

    @Test
    fun `a wrong code is refused and the sensor can be paired after it`() {
        val refused = login(code = "1234")

        assertFalse(refused.ok)
        assertTrue(refused.refusedBySensor)
        assertFalse(sensor.paired)

        client.disconnect()
        assertTrue(login().ok)
    }

    @Test
    fun `a second sensor with the same code does not disturb a first pairing`() {
        val second = EmulatedG7LoginTest()
        assertEquals(sensor.code, second.sensor.code)
        var step = 0

        while (true) {
            val first = EmulatedG7LoginTest()
            var steps = 0
            val result = first.login(onAnswer = { if (steps++ == step) assertTrue(second.loginAgain().ok) })

            assertTrue(result.ok, "the second login came in after answer $step: ${result.message}")
            if (++step >= steps) break
        }
        assertTrue(step > 10)
    }

    @Test
    fun `a second sensor with the same code does not cost the first one its saved key`() {
        val second = EmulatedG7LoginTest()
        val key = login().sharedKey
        nextReading()
        var steps = 0

        val result = login(key, onAnswer = { if (steps++ == 0) assertTrue(second.login().ok) })

        assertEquals("keks_ok", result.message)
        assertFalse(result.refusedSavedKey)
        assertContentEquals(key, result.sharedKey)
    }

    @Test
    fun `a sensor that forgot the phone works again after the phone's bond is removed`() {
        val key = login().sharedKey
        sensor.forgetPhone()

        // As in the field logs: the saved key is refused, a full login is accepted, and the first request ends the link.
        nextReading()
        val refused = login(key)
        assertTrue(refused.refusedSavedKey)
        nextReading()
        assertTrue(login().ok)
        assertNull(client.glucose())
        assertFalse(client.isConnected())
        assertEquals(19, client.lastLinkDownStatus())

        assertTrue(client.removeBond())
        nextReading()
        assertTrue(login().ok)
        assertNotNull(client.glucose())
    }

    @Test
    fun `the sensor closes a quiet link and is silent until its next reading`() {
        login()
        assertNotNull(client.glucose())

        time.nowMs += 4.seconds.inWholeMilliseconds
        assertNull(client.awaitControlNotify(20_000))
        assertFalse(client.isConnected())
        assertEquals(19, client.lastLinkDownStatus())
        assertFailsWith<IllegalStateException> { client.writeControl(G7EGlucoseTx.requestShort()) }
        assertFailsWith<IllegalStateException> { client.connect(sensor.address, autoConnect = false) }

        // A connect that waits long enough gets the sensor at its next reading.
        val connecting = CoroutineScope(Dispatchers.Default).async { client.connect(sensor.address, autoConnect = true) }
        runBlocking {
            delay(200)
            assertFalse(client.isConnected())
            time.nowMs += 5.minutes.inWholeMilliseconds - 1.seconds.inWholeMilliseconds
            connecting.await()
        }
        assertTrue(client.isConnected())
    }

    @Test
    fun `a sensor out of range loses the link`() {
        login()
        sensor.inRange = false

        client.awaitLinkEnd()
        assertFalse(client.isConnected())
        assertEquals(8, client.lastLinkDownStatus())
    }

    @Test
    fun `a client that paired in one slot gets no other slot of that sensor`() {
        assertTrue(login().ok)
        nextReading()

        val refused = login(slot = G7DisplaySlot.WATCH)

        // As on real sensors: no AuthStatus, the sensor closes the link right after the request for the slot.
        assertFalse(refused.ok)
        assertFalse(refused.refusedBySensor)
        assertFalse(client.isConnected())
        assertEquals(257, client.lastLinkDownStatus())
        nextReading()
        assertTrue(login().ok)
        assertNotNull(client.glucose())
    }

    @Test
    fun `removing the bond on the phone does not free the slot`() {
        assertTrue(login().ok)
        assertTrue(client.removeBond())
        nextReading()

        assertFalse(login(slot = G7DisplaySlot.WATCH).ok)
        assertEquals(257, client.lastLinkDownStatus())
    }

    @Test
    fun `the slot of the phone is kept over an app restart`() {
        assertTrue(login().ok)

        val after = EmulatedG7Platform(phone, time.clock).sensors.all.single { it.address == sensor.address }

        assertFalse(after.refusesSlot(G7DisplaySlot.PHONE.code))
        assertTrue(after.refusesSlot(G7DisplaySlot.WATCH.code))
    }
}
