package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.source.emulator.EmulatedCgmAlarm
import app.aaps.core.interfaces.source.emulator.EmulatedCgmRequest
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrateTx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.driver.parse.G7EGlucoseTx
import app.aaps.plugins.dexcomg7.driver.parse.G7GlucoseParser
import app.aaps.plugins.dexcomg7.driver.parse.G7GlucoseParser.ParsedEgv
import app.aaps.plugins.dexcomg7.driver.session.G7SessionAuthKeks
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The test hooks of the emulated sensors, as a phone on a link finds them. */
class G7EmulatorControlTest {

    private val time = TestClock()
    private val phone = TestPhone()
    private val platform = EmulatedG7Platform(phone, time.clock)
    private val control = platform.control
    private val client = platform.testClient()
    private val certs = G7PairingCertsStore(platform.sensorPrefs(G7PairingCertsStore.PREFS_FILE)).load()

    private fun pair(kind: G7SensorKind = G7SensorKind.RUNNING): ByteArray {
        val sensor = platform.sensors.unpaired(kind)
        client.disconnect()
        client.connect(sensor.address, autoConnect = false)
        val key = G7SessionAuthKeks(client) { certs }.authenticate(sensor.code, null).sharedKey
        client.enableControlIndications()
        return checkNotNull(key)
    }

    /** The next link of the phone that has paired with [key], at a new reading. */
    private fun linkAgain(key: ByteArray) {
        client.disconnect()
        // A reading at the moment of the last one would be the one that the phone has already.
        time.nowMs += 1.seconds.inWholeMilliseconds
        assertThat(control.readNow()).isTrue()
        time.nowMs += 3.seconds.inWholeMilliseconds
        val sensor = platform.sensors.all.single { it.paired }
        client.connect(sensor.address, autoConnect = false)
        assertThat(G7SessionAuthKeks(client) { certs }.authenticate(sensor.code, key).ok).isTrue()
        client.enableControlIndications()
    }

    private fun reading(): ParsedEgv? {
        client.writeControl(G7EGlucoseTx.requestShort())
        return client.awaitControlNotify(1_000)?.let { G7GlucoseParser.parseControlPacket(it, time.nowMs) }
    }

    @Test
    fun `the last reading is as old as the test wants, so the next one comes soon`() {
        assertThat(control.setAgeOfLastReading(4.minutes.inWholeMilliseconds)).isTrue()
        pair()

        val age = time.nowMs - control.state().readings.last().atMs
        assertThat(age).isAtLeast(4.minutes.inWholeMilliseconds)
        assertThat(reading()!!.sample!!.timestampMs).isWithin(1_000).of(control.state().readings.last().atMs)

        val before = control.state().readings.size
        time.nowMs += 5.minutes.inWholeMilliseconds - age
        assertThat(control.state().readings).hasSize(before + 1)
    }

    @Test
    fun `a lost answer keeps the link, and only the next one is lost`() {
        val key = pair()
        assertThat(control.loseAnswer(EmulatedCgmRequest.READING)).isTrue()

        assertThat(reading()).isNull()
        assertThat(client.isConnected()).isTrue()

        linkAgain(key)
        assertThat(reading()!!.sample).isNotNull()
    }

    @Test
    fun `a link that breaks at a calibration does not tell that the sensor took it`() {
        pair()
        assertThat(control.breakLinkAt(EmulatedCgmRequest.CALIBRATION)).isTrue()

        client.writeControl(G7CalibrateTx.build(glucoseMgdl = 130, dexTimeSeconds = platform.sensors.all.single { it.paired }.ageSeconds()))

        assertThat(client.awaitControlNotify(1_000)).isNull()
        assertThat(client.isConnected()).isFalse()
        assertThat(control.state().calibrations).containsExactly(130)
    }

    @Test
    fun `a calibration the sensor refuses is not kept`() {
        pair()
        control.refuseCalibrations(true)

        client.writeControl(G7CalibrateTx.build(glucoseMgdl = 130, dexTimeSeconds = platform.sensors.all.single { it.paired }.ageSeconds()))

        assertThat(client.awaitControlNotify(1_000)).isNotNull()
        assertThat(control.state().calibrations).isEmpty()
    }

    @Test
    fun `a sensor with a problem reports it and no value, until the problem is over`() {
        pair()
        assertThat(control.raise(EmulatedCgmAlarm.SENSOR_PROBLEM)).isTrue()
        val problem = reading()!!
        assertThat(problem.calibration).isEqualTo(G7CalibrationState.Errors)
        assertThat(problem.sample).isNull()

        assertThat(control.drop(EmulatedCgmAlarm.SENSOR_PROBLEM)).isTrue()
        assertThat(reading()!!.sample).isNotNull()

        control.raise(EmulatedCgmAlarm.SENSOR_FAILED)
        assertThat(reading()!!.calibration.sensorFailed()).isTrue()
        assertThat(control.drop(EmulatedCgmAlarm.SENSOR_FAILED)).isFalse()
        assertThat(reading()!!.calibration.sensorFailed()).isTrue()
    }

    @Test
    fun `a glucose the test sets holds from now on, also after an app restart`() {
        val key = pair()
        val before = control.state().readings
        time.nowMs += 1.minutes.inWholeMilliseconds
        control.setGlucose(50)
        linkAgain(key)

        assertThat(control.state().readings.dropLast(1)).isEqualTo(before)
        assertThat(reading()!!.sample!!.mgdl).isEqualTo(50.0)
        assertThat(control.saveState()).isTrue()
        assertThat(EmulatedG7Platform(phone, time.clock).control.state().readings).isEqualTo(control.state().readings)

        control.setGlucose(null)
        assertThat(control.state().readings.last().mgdl).isNotEqualTo(50)
    }

    @Test
    fun `the hooks act on the sensor that was paired last, and links are not pairings`() {
        val key = pair()
        linkAgain(key)
        assertThat(control.state().links).isEqualTo(2)
        assertThat(control.state().pairings).isEqualTo(1)
        val first = control.state().insertedAtMs

        time.nowMs += 1.minutes.inWholeMilliseconds
        pair(G7SensorKind.NEW)

        assertThat(control.state().insertedAtMs).isGreaterThan(first)
        assertThat(control.state().readings).isEmpty()
        assertThat(control.state().links).isEqualTo(1)
    }

    @Test
    fun `out of range there is no link`() {
        pair()
        control.setOutOfRange(true)
        client.awaitLinkEnd()
        assertThat(client.isConnected()).isFalse()

        control.setOutOfRange(false)
        control.readNow()
        time.nowMs += 3.seconds.inWholeMilliseconds
        client.connect(platform.sensors.all.single { it.paired }.address, autoConnect = false)
        assertThat(client.isConnected()).isTrue()
    }
}
