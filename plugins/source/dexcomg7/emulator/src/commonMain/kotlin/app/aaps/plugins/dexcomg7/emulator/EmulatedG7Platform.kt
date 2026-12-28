package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.source.emulator.CgmEmulatorControl
import app.aaps.plugins.dexcomg7.driver.G7Platform
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.plugins.dexcomg7.driver.session.G7CpuLease
import app.aaps.plugins.dexcomg7.driver.session.G7WakeAlarm

/**
 * The phone as the driver sees it, with emulated Dexcom G7 sensors near it and no radio. The driver and everything above
 * it are the real ones: only Bluetooth is replaced.
 *
 * What the driver stores goes to files of their own, so the real sensor, its key and the user's certificates are still
 * there when the emulator is switched off.
 *
 * @param phone the real platform. It keeps the files and the processor awake.
 */
class EmulatedG7Platform(private val phone: G7Platform, clock: G7EmulatorClock) : G7Platform {

    val sensors = G7EmulatedSensors(phone.sensorPrefs(SENSORS_FILE), clock)

    /** What a test can do to the sensors. */
    val control: CgmEmulatorControl = G7EmulatorControl(sensors)

    init {
        val certs = G7PairingCertsStore(sensorPrefs(G7PairingCertsStore.PREFS_FILE))
        if (certs.load() == null) certs.save(MadeUpG7Certs.make())
    }

    override fun sensorPrefs(fileName: String): G7SensorPrefs = phone.sensorPrefs(PREFIX + fileName)

    override val central: BleCentral get() = sensors.central

    override fun phoneProfile(): OemDeviceProfile = phone.phoneProfile()

    override fun cpuLease(slot: String): G7CpuLease = phone.cpuLease(slot)

    override fun wakeAlarm(slot: String): G7WakeAlarm? = phone.wakeAlarm(slot)

    private companion object {

        const val PREFIX = "emulated_"
        const val SENSORS_FILE = "emulated_dexcom_g7_sensors"
    }
}
