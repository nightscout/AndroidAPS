package app.aaps.plugins.dexcomg7.driver

import app.aaps.core.interfaces.lifecycle.IosBackgroundTime
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.sharedPreferences.KeyValueStore
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefsInStore
import app.aaps.plugins.dexcomg7.driver.session.G7CpuLease

/**
 * [G7Platform] on iOS.
 *
 * It has no limit on scans and no exact alarm. The driver waits for the sensor with a connect that iOS keeps, see
 * [app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry.Apple].
 *
 * @param phone gives the phone's Bluetooth. A function: the first use makes iOS ask the user for Bluetooth
 */
class G7IosPlatform(private val store: KeyValueStore, private val phone: () -> BleCentral) : G7Platform {

    override fun sensorPrefs(fileName: String): G7SensorPrefs = G7SensorPrefsInStore(store, fileName)

    override val central: BleCentral get() = phone()

    /** `CBError.peripheralDisconnected` */
    override val sensorClosedStatus: Int = 7

    /** Background time: about 30 s after iOS woke the app for the sensor, where it gives 10 s without it. */
    override fun cpuLease(slot: String): G7CpuLease = object : G7CpuLease {
        override fun hold(maxMillis: Long): G7CpuLease.Hold {
            val time = IosBackgroundTime.hold("Dexcom G7 $slot", maxMillis)
            return object : G7CpuLease.Hold {
                override fun release() = time.release()
            }
        }
    }
}
