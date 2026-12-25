package app.aaps.plugins.dexcomg7.emulator

import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot
import app.aaps.plugins.dexcomg7.driver.identity.G7Gs1ApplicatorParser
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrateRx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationBoundsRx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.driver.parse.G7ExtendedVersionRx
import app.aaps.plugins.dexcomg7.driver.parse.G7GlucoseParser
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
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
        assertThat(heard()).containsExactly("DX021001", "DX022001", "DX023001")
        assertThat(sensors.unpaired(G7SensorKind.NEW).code).isEqualTo("1001")
        assertThat(sensors.unpaired(G7SensorKind.RUNNING).code).isEqualTo("2001")

        pair(sensors.unpaired(G7SensorKind.RUNNING))

        assertThat(sensors.all.map { it.name }).containsExactly("DX021001", "DX022001", "DX022002", "DX023001")
        assertThat(sensors.all.map { it.address }.toSet()).hasSize(4)
        // The code is read from the list of sensors
        sensors.all.forEach { assertThat(it.name).endsWith(it.code) }
    }

    /** The start wizard reads it as a scanned applicator, and finds the sensor by the serial number in it. */
    @Test
    fun `the applicator code holds the code and the serial number the sensor advertises`() {
        sensors.all.forEach { sensor ->
            val identity = requireNotNull(G7Gs1ApplicatorParser.parse(sensor.applicatorCode)) { sensor.applicatorCode }
            assertThat(identity.pin).isEqualTo(sensor.code)
            assertThat(identity.serial).isEqualTo(sensor.serial)
            val heard = sensors.central.devices.single { it.device.value == sensor.address }.advertisement()!!
            val serialCrc = G7AdvSlot.serialCrc16(heard.manufacturerData[G7AdvSlot.DEXCOM_COMPANY_ID])
            assertThat(G7AdvSlot.matchesSerialCrc(serialCrc, identity.serial)).isTrue()
        }
    }

    @Test
    fun `a paired sensor advertises only for a short time after each reading`() {
        val sensor = sensors.unpaired(G7SensorKind.RUNNING)
        pair(sensor)

        assertThat(heard()).doesNotContain(sensor.name)
        pass(3.seconds.inWholeMilliseconds)
        assertThat(heard()).contains(sensor.name)
        pass(30.seconds.inWholeMilliseconds)
        assertThat(heard()).doesNotContain(sensor.name)
        pass(5.minutes.inWholeMilliseconds - 30.seconds.inWholeMilliseconds)
        assertThat(heard()).contains(sensor.name)

        sensor.inRange = false
        assertThat(heard()).doesNotContain(sensor.name)
    }

    @Test
    fun `a new sensor warms up for 62 minutes and then gives readings`() {
        val sensor = sensors.unpaired(G7SensorKind.NEW)
        pair(sensor)

        val warming = G7GlucoseParser.parseControlPacket(G7SensorMessages.glucose(sensor), time.nowMs)!!
        assertThat(warming.calibration).isEqualTo(G7CalibrationState.WarmingUp)
        assertThat(warming.sample).isNull()
        assertThat(warming.sessionAgeSeconds).isEqualTo(60)

        pass(60.minutes.inWholeMilliseconds)
        assertThat(G7GlucoseParser.parseControlPacket(G7SensorMessages.glucose(sensor), time.nowMs)!!.calibration).isEqualTo(G7CalibrationState.WarmingUp)
        pass(1.minutes.inWholeMilliseconds)
        val running = G7GlucoseParser.parseControlPacket(G7SensorMessages.glucose(sensor), time.nowMs)!!
        assertThat(running.calibration).isEqualTo(G7CalibrationState.Ok)
        assertThat(running.sample!!.mgdl).isIn(Range.closed(70.0, 170.0))
    }

    @Test
    fun `an expired sensor says so and is taken away a day later`() {
        val sensor = sensors.unpaired(G7SensorKind.RUNNING)
        pair(sensor)
        pass(8.days.inWholeMilliseconds)

        val expired = G7GlucoseParser.parseControlPacket(G7SensorMessages.glucose(sensor), time.nowMs)!!
        assertThat(expired.calibration).isEqualTo(G7CalibrationState.SensorExpired)
        assertThat(expired.sample).isNull()

        pass(25.hours.inWholeMilliseconds)
        assertThat(EmulatedG7Platform(phone, time.clock).sensors.all.map { it.name }).containsExactly("DX021001", "DX022002", "DX023001")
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

        assertThat(ages.takeLast(5)).containsExactly(-5, 0, 5, 7, 12).inOrder()
        // The readings of the warm-up are not given out: 27 minutes are 6 readings.
        assertThat(ages).hasSize(3 * 288 + 4 - 6)
    }

    @Test
    fun `a calibration moves the readings after it, and the sensor is done with it at its next reading`() {
        val sensor = sensors.unpaired(G7SensorKind.RUNNING)
        pair(sensor)
        pass(1.minutes.inWholeMilliseconds)
        val before = sensor.lastReading()!!.glucoseMgdl

        assertThat(sensor.calibrate(glucoseMgdl = before + 20, atAgeSeconds = sensor.ageSeconds())).isTrue()
        val state = G7CalibrationBoundsRx.parse(G7SensorMessages.calibrationState(sensor))!!
        assertThat(state.matches(before + 20, sensor.ageSeconds())).isTrue()
        assertThat(state.processing).isEqualTo(G7CalibrationBoundsRx.Processing.IN_PROGRESS)
        assertThat(sensor.lastReading()!!.glucoseMgdl).isEqualTo(before)

        pass(5.minutes.inWholeMilliseconds)
        assertThat(sensor.lastReading()!!.glucoseMgdl - before).isIn(Range.closed(14, 26))
        assertThat(G7CalibrationBoundsRx.parse(G7SensorMessages.calibrationState(sensor))!!.processing)
            .isEqualTo(G7CalibrationBoundsRx.Processing.COMPLETE_HIGH)

        sensor.refusesCalibrations = true
        assertThat(sensor.calibrate(glucoseMgdl = 100, atAgeSeconds = sensor.ageSeconds())).isFalse()
    }

    @Test
    fun `a calibration does not change a reading the sensor has given out`() {
        val sensor = sensors.unpaired(G7SensorKind.RUNNING)
        pair(sensor)
        pass(4.minutes.inWholeMilliseconds)
        val bloodAt = sensor.ageSeconds()
        pass(2.minutes.inWholeMilliseconds)
        val given = sensor.lastReading()!!.glucoseMgdl

        assertThat(sensor.calibrate(glucoseMgdl = given + 20, atAgeSeconds = bloodAt)).isTrue()

        assertThat(sensor.lastReading()!!.glucoseMgdl).isEqualTo(given)
    }

    @Test
    fun `the driver can read the answers without a state of their own`() {
        assertThat(G7CalibrateRx.parse(G7SensorMessages.calibration(taken = true))!!.outcome()).isEqualTo(G7CalibrateRx.Outcome.ACCEPTED)
        assertThat(G7CalibrateRx.parse(G7SensorMessages.calibration(taken = false))!!.outcome()).isEqualTo(G7CalibrateRx.Outcome.REFUSED)
        for (kind in G7SensorKind.entries) {
            val info = G7ExtendedVersionRx.parse(G7SensorMessages.sensorInfo(kind))!!
            assertThat(info.sessionLengthSeconds).isEqualTo(kind.sessionSeconds.toLong())
            assertThat(info.warmupSeconds).isEqualTo(kind.warmupSeconds)
        }
    }

    @Test
    fun `the sensors are the same after an app restart, and the real sensor's files are not touched`() {
        val sensor = sensors.unpaired(G7SensorKind.RUNNING)
        pair(sensor)
        sensor.calibrate(glucoseMgdl = 150, atAgeSeconds = sensor.ageSeconds())

        val after = EmulatedG7Platform(phone, time.clock).sensors

        assertThat(after.all.map { it.saved }).isEqualTo(sensors.all.map { it.saved })
        assertThat(phone.files.keys.all { it.startsWith("emulated_") }).isTrue()
    }

    @Test
    fun `sensors that cannot be read start again`() {
        phone.sensorPrefs("emulated_dexcom_g7_sensors").edit { putString("sensors", "[{\"kind\":\"OTHER\"}]") }

        assertThat(EmulatedG7Platform(phone, time.clock).sensors.all.map { it.name }).containsExactly("DX021001", "DX022001", "DX023001")
    }

    @Test
    fun `an expired sensor says it failed, keeps its five minute rhythm and is not taken away`() {
        val sensor = sensors.unpaired(G7SensorKind.EXPIRED)
        pair(sensor)

        val answer = G7GlucoseParser.parseControlPacket(G7SensorMessages.glucose(sensor), time.nowMs)!!
        assertThat(answer.calibration).isEqualTo(G7CalibrationState.SensorFailed7)
        assertThat(answer.sample).isNull()
        assertThat(sensor.ageSeconds()).isGreaterThan(G7SensorKind.EXPIRED.sessionSeconds)

        // As the real expired ones: on the air again at the next reading, also weeks later.
        pass(40.days.inWholeMilliseconds)
        pass(5.minutes.inWholeMilliseconds - (time.nowMs - sensor.lastReading()!!.atMs) + 3.seconds.inWholeMilliseconds)
        assertThat(heard()).contains(sensor.name)
        assertThat(EmulatedG7Platform(phone, time.clock).sensors.all.map { it.name }).contains(sensor.name)
    }
}
