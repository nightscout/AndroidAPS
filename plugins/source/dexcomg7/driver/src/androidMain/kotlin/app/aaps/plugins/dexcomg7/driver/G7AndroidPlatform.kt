package app.aaps.plugins.dexcomg7.driver

import android.content.Context
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClientAndroid
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefsAndroid
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScannerAndroid
import app.aaps.plugins.dexcomg7.driver.session.G7AndroidCpuLease
import app.aaps.plugins.dexcomg7.driver.session.G7AndroidWakeAlarm
import app.aaps.plugins.dexcomg7.driver.session.G7CpuLease
import app.aaps.plugins.dexcomg7.driver.session.G7WakeAlarm

/**
 * [G7Platform] on Android: the same four pieces the driver used to build from a `Context`
 * itself, now built here so the driver no longer knows what a `Context` is.
 */
class G7AndroidPlatform(context: Context) : G7Platform {

    private val appContext: Context = context.applicationContext

    override fun sensorPrefs(fileName: String): G7SensorPrefs =
        G7SensorPrefsAndroid(appContext, fileName)

    override fun scanner(hint: G7StoredSession?, slot: String): G7BleScanner =
        G7BleScannerAndroid(appContext, sessionHint = hint, slot = slot)

    override fun gattClient(profile: OemDeviceProfile): G7GattClient =
        G7GattClientAndroid(appContext, profile)

    override fun cpuLease(slot: String): G7CpuLease = G7AndroidCpuLease(appContext, slot)

    override fun wakeAlarm(slot: String): G7WakeAlarm = G7AndroidWakeAlarm(appContext, slot)
}

/**
 * Attach an Android host to a driver.
 *
 * Kept so the screens and the plugin still read the way they always did. It is an extension, not a
 * method on [G7CgmDriver], because a `Context` has no place in a contract that two platforms
 * share.
 */
fun G7CgmDriver.setContext(context: Context) {
    attach(G7AndroidPlatform(context))
}
