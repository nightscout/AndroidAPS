package app.aaps.plugins.dexcomg7.driver

import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.PowerManager
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.plugins.dexcomg7.driver.gatt.G7AudioLinkState
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefsAndroid
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanLimit
import app.aaps.plugins.dexcomg7.driver.session.G7AndroidCpuLease
import app.aaps.plugins.dexcomg7.driver.session.G7AndroidWakeAlarm
import app.aaps.plugins.dexcomg7.driver.session.G7CpuLease
import app.aaps.plugins.dexcomg7.driver.session.G7WakeAlarm

/**
 * [G7Platform] on Android.
 *
 * @param phone gives the phone's Bluetooth. A function, because it is not needed before the driver scans or connects
 */
class G7AndroidPlatform(context: Context, private val phone: () -> BleCentral) : G7Platform {

    private val appContext: Context = context.applicationContext

    override fun sensorPrefs(fileName: String): G7SensorPrefs =
        G7SensorPrefsAndroid(appContext, fileName)

    override val central: BleCentral get() = phone()

    override val scanLimit: G7ScanLimit = G7ScanLimit { appContext.getSystemService(PowerManager::class.java)?.isInteractive != false }

    override fun radioNote(): String = G7AudioLinkState.describe(appContext, appContext.getSystemService(BluetoothManager::class.java)?.adapter)

    override fun cpuLease(slot: String): G7CpuLease = G7AndroidCpuLease(appContext, slot)

    override fun wakeAlarm(slot: String): G7WakeAlarm = G7AndroidWakeAlarm(appContext, slot)
}
