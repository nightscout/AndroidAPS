package app.aaps.plugins.dexcomg7.emulator

import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationBoundsRx.Processing
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.emulator.G7EmulatedSensor.Phase

/** The answers of a sensor on the Control and the Backfill characteristic. Numbers are little endian. */
internal object G7SensorMessages {

    const val GLUCOSE = 0x4E
    const val CALIBRATE = 0x34
    const val CALIBRATION_STATE = 0x32
    const val BACKFILL = 0x59
    const val SESSION_INFO = 0x52

    /** The session and warm-up length of the sensor. The bytes were seen on real sensors, see the driver's `G7ExtendedVersionRx`. */
    fun sensorInfo(kind: G7SensorKind): ByteArray = when (kind) {
        G7SensorKind.NEW     -> bytes(0x52, 0x00, 0x40, 0x6F, 0x14, 0x00, 0x88, 0x0E, 0x00, 0x01, 0x0A, 0x04, 0xFF, 0x11, 0x00)
        G7SensorKind.RUNNING -> bytes(0x52, 0x00, 0xC0, 0xD7, 0x0D, 0x00, 0x54, 0x06, 0x00, 0x02, 0x04, 0x04, 0xFF, 0x0C, 0x00)
        // From an expired 10-day sensor, 64 days old, on 2026-12-18 (a test build that asked it). The driver itself
        // asks 0x52 only after a good reading or during the warm-up, so it does not ask an expired sensor.
        G7SensorKind.EXPIRED -> bytes(0x52, 0x00, 0xC0, 0xD7, 0x0D, 0x00, 0x54, 0x06, 0x00, 0x01, 0x09, 0x04, 0xFF, 0x0C, 0x00)
    }

    /** The current reading. A sensor that has none to give sends the state alone. */
    fun glucose(sensor: G7EmulatedSensor): ByteArray {
        val reading = sensor.lastReading()
        val given = reading?.takeIf { sensor.phase == Phase.RUNNING && sensor.problem == null }
        return bytes(GLUCOSE, 0x00) +
            u32(sensor.ageSeconds()) +
            u16(reading?.sequence ?: 0) +
            bytes(0x00, 0x00) +
            u16(reading?.let { sensor.ageSeconds() - sensor.ageSeconds(it.atMs) } ?: 0) +
            // UNVERIFIED: the bytes of a message without a reading.
            u16(given?.glucoseMgdl ?: NO_GLUCOSE) +
            bytes((sensor.problem ?: state(sensor)).value, given?.trendTenths ?: NO_TREND) +
            u16(NO_PREDICTION) +
            bytes(0x00)
    }

    /** The two answers seen on a real ONE+: `34 00 01 00` and `34 00 02 00`, see the driver's `G7CalibrateRx`. */
    fun calibration(taken: Boolean): ByteArray = bytes(CALIBRATE, 0x00, if (taken) 0x01 else 0x02, 0x00)

    /**
     * UNVERIFIED: the driver reads four fields of this message, and the rest is left 0. The sensor is done with a
     * calibration at its next reading.
     */
    fun calibrationState(sensor: G7EmulatedSensor): ByteArray {
        val last = sensor.lastCalibration
        val processing = when {
            last == null                                      -> Processing.FACTORY_CALIBRATED
            (sensor.lastReading()?.atMs ?: 0L) > last.takenMs -> Processing.COMPLETE_HIGH
            else                                              -> Processing.IN_PROGRESS
        }
        return bytes(CALIBRATION_STATE, 0, 0, 0, 0, 0, 0) +
            u16(last?.glucoseMgdl ?: 0) +
            u32(last?.let { sensor.ageSeconds(it.atMs) } ?: 0) +
            bytes(processing.code, if (sensor.phase == Phase.RUNNING) 1 else 0, 0, 0, 0, 0, 0)
    }

    /** UNVERIFIED: the driver only looks at the first byte. */
    val BACKFILL_STARTS: ByteArray = bytes(BACKFILL, 0x00)

    /** One record of a backfill. */
    fun backfill(sensor: G7EmulatedSensor, reading: G7EmulatedSensor.Reading): ByteArray =
        u32(sensor.ageSeconds(reading.atMs)) +
            u16(reading.glucoseMgdl) +
            bytes(G7CalibrationState.Ok.value, 0x00, reading.trendTenths)

    /** An expired sensor says it failed, see [G7SensorKind.EXPIRED]. */
    private fun state(sensor: G7EmulatedSensor): G7CalibrationState =
        if (sensor.kind == G7SensorKind.EXPIRED) G7CalibrationState.SensorFailed7 else state(sensor.phase)

    private fun state(phase: Phase): G7CalibrationState = when (phase) {
        Phase.WARMING -> G7CalibrationState.WarmingUp
        Phase.RUNNING -> G7CalibrationState.Ok
        Phase.EXPIRED -> G7CalibrationState.SensorExpired
    }

    private const val NO_GLUCOSE = 0xFFFF
    private const val NO_TREND = 127
    private const val NO_PREDICTION = 0x3FF

    fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    fun u16(value: Int): ByteArray = bytes(value, value shr 8)

    private fun u32(value: Int): ByteArray = bytes(value, value shr 8, value shr 16, value shr 24)

    /** Reads a number of [size] bytes. A message that is too short gives null. */
    fun read(message: ByteArray, at: Int, size: Int): Int? {
        if (message.size < at + size) return null
        return (0 until size).fold(0) { number, i -> number or ((message[at + i].toInt() and 0xFF) shl (8 * i)) }
    }
}
