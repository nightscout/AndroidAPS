package app.aaps.plugins.source.libre2.ble

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import app.aaps.plugins.source.libre2.Libre2Log
import app.aaps.plugins.source.libre2.Libre2LogMarkers.ERROR
import java.util.concurrent.atomic.AtomicInteger

/**
 * Wakes the phone for the timers of a link: an exact alarm that is allowed while the phone idles. The Dexcom G7 driver
 * does the same. When it fires, the processor stays awake for some seconds, so the link can start its connect.
 *
 * The receiver is registered in code: the alarm only matters while this link lives.
 */
class Libre2WakeAlarm(private val context: Context, private val onWake: () -> Unit) {

    private val action = "${context.packageName}.LIBRE2_WAKE.${number.incrementAndGet()}"
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            runCatching {
                context.getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AndroidAPS::Libre2Wake")
                    .apply { setReferenceCounted(false) }
                    .acquire(AWAKE_MS)
            }.onFailure { Libre2Log.w("$ERROR: wake lock failed: ${it.message}") }
            onWake()
        }
    }

    /** Replaces the alarm before. Without the permission for exact alarms the system can fire it later. */
    fun wakeIn(delayMs: Long) {
        runCatching {
            val alarms = context.getSystemService(AlarmManager::class.java)
            val at = SystemClock.elapsedRealtime() + delayMs
            register()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms())
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pendingIntent())
            else alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pendingIntent())
        }.onFailure { Libre2Log.w("$ERROR: wake alarm failed: ${it.message}") }
    }

    fun cancel() {
        if (registered) runCatching { context.getSystemService(AlarmManager::class.java).cancel(pendingIntent()) }
    }

    /** The link is closed for good. */
    fun close() {
        cancel()
        if (registered) runCatching { context.unregisterReceiver(receiver) }
        registered = false
    }

    private fun register() {
        if (registered) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        else context.registerReceiver(receiver, IntentFilter(action))
        registered = true
    }

    private fun pendingIntent(): PendingIntent =
        PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private companion object {

        /** Gives each link an alarm of its own. */
        val number = AtomicInteger()

        const val AWAKE_MS = 10_000L
    }
}
