package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.milliseconds

/**
 * Every emulated sensor near the phone: the paired ones, and one new sensor of each [G7SensorKind]. When a new one is
 * paired, the next one of its kind appears. A paired sensor is taken away a day after the end of its session, except one
 * of [G7SensorKind.EXPIRED], which had expired before it was paired.
 *
 * @param prefs where the sensors are kept between two starts of the app
 */
class G7EmulatedSensors internal constructor(private val prefs: G7SensorPrefs, private val clock: G7EmulatorClock) {

    /** One lock for all sensors: the scan and the links of two sensors run on threads of their own. */
    internal val lock = AapsLock()

    /** The phone's Bluetooth, with these sensors near it and nothing else. */
    internal val central = EmulatedBleCentral().apply { advertisingInterval = ADVERTISES_EVERY }

    private var sensors: List<G7EmulatedSensor> = load().map(::sensor)

    init {
        tidyAndSave()
    }

    /** The sensors that are near now. */
    val all: List<G7EmulatedSensor> get() = lock.withLock { sensors }

    /** The sensor of this [kind] that no phone has paired with yet. */
    fun unpaired(kind: G7SensorKind): G7EmulatedSensor = all.first { it.kind == kind && !it.paired }

    private fun sensor(saved: SavedG7Sensor): G7EmulatedSensor = G7EmulatedSensor(saved, clock, lock, onChanged = ::tidyAndSave)

    private fun tidyAndSave(): Unit = lock.withLock {
        sensors = sensors.filterNot { it.removed }
        for (kind in G7SensorKind.entries) {
            val ofKind = sensors.filter { it.kind == kind }
            // The one no phone has paired with yet always has the highest number, so no number comes back.
            if (ofKind.all { it.paired }) sensors += sensor(SavedG7Sensor(kind, number = (ofKind.maxOfOrNull { it.saved.number } ?: 0) + 1))
        }
        prefs.edit { putString(KEY_SENSORS, json.encodeToString(sensors.map { it.saved })) }
        putOnAir()
    }

    /** The radio keeps each sensor it has, with its link. */
    private fun putOnAir() {
        val near = sensors.associateBy { DeviceId(it.address) }
        val onAir = central.devices.map { it.device }.toSet()
        (onAir - near.keys).forEach(central::remove)
        for (device in near.keys - onAir) central.add(EmulatedG7Peripheral(near.getValue(device), this), bonded = near.getValue(device).saved.bondedOnPhone)
    }

    /** What cannot be read is from another version of the emulator. The sensors start again then. */
    private fun load(): List<SavedG7Sensor> = try {
        prefs.getString(KEY_SENSORS)?.let { json.decodeFromString<List<SavedG7Sensor>>(it) }.orEmpty()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    private companion object {

        const val KEY_SENSORS = "sensors"

        /** Made up. */
        val ADVERTISES_EVERY = 200.milliseconds
        val json = Json { ignoreUnknownKeys = true }
    }
}
