package app.aaps.wear.eatreminder

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.wear.R
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * [EatReminderWatch.restore]: the start of the app sets the alarm again for a stored timer that still runs.
 * A reboot of the watch deletes the alarm but not the stored end time, and the phone then sends the same end
 * time, which is no change. Each test starts as a watch does after a reboot: with no alarm set.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class EatReminderWatchTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val sp: SP = mock()
    private val preferences: Preferences = mock()
    private val rxBus: RxBus = mock()
    private val aapsLogger: AAPSLogger = mock()
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val notificationManager = context.getSystemService(NotificationManager::class.java)
    private val alarms = shadowOf(alarmManager)
    private val notifications = shadowOf(notificationManager)
    private val sut = EatReminderWatch(context, sp, preferences, rxBus, aapsLogger)

    @Before
    fun noAlarmAsAfterAReboot() {
        // The app under test may have set something at its own start
        alarms.scheduledAlarms.toList().mapNotNull { it.operation }.forEach { alarmManager.cancel(it) }
        notificationManager.cancelAll()
    }

    private fun storedEndTime(endsAt: Long) {
        whenever(sp.getLong(R.string.key_eat_reminder_ends_at, 0L)).thenReturn(endsAt)
    }

    @Test
    fun `the start of the app sets the alarm again for a timer that still runs`() {
        val endsAt = System.currentTimeMillis() + TEN_MINUTES
        storedEndTime(endsAt)

        sut.restore()

        assertThat(alarms.scheduledAlarms).hasSize(1)
        assertThat(alarms.scheduledAlarms.first().triggerAtMs).isEqualTo(endsAt)
        assertThat(alarms.scheduledAlarms.first().type).isEqualTo(AlarmManager.RTC_WAKEUP)
        // The running timer's notification is back too: it is the watch's only Stop
        assertThat(notifications.allNotifications).hasSize(1)
    }

    /** The case of the issue: after the reboot the phone sends the end time the watch has stored. */
    @Test
    fun `the same end time from the phone after the start keeps the alarm`() {
        val endsAt = System.currentTimeMillis() + TEN_MINUTES
        storedEndTime(endsAt)
        sut.restore()

        val changed = sut.onStatus(endsAt)

        assertThat(changed).isFalse()
        assertThat(alarms.scheduledAlarms).hasSize(1)
        assertThat(alarms.scheduledAlarms.first().triggerAtMs).isEqualTo(endsAt)
        verify(sp, never()).putLong(any<Int>(), any())
    }

    /** Without the start of the app, the same end time alone sets nothing: this is what the watch did before. */
    @Test
    fun `the same end time from the phone alone sets no alarm`() {
        val endsAt = System.currentTimeMillis() + TEN_MINUTES
        storedEndTime(endsAt)

        sut.onStatus(endsAt)

        assertThat(alarms.scheduledAlarms).isEmpty()
    }

    @Test
    fun `two starts of the app give one alarm`() {
        storedEndTime(System.currentTimeMillis() + TEN_MINUTES)

        sut.restore()
        sut.restore()

        assertThat(alarms.scheduledAlarms).hasSize(1)
        assertThat(notifications.allNotifications).hasSize(1)
    }

    @Test
    fun `a timer that has ended does not come back`() {
        storedEndTime(System.currentTimeMillis() - ONE_MINUTE)

        sut.restore()

        assertThat(alarms.scheduledAlarms).isEmpty()
        assertThat(notifications.allNotifications).isEmpty()
    }

    @Test
    fun `with no timer the start of the app sets nothing`() {
        storedEndTime(0L)

        sut.restore()

        assertThat(alarms.scheduledAlarms).isEmpty()
        assertThat(notifications.allNotifications).isEmpty()
    }

    private companion object {

        const val ONE_MINUTE = 60_000L
        const val TEN_MINUTES = 10 * ONE_MINUTE
    }
}
