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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * The [Libre2LinkTimer] of Android: an exact alarm that is allowed while the phone idles. The Dexcom G7 driver does the
 * same. When it fires, the processor stays awake for some seconds, so the link can start its connect.
 *
 * The receiver is registered in code: the alarm only matters while a link waits.
 */
class Libre2WakeAlarm(private val context: Context) : Libre2LinkTimer {

    private val action = "${context.packageName}.LIBRE2_WAKE.${number.incrementAndGet()}"

    override suspend fun await(ms: Long) {
        if (ms <= 0) return
        val end = SystemClock.elapsedRealtime() + ms
        val fired = Channel<Unit>(Channel.CONFLATED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                holdAwake()
                fired.trySend(Unit)
            }
        }
        try {
            wakeAt(end, receiver)
            while (true) {
                val left = end - SystemClock.elapsedRealtime()
                if (left <= 0) return
                // This wait stands still while the phone sleeps. The alarm ends it then.
                withTimeoutOrNull(left) { fired.receive() }
            }
        } finally {
            cancel(receiver)
        }
    }

    /** Without the permission for exact alarms the system can fire it later. */
    private fun wakeAt(end: Long, receiver: BroadcastReceiver) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
            else context.registerReceiver(receiver, IntentFilter(action))
            val alarms = context.getSystemService(AlarmManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms())
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, end, pendingIntent())
            else alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, end, pendingIntent())
        }.onFailure { Libre2Log.w("$ERROR: wake alarm failed: ${it.message}") }
    }

    /** Each step by itself: the receiver is missing when it could not be registered. */
    private fun cancel(receiver: BroadcastReceiver) {
        runCatching { context.getSystemService(AlarmManager::class.java).cancel(pendingIntent()) }
        runCatching { context.unregisterReceiver(receiver) }
    }

    private fun holdAwake() {
        runCatching {
            context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AndroidAPS::Libre2Wake")
                .apply { setReferenceCounted(false) }
                .acquire(AWAKE_MS)
        }.onFailure { Libre2Log.w("$ERROR: wake lock failed: ${it.message}") }
    }

    private fun pendingIntent(): PendingIntent =
        PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private companion object {

        /** Gives each link an alarm of its own. */
        val number = AtomicInteger()

        const val AWAKE_MS = 10_000L
    }
}
