package app.aaps.wear.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.os.Build

/**
 * Wakes the watch at [atMillis], also while it sleeps.
 *
 * At the exact time when the user allows exact alarms. Without the permission an exact alarm throws in an app that
 * targets Android 12 or newer, so then the alarm is set without an exact time: it can come late, but it comes.
 */
fun AlarmManager.setWakeup(atMillis: Long, intent: PendingIntent) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || canScheduleExactAlarms())
        setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, intent)
    else
        setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, intent)
}
