package app.aaps.wear.alarm

import android.app.AlarmManager
import android.content.Context
import android.content.ContextWrapper
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.AAPSLoggerTest
import app.aaps.wear.R
import app.aaps.wear.eatreminder.EatReminderWatch
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The "time to eat" timer and the phone's alarm set exact alarms. The user can turn the permission for them off, and
 * then Android throws at each exact alarm. Both must still ring.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class WakeupAlarmTest {

    private val alarmManager: AlarmManager = mock()
    private val sp: SP = mock()
    private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getSystemService(name: String): Any? =
            if (name == Context.ALARM_SERVICE) alarmManager else super.getSystemService(name)
    }
    private val eatReminder = EatReminderWatch(context, sp, mock(), mock(), AAPSLoggerTest())
    private val phoneAlarm = PhoneAlarmWatch(context, sp, mock(), mock(), AAPSLoggerTest())

    private fun exactAlarmsAllowed(allowed: Boolean) {
        whenever(alarmManager.canScheduleExactAlarms()).thenReturn(allowed)
        if (!allowed) whenever(alarmManager.setExactAndAllowWhileIdle(any(), any(), any())).thenThrow(SecurityException("no permission"))
    }

    @Test
    fun `the eat timer is exact when exact alarms are allowed`() {
        exactAlarmsAllowed(true)
        val endsAt = System.currentTimeMillis() + 60_000L

        eatReminder.onStatus(endsAt)

        verify(alarmManager).setExactAndAllowWhileIdle(eq(AlarmManager.RTC_WAKEUP), eq(endsAt), any())
        verify(alarmManager, never()).setAndAllowWhileIdle(any(), any(), any())
    }

    @Test
    fun `the eat timer is still set when exact alarms are not allowed`() {
        exactAlarmsAllowed(false)
        val endsAt = System.currentTimeMillis() + 60_000L

        eatReminder.onStatus(endsAt)

        verify(alarmManager).setAndAllowWhileIdle(eq(AlarmManager.RTC_WAKEUP), eq(endsAt), any())
    }

    @Test
    fun `the eat timer rings again when exact alarms are not allowed`() {
        exactAlarmsAllowed(false)
        whenever(sp.getLong(R.string.key_eat_reminder_ends_at, 0L)).thenReturn(System.currentTimeMillis())

        eatReminder.ring()

        verify(alarmManager).setAndAllowWhileIdle(eq(AlarmManager.RTC_WAKEUP), any(), any())
    }

    @Test
    fun `the phone's alarm is repeated when exact alarms are not allowed`() {
        exactAlarmsAllowed(false)
        whenever(sp.getLong(R.string.key_phone_alarm_since, 0L)).thenReturn(System.currentTimeMillis())

        phoneAlarm.show(EventData.AlarmRinging(1L, "Pump", "Unreachable", canMute = true))

        verify(alarmManager).setAndAllowWhileIdle(eq(AlarmManager.RTC_WAKEUP), any(), any())
    }
}
