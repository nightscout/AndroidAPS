package app.aaps.plugins.dexcomg7.emulator

import app.aaps.plugins.dexcomg7.driver.G7DisplaySlot
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.gatt.G7KeksNotify
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCerts
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.plugins.dexcomg7.driver.parse.G7EGlucoseTx
import app.aaps.plugins.dexcomg7.driver.session.AuthResult
import app.aaps.plugins.dexcomg7.driver.session.G7SessionAuthKeks
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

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

        assertThat(result.message).isEqualTo("keks_ok")
        assertThat(result.sharedKey).hasLength(16)
        assertThat(sensor.paired).isTrue()
        assertThat(client.isBonded()).isTrue()
        assertThat(client.glucose()).isNotNull()
    }

    @Test
    fun `a paired sensor takes the saved key`() {
        val key = login().sharedKey
        nextReading()

        assertThat(login(key).ok).isTrue()
        assertThat(client.glucose()).isNotNull()
    }

    @Test
    fun `without certificates the sensor is not paired`() {
        val result = login(certs = null)

        assertThat(result.certsMissing).isTrue()
        assertThat(sensor.paired).isFalse()
    }

    @Test
    fun `a wrong code is refused and the sensor can be paired after it`() {
        val refused = login(code = "1234")

        assertThat(refused.ok).isFalse()
        assertThat(refused.refusedBySensor).isTrue()
        assertThat(sensor.paired).isFalse()

        client.disconnect()
        assertThat(login().ok).isTrue()
    }

    @Test
    fun `a second sensor with the same code does not disturb a first pairing`() {
        val second = EmulatedG7LoginTest()
        assertThat(second.sensor.code).isEqualTo(sensor.code)
        var step = 0

        while (true) {
            val first = EmulatedG7LoginTest()
            var steps = 0
            val result = first.login(onAnswer = { if (steps++ == step) assertThat(second.loginAgain().ok).isTrue() })

            assertWithMessage("the second login came in after answer $step: ${result.message}").that(result.ok).isTrue()
            if (++step >= steps) break
        }
        assertThat(step).isGreaterThan(10)
    }

    @Test
    fun `a second sensor with the same code does not cost the first one its saved key`() {
        val second = EmulatedG7LoginTest()
        val key = login().sharedKey
        nextReading()
        var steps = 0

        val result = login(key, onAnswer = { if (steps++ == 0) assertThat(second.login().ok).isTrue() })

        assertThat(result.message).isEqualTo("keks_ok")
        assertThat(result.refusedSavedKey).isFalse()
        assertThat(result.sharedKey).isEqualTo(key)
    }

    @Test
    fun `a sensor that forgot the phone works again after the phone's bond is removed`() {
        val key = login().sharedKey
        sensor.forgetPhone()

        // As in the field logs: the saved key is refused, a full login is accepted, and the first request ends the link.
        nextReading()
        val refused = login(key)
        assertThat(refused.refusedSavedKey).isTrue()
        nextReading()
        assertThat(login().ok).isTrue()
        assertThat(client.glucose()).isNull()
        assertThat(client.isConnected()).isFalse()
        assertThat(client.lastLinkDownStatus()).isEqualTo(19)

        assertThat(client.removeBond()).isTrue()
        nextReading()
        assertThat(login().ok).isTrue()
        assertThat(client.glucose()).isNotNull()
    }

    @Test
    fun `the sensor closes a quiet link and is silent until its next reading`() {
        login()
        assertThat(client.glucose()).isNotNull()

        time.nowMs += 4.seconds.inWholeMilliseconds
        assertThat(client.awaitControlNotify(20_000)).isNull()
        assertThat(client.isConnected()).isFalse()
        assertThat(client.lastLinkDownStatus()).isEqualTo(19)
        assertThrows<IllegalStateException> { client.writeControl(G7EGlucoseTx.requestShort()) }
        assertThrows<IllegalStateException> { client.connect(sensor.address, autoConnect = false) }

        // A connect that waits long enough gets the sensor at its next reading.
        val connecting = CoroutineScope(Dispatchers.Default).async { client.connect(sensor.address, autoConnect = true) }
        runBlocking {
            delay(200)
            assertThat(client.isConnected()).isFalse()
            time.nowMs += 5.minutes.inWholeMilliseconds - 1.seconds.inWholeMilliseconds
            connecting.await()
        }
        assertThat(client.isConnected()).isTrue()
    }

    @Test
    fun `a sensor out of range loses the link`() {
        login()
        sensor.inRange = false

        client.awaitLinkEnd()
        assertThat(client.isConnected()).isFalse()
        assertThat(client.lastLinkDownStatus()).isEqualTo(8)
    }

    @Test
    fun `a client that paired in one slot gets no other slot of that sensor`() {
        assertThat(login().ok).isTrue()
        nextReading()

        val refused = login(slot = G7DisplaySlot.WATCH)

        // As on real sensors: no AuthStatus, the sensor closes the link right after the request for the slot.
        assertThat(refused.ok).isFalse()
        assertThat(refused.refusedBySensor).isFalse()
        assertThat(client.isConnected()).isFalse()
        assertThat(client.lastLinkDownStatus()).isEqualTo(257)
        nextReading()
        assertThat(login().ok).isTrue()
        assertThat(client.glucose()).isNotNull()
    }

    @Test
    fun `removing the bond on the phone does not free the slot`() {
        assertThat(login().ok).isTrue()
        assertThat(client.removeBond()).isTrue()
        nextReading()

        assertThat(login(slot = G7DisplaySlot.WATCH).ok).isFalse()
        assertThat(client.lastLinkDownStatus()).isEqualTo(257)
    }

    @Test
    fun `the slot of the phone is kept over an app restart`() {
        assertThat(login().ok).isTrue()

        val after = EmulatedG7Platform(phone, time.clock).sensors.all.single { it.address == sensor.address }

        assertThat(after.refusesSlot(G7DisplaySlot.PHONE.code)).isFalse()
        assertThat(after.refusesSlot(G7DisplaySlot.WATCH.code)).isTrue()
    }
}
