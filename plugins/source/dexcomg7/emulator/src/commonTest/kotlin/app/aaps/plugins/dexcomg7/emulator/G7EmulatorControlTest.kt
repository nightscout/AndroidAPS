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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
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
        assertTrue(control.readNow())
        time.nowMs += 3.seconds.inWholeMilliseconds
        val sensor = platform.sensors.all.single { it.paired }
        client.connect(sensor.address, autoConnect = false)
        assertTrue(G7SessionAuthKeks(client) { certs }.authenticate(sensor.code, key).ok)
        client.enableControlIndications()
    }

    private fun reading(): ParsedEgv? {
        client.writeControl(G7EGlucoseTx.requestShort())
        return client.awaitControlNotify(1_000)?.let { G7GlucoseParser.parseControlPacket(it, time.nowMs) }
    }

    @Test
    fun `the last reading is as old as the test wants so the next one comes soon`() {
        assertTrue(control.setAgeOfLastReading(4.minutes.inWholeMilliseconds))
        pair()

        val age = time.nowMs - control.state().readings.last().atMs
        assertTrue(age >= 4.minutes.inWholeMilliseconds)
        assertTrue(abs(reading()!!.sample!!.timestampMs - control.state().readings.last().atMs) <= 1_000)

        val before = control.state().readings.size
        time.nowMs += 5.minutes.inWholeMilliseconds - age
        assertEquals(before + 1, control.state().readings.size)
    }

    @Test
    fun `a lost answer keeps the link and only the next one is lost`() {
        val key = pair()
        assertTrue(control.loseAnswer(EmulatedCgmRequest.READING))

        assertNull(reading())
        assertTrue(client.isConnected())

        linkAgain(key)
        assertNotNull(reading()!!.sample)
    }

    @Test
    fun `a link that breaks at a calibration does not tell that the sensor took it`() {
        pair()
        assertTrue(control.breakLinkAt(EmulatedCgmRequest.CALIBRATION))

        client.writeControl(G7CalibrateTx.build(glucoseMgdl = 130, dexTimeSeconds = platform.sensors.all.single { it.paired }.ageSeconds()))

        assertNull(client.awaitControlNotify(1_000))
        assertFalse(client.isConnected())
        assertEquals(listOf(130), control.state().calibrations)
    }

    @Test
    fun `a calibration the sensor refuses is not kept`() {
        pair()
        control.refuseCalibrations(true)

        client.writeControl(G7CalibrateTx.build(glucoseMgdl = 130, dexTimeSeconds = platform.sensors.all.single { it.paired }.ageSeconds()))

        assertNotNull(client.awaitControlNotify(1_000))
        assertTrue(control.state().calibrations.isEmpty())
    }

    @Test
    fun `a sensor with a problem reports it and no value until the problem is over`() {
        pair()
        assertTrue(control.raise(EmulatedCgmAlarm.SENSOR_PROBLEM))
        val problem = reading()!!
        assertEquals(G7CalibrationState.Errors, problem.calibration)
        assertNull(problem.sample)

        assertTrue(control.drop(EmulatedCgmAlarm.SENSOR_PROBLEM))
        assertNotNull(reading()!!.sample)

        control.raise(EmulatedCgmAlarm.SENSOR_FAILED)
        assertTrue(reading()!!.calibration.sensorFailed())
        assertFalse(control.drop(EmulatedCgmAlarm.SENSOR_FAILED))
        assertTrue(reading()!!.calibration.sensorFailed())
    }

    @Test
    fun `a glucose the test sets holds from now on and after an app restart`() {
        val key = pair()
        val before = control.state().readings
        time.nowMs += 1.minutes.inWholeMilliseconds
        control.setGlucose(50)
        linkAgain(key)

        assertEquals(before, control.state().readings.dropLast(1))
        assertEquals(50.0, reading()!!.sample!!.mgdl)
        assertTrue(control.saveState())
        assertEquals(control.state().readings, EmulatedG7Platform(phone, time.clock).control.state().readings)

        control.setGlucose(null)
        assertNotEquals(50, control.state().readings.last().mgdl)
    }

    @Test
    fun `the hooks act on the sensor that was paired last and links are not pairings`() {
        val key = pair()
        linkAgain(key)
        assertEquals(2, control.state().links)
        assertEquals(1, control.state().pairings)
        val first = control.state().insertedAtMs

        time.nowMs += 1.minutes.inWholeMilliseconds
        pair(G7SensorKind.NEW)

        assertTrue(control.state().insertedAtMs > first)
        assertTrue(control.state().readings.isEmpty())
        assertEquals(1, control.state().links)
    }

    @Test
    fun `out of range there is no link`() {
        pair()
        control.setOutOfRange(true)
        client.awaitLinkEnd()
        assertFalse(client.isConnected())

        control.setOutOfRange(false)
        control.readNow()
        time.nowMs += 3.seconds.inWholeMilliseconds
        client.connect(platform.sensors.all.single { it.paired }.address, autoConnect = false)
        assertTrue(client.isConnected())
    }
}
