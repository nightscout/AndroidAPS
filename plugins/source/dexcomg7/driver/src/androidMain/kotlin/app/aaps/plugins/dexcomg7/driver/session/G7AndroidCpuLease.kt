package app.aaps.plugins.dexcomg7.driver.session

import android.content.Context
import android.os.PowerManager
import app.aaps.plugins.dexcomg7.driver.G7Log
import app.aaps.plugins.dexcomg7.driver.G7LogMarkers

/**
 * Android [G7CpuLease]: a partial wake lock, the same one the session used to take itself.
 *
 * @param slot which sensor slot asked for it, so the log line still says who is holding it.
 */
class G7AndroidCpuLease(context: Context, private val slot: String) : G7CpuLease {

    private val appContext = context.applicationContext

    override fun hold(maxMillis: Long): G7CpuLease.Hold? =
        try {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AndroidAPS::DexcomG7Auth")
            lock.setReferenceCounted(false)
            lock.acquire(maxMillis)
            G7Log.i("${G7LogMarkers.SESSION}: [$slot] wakeLock acquired ${maxMillis}ms")
            WakeLockHold(lock)
        } catch (t: Throwable) {
            G7Log.w("${G7LogMarkers.SESSION}: [$slot] wakeLock ${t.message}")
            null
        }

    private class WakeLockHold(private val lock: PowerManager.WakeLock) : G7CpuLease.Hold {

        override fun release() {
            try {
                if (lock.isHeld) lock.release()
            } catch (_: Throwable) {
            }
        }
    }
}
