package app.aaps.plugins.dexcomg7.emulator

import kotlinx.serialization.Serializable

/**
 * What an emulated sensor remembers, and what is saved for the next start of the app. A real sensor keeps running while
 * the app does not.
 *
 * @param number counts the sensors of one [kind], from 1
 * @param insertedAtMs when the sensor was applied. 0 until the first pairing, which is when its age is fixed.
 * @param readingsFromMs a reading every 5 minutes, counted from the last of these times. The first one is
 *   [insertedAtMs]; `G7EmulatedSensor.readNow` adds one.
 * @param keys the key of each display slot: 2 is the phone, 3 a watch
 * @param bonded the sensor has a Bluetooth bond with this phone
 * @param bondedOnPhone this phone has a Bluetooth bond with the sensor
 */
@Serializable
internal data class SavedG7Sensor(
    val kind: G7SensorKind,
    val number: Int,
    val insertedAtMs: Long = 0L,
    val readingsFromMs: List<Long> = emptyList(),
    val keys: Map<Int, String> = emptyMap(),
    val bonded: Boolean = false,
    val bondedOnPhone: Boolean = false,
    val calibrations: List<SavedG7Calibration> = emptyList(),
)

/**
 * A calibration the sensor took.
 *
 * @param atMs the time of the blood
 * @param takenMs when the sensor got it
 * @param offsetMgdl what the readings from [atMs] on are moved by, the calibrations before it included
 */
@Serializable
internal data class SavedG7Calibration(val glucoseMgdl: Int, val atMs: Long, val takenMs: Long, val offsetMgdl: Int)
