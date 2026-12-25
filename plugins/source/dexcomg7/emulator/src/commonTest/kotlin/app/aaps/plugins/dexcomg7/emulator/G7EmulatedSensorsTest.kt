package app.aaps.plugins.dexcomg7.emulator

import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot
import app.aaps.plugins.dexcomg7.driver.identity.G7Gs1ApplicatorParser
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrateRx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationBoundsRx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.driver.parse.G7ExtendedVersionRx
import app.aaps.plugins.dexcomg7.driver.parse.G7GlucoseParser
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The sensors near the phone: which are offered, when they advertise, what they answer, what is saved. */
class G7EmulatedSensorsTest {

    private val time = TestClock()
    private val phone = TestPhone()
    private val sensors = EmulatedG7Platform(phone, time.clock).sensors

    private fun heard() = sensors.central.devices.mapNotNull { it.advertisement()?.name }

    private fun pair(sensor: G7EmulatedSensor) {
        sensor.bond()
        sensor.keepKey(slot = 2, key = ByteArray(16) { 7 })
    }

    private fun pass(ms: Long) {
        time.nowMs += ms
    }

    @Test
    fun `one new sensor of each kind is always near`() {
        assertEquals(listOf("DX021001", "DX022001", "DX023001"), heard().sorted())
        assertEquals("1001", sensors.unpaired(G7SensorKind.NEW).code)
        assertEquals("2001", sensors.unpaired(G7SensorKind.RUNNING).code)

        pair(sensors.unpaired(G7SensorKind.RUNNING))

        assertEquals(listOf("DX021001", "DX022001", "DX022002", "DX023001"), sensors.all.map { it.name }.sorted())
        assertEquals(4, sensors.all.map { it.address }.toSet().size)
        // The code is read from the list of sensors
        sensors.all.forEach { assertTrue(it.name.endsWith(it.code)) }
    }

    /** The start wizard reads it as a scanned applicator, and finds the sensor by the serial number in it. */
    @Test
    fun `the applicator code holds the code and the serial number the sensor advertises`() {
        sensors.all.forEach { sensor ->
            val identity = requireNotNull(G7Gs1ApplicatorParser.parse(sensor.applicatorCode)) { sensor.applicatorCode }
            assertEquals(sensor.code, identity.pin)
            assertEquals(sensor.serial, identity.serial)
            val heard = sensors.central.devices.single { it.device.value == sensor.address }.advertisement()!!
            val serialCrc = G7AdvSlot.serialCrc16(heard.manufacturerData[G7AdvSlot.DEXCOM_COMPANY_ID])
            assertTrue(G7AdvSlot.matchesSerialCrc(serialCrc, identity.serial))
        }
    }

    @Test
    fun `a paired sensor advertises only for a short time after each reading`() {
        val sensor = sensors.unpaired(G7SensorKind.RUNNING)
        pair(sensor)

        assertFalse(sensor.name in heard())
        pass(3.seconds.inWholeMilliseconds)
        assertContains(heard(), sensor.name)
        pass(30.seconds.inWholeMilliseconds)
        assertFalse(sensor.name in heard())
        pass(5.minutes.inWholeMilliseconds - 30.seconds.inWholeMilliseconds)
        assertContains(heard(), sensor.name)

        sensor.inRange = false
        assertFalse(sensor.name in heard())
    }

    @Test
    fun `a new sensor warms up for 62 minutes and then gives readings`() {
        val sensor = sensors.unpaired(G7SensorKind.NEW)
        pair(sensor)

        val warming = G7GlucoseParser.parseControlPacket(G7SensorMessages.glucose(sensor), time.nowMs)!!
        assertEquals(G7CalibrationState.WarmingUp, warming.calibration)
        assertNull(warming.sample)
        assertEquals(60, warming.sessionAgeSeconds)

        pass(60.minutes.inWholeMilliseconds)
        assertEquals(G7CalibrationState.WarmingUp, G7GlucoseParser.parseControlPacket(G7SensorMessages.glucose(sensor), time.nowMs)!!.calibration)
        pass(1.minutes.inWholeMilliseconds)
        val running = G7GlucoseParser.parseControlPacket(G7SensorMessages.glucose(sensor), time.nowMs)!!
        assertEquals(G7CalibrationState.Ok, running.calibration)
        assertTrue(running.sample!!.mgdl in 70.0..170.0)
    }

    @Test
    fun `an expired sensor says so and is taken away a day later`() {
        val sensor = sensors.unpaired(G7SensorKind.RUNNING)
        pair(sensor)
        pass(8.days.inWholeMilliseconds)

        val expired = G7GlucoseParser.parseControlPacket(G7SensorMessages.glucose(sensor), time.nowMs)!!
        assertEquals(G7CalibrationState.SensorExpired, expired.calibration)
        assertNull(expired.sample)

        pass(25.hours.inWholeMilliseconds)
        assertEquals(listOf("DX021001", "DX022002", "DX023001"), EmulatedG7Platform(phone, time.clock).sensors.all.map { it.name }.sorted())
    }

    @Test
    fun `readings are five minutes apart and a reading on request starts a new count`() {
        val sensor = sensors.unpaired(G7SensorKind.RUNNING)
        pair(sensor)
        pass(7.minutes.inWholeMilliseconds)
        sensor.readNow()
        pass(6.minutes.inWholeMilliseconds)

        val pairedAt = time.nowMs - 13.minutes.inWholeMilliseconds
        val ages = sensor.history(fromAgeSeconds = 0, toAgeSeconds = sensor.ageSeconds()).map { (it.atMs - pairedAt).toInt() / 60_000 }

        assertEquals(listOf(-5, 0, 5, 7, 12), ages.takeLast(5))
        // The readings of the warm-up are not given out: 27 minutes are 6 readings.
        assertEquals(3 * 288 + 4 - 6, ages.size)
    }

    @Test
    fun `a calibration moves the readings after it and the sensor is done with it at its next reading`() {
        val sensor = sensors.unpaired(G7SensorKind.RUNNING)
        pair(sensor)
        pass(1.minutes.inWholeMilliseconds)
        val before = sensor.lastReading()!!.glucoseMgdl

        assertTrue(sensor.calibrate(glucoseMgdl = before + 20, atAgeSeconds = sensor.ageSeconds()))
        val state = G7CalibrationBoundsRx.parse(G7SensorMessages.calibrationState(sensor))!!
        assertTrue(state.matches(before + 20, sensor.ageSeconds()))
        assertEquals(G7CalibrationBoundsRx.Processing.IN_PROGRESS, state.processing)
        assertEquals(before, sensor.lastReading()!!.glucoseMgdl)

        pass(5.minutes.inWholeMilliseconds)
        assertTrue(sensor.lastReading()!!.glucoseMgdl - before in 14..26)
        assertEquals(G7CalibrationBoundsRx.Processing.COMPLETE_HIGH, G7CalibrationBoundsRx.parse(G7SensorMessages.calibrationState(sensor))!!.processing)

        sensor.refusesCalibrations = true
        assertFalse(sensor.calibrate(glucoseMgdl = 100, atAgeSeconds = sensor.ageSeconds()))
    }

    @Test
    fun `a calibration does not change a reading the sensor has given out`() {
        val sensor = sensors.unpaired(G7SensorKind.RUNNING)
        pair(sensor)
        pass(4.minutes.inWholeMilliseconds)
        val bloodAt = sensor.ageSeconds()
        pass(2.minutes.inWholeMilliseconds)
        val given = sensor.lastReading()!!.glucoseMgdl

        assertTrue(sensor.calibrate(glucoseMgdl = given + 20, atAgeSeconds = bloodAt))

        assertEquals(given, sensor.lastReading()!!.glucoseMgdl)
    }

    @Test
    fun `the driver can read the answers without a state of their own`() {
        assertEquals(G7CalibrateRx.Outcome.ACCEPTED, G7CalibrateRx.parse(G7SensorMessages.calibration(taken = true))!!.outcome())
        assertEquals(G7CalibrateRx.Outcome.REFUSED, G7CalibrateRx.parse(G7SensorMessages.calibration(taken = false))!!.outcome())
        for (kind in G7SensorKind.entries) {
            val info = G7ExtendedVersionRx.parse(G7SensorMessages.sensorInfo(kind))!!
            assertEquals(kind.sessionSeconds.toLong(), info.sessionLengthSeconds)
            assertEquals(kind.warmupSeconds, info.warmupSeconds)
        }
    }

    @Test
    fun `the sensors are the same after an app restart and the real sensor's files are not touched`() {
        val sensor = sensors.unpaired(G7SensorKind.RUNNING)
        pair(sensor)
        sensor.calibrate(glucoseMgdl = 150, atAgeSeconds = sensor.ageSeconds())

        val after = EmulatedG7Platform(phone, time.clock).sensors

        assertEquals(sensors.all.map { it.saved }, after.all.map { it.saved })
        assertTrue(phone.files.keys.all { it.startsWith("emulated_") })
    }

    @Test
    fun `sensors that cannot be read start again`() {
        phone.sensorPrefs("emulated_dexcom_g7_sensors").edit { putString("sensors", "[{\"kind\":\"OTHER\"}]") }

        assertEquals(listOf("DX021001", "DX022001", "DX023001"), EmulatedG7Platform(phone, time.clock).sensors.all.map { it.name }.sorted())
    }

    @Test
    fun `an expired sensor says it failed and keeps its five minute rhythm and is not taken away`() {
        val sensor = sensors.unpaired(G7SensorKind.EXPIRED)
        pair(sensor)

        val answer = G7GlucoseParser.parseControlPacket(G7SensorMessages.glucose(sensor), time.nowMs)!!
        assertEquals(G7CalibrationState.SensorFailed7, answer.calibration)
        assertNull(answer.sample)
        assertTrue(sensor.ageSeconds() > G7SensorKind.EXPIRED.sessionSeconds)

        // As the real expired ones: on the air again at the next reading, also weeks later.
        pass(40.days.inWholeMilliseconds)
        pass(5.minutes.inWholeMilliseconds - (time.nowMs - sensor.lastReading()!!.atMs) + 3.seconds.inWholeMilliseconds)
        assertContains(heard(), sensor.name)
        assertContains(EmulatedG7Platform(phone, time.clock).sensors.all.map { it.name }, sensor.name)
    }
}
