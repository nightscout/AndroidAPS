package app.aaps.implementation.notifications

import android.app.Notification
import android.app.NotificationManager as AndroidNotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.aaps.core.interfaces.alerts.AlertAnswers
import app.aaps.core.interfaces.alerts.AlertCard
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.AlarmSoundPlayer
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationHolder
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.ui.IconsProvider
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.implementation.androidNotification.AlarmNotificationManager
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * The Android half of the notification split: which of the four outcomes a notification gets.
 *
 * This is the logic that used to sit inside `NotificationManagerImpl` and could not be reached from
 * a test, because that class also owned the registry. It matters enough to pin: getting it wrong
 * either alerts the user twice for one alarm, or silently drops a notification they asked to see.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidSystemNotificationPlatformTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val preferences: Preferences = mock()
    private val alarmNotificationManager: AlarmNotificationManager = mock()
    private val alarmSoundPlayer: AlarmSoundPlayer = mock()
    private val notificationHolder: NotificationHolder = mock()
    private val iconsProvider: IconsProvider = mock()

    private lateinit var sut: AndroidSystemNotificationPlatform

    @Before
    fun setUp() {
        whenever(iconsProvider.getIcon()).thenReturn(android.R.drawable.ic_dialog_alert)
        whenever(iconsProvider.getNotificationIcon()).thenReturn(android.R.drawable.ic_dialog_alert)
        sut = AndroidSystemNotificationPlatform(
            aapsLogger = mock<AAPSLogger>(),
            context = context,
            preferences = preferences,
            iconsProvider = iconsProvider,
            notificationHolder = { notificationHolder },
            alarmNotificationManager = { alarmNotificationManager },
            alarmSoundPlayer = { alarmSoundPlayer }
        )
    }

    private fun notification(
        level: NotificationLevel,
        sound: AlarmSound? = null,
        actions: List<NotificationAction> = emptyList(),
        id: NotificationId = NotificationId.NEW_VERSION_DETECTED,
        alertCard: AlertCard? = null
    ) = AapsNotification(
        id = id,
        instanceKey = 42,
        text = "text",
        level = level,
        sound = sound,
        actions = actions,
        alertCard = alertCard
    )

    @Test
    fun `an urgent alarm carrying a sound is posted silently`() {
        // The ramping audio belongs to AlarmSoundPlayer, so the tray entry must not make noise of its
        // own. It also must not consult the preference: this path is not the optional visual one.
        var dismissed: Int? = null
        sut.onDismissed { dismissed = it }
        sut.show(notification(NotificationLevel.URGENT, sound = AlarmSound.URGENT_ALARM), "Urgent")

        val dismissIntent = argumentCaptor<PendingIntent>()
        verify(alarmNotificationManager).postSilentAlarmNotification(
            notificationKey = eq(42), title = eq("Urgent"), body = eq("text"), urgent = eq(true),
            // Mute and the swipe: the card carries them so an alarm can be answered without opening the app.
            dismissIntent = dismissIntent.capture()
        )
        verify(preferences, never()).get(any<BooleanKey>())

        // A swipe (or Mute) reports the dismissal of this card, so the registry stops the sound (from dev, #5672)
        context.sendBroadcast(shadowOf(dismissIntent.firstValue).savedIntent)
        ShadowLooper.idleMainLooper()
        assertThat(dismissed).isEqualTo(42)
    }

    /** An alert that rings has a notification of its own, and one that was answered has none: an alarm is in one place. */
    @Test
    fun `the card of an alert that rings or was answered is not shown, whatever the preference says`() {
        whenever(preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)).thenReturn(true)
        val card = AlertCard("bg", "glucose", AlertAnswers(dismiss = true, silenceMinutes = listOf(15)), onDismiss = {}, inSystemTray = false)

        sut.show(notification(NotificationLevel.URGENT, sound = AlarmSound.ALARM, id = NotificationId.ALERT, alertCard = card), "Low")
        sut.show(notification(NotificationLevel.URGENT, id = NotificationId.ALERT, alertCard = card), "Low")

        verify(alarmNotificationManager, never()).postSilentAlarmNotification(any(), any(), any(), any(), anyOrNull())
        assertThat(shadowOf(context.getSystemService(AndroidNotificationManager::class.java)).allNotifications).isEmpty()
    }

    /** After a restart only what this class or an alert posted goes: never the running service. */
    @Test
    fun `a notification left from before is told from everything else by channel and id`() {
        assertThat(leftoverCardKey(NotificationManager.CHANNEL_ID, 10_003)).isEqualTo(10_003)
        assertThat(leftoverCardKey(AlarmNotificationManager.CHANNEL_SILENT_URGENT, AlarmNotificationManager.SOUND_ID_OFFSET + 10_003)).isEqualTo(10_003)
        assertThat(leftoverCardKey(AlarmNotificationManager.CHANNEL_SILENT, AlarmNotificationManager.SOUND_ID_OFFSET + 5)).isEqualTo(5)
        // An alert, on the same silent channel or on the channel of its sound
        assertThat(leftoverCardKey(AlarmNotificationManager.CHANNEL_SILENT, AlarmNotificationManager.ALERT_ID_OFFSET + 7)).isNull()
        assertThat(leftoverAlertKey(AlarmNotificationManager.CHANNEL_SILENT, AlarmNotificationManager.ALERT_ID_OFFSET + 7)).isEqualTo(7)
        assertThat(leftoverAlertKey("${AlarmNotificationManager.CHANNEL_PREFIX}alarm_notify", AlarmNotificationManager.ALERT_ID_OFFSET + 7)).isEqualTo(7)
        assertThat(leftoverAlertKey(AlarmNotificationManager.CHANNEL_SILENT, AlarmNotificationManager.SOUND_ID_OFFSET + 7)).isNull()
        assertThat(leftoverAlertKey("AAPS-OpenLoop-v2", AlarmNotificationManager.ALERT_ID_OFFSET + 7)).isNull()
        // The running service and anything on another channel
        assertThat(leftoverCardKey("AndroidAPS-Ongoing", 4711)).isNull()
        assertThat(leftoverCardKey("AAPS-OpenLoop-v2", 10_003)).isNull()
    }

    @Test
    fun `without the preference nothing is shown at all`() {
        whenever(preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)).thenReturn(false)

        sut.show(notification(NotificationLevel.NORMAL), "Info")

        verify(alarmNotificationManager, never()).postSilentAlarmNotification(any(), any(), any(), any(), anyOrNull())
    }

    @Test
    fun `a notification carrying actions is not shown in the tray`() {
        // Actions are answered in the app, so a tray copy would be a dead end.
        whenever(preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)).thenReturn(true)

        sut.show(notification(NotificationLevel.NORMAL, actions = listOf(mock())), "Info")

        verify(alarmNotificationManager, never()).postSilentAlarmNotification(any(), any(), any(), any(), anyOrNull())
    }

    @Test
    fun `an urgent notification without a sound takes the ordinary path when asked for`() {
        // URGENT alone is not the alarm tier - only URGENT *with a sound* is. This one is the plain
        // visual notification, so it is gated on the preference like any other.
        whenever(preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)).thenReturn(true)

        sut.show(notification(NotificationLevel.URGENT), "Urgent")

        verify(alarmNotificationManager, never()).postSilentAlarmNotification(any(), any(), any(), any(), anyOrNull())
    }

    @Test
    fun `the audible alarm starts, holds and stops`() {
        sut.setAudibleAlarm(1, AlarmSound.ALARM)
        verify(alarmSoundPlayer).play(AlarmSound.ALARM, AlarmSoundPlayer.OWNER_INTERNAL, false)

        // Called again with the same key means "keep playing" - a second play() would restart the ramp.
        sut.setAudibleAlarm(1, AlarmSound.ALARM)
        verify(alarmSoundPlayer).play(AlarmSound.ALARM, AlarmSoundPlayer.OWNER_INTERNAL, false)

        // A different alarm takes over.
        sut.setAudibleAlarm(2, AlarmSound.URGENT_ALARM)
        verify(alarmSoundPlayer).play(AlarmSound.URGENT_ALARM, AlarmSoundPlayer.OWNER_INTERNAL, false)

        sut.setAudibleAlarm(null, null)
        verify(alarmSoundPlayer).stop(AlarmSoundPlayer.OWNER_INTERNAL)
    }

    /** Urgent low rings in Do Not Disturb whatever the setting says; the player is told so. */
    @Test
    fun `an alarm that breaks through Do Not Disturb tells the player`() {
        sut.setAudibleAlarm(1, AlarmSound.ALARM, breakThroughDnd = true)

        verify(alarmSoundPlayer).play(AlarmSound.ALARM, AlarmSoundPlayer.OWNER_INTERNAL, true)
    }

    /** The user chose Vibrate: the player vibrates and plays nothing. */
    @Test
    fun `an alarm set to vibrate only vibrates`() {
        sut.setAudibleAlarm(1, AlarmSound.ALARM, breakThroughDnd = false, ringtoneUri = null, vibrateOnly = true)

        verify(alarmSoundPlayer).vibrate(AlarmSound.ALARM, AlarmSoundPlayer.OWNER_INTERNAL)
        verify(alarmSoundPlayer, never()).play(any(), any(), any(), anyOrNull())
    }

    @Test
    fun `silence is not repeated when nothing is sounding`() {
        sut.setAudibleAlarm(null, null)

        verify(alarmSoundPlayer, never()).stop(any())
    }

    @Test
    fun `mute all clears the alarms but leaves the ongoing notification alone`() {
        // cancelAll() deliberately does not call NotificationManager.cancelAll(): that would also take
        // down the foreground service notification carrying the loop status.
        sut.cancelAll()

        verify(alarmNotificationManager).cancelAlarm()
    }

    @Test
    fun `cancelling one notification also clears any sound it owned`() {
        sut.cancel(7)

        verify(alarmNotificationManager).cancelSoundAlarm(7)
    }

    @Test
    fun `a dismissal from the tray is reported with its instance key`() {
        var dismissed: Int? = null
        sut.onDismissed { dismissed = it }

        // Showing is what registers the receiver, so do that first, then post the delete broadcast.
        whenever(preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)).thenReturn(true)
        sut.show(notification(NotificationLevel.NORMAL), "Info")
        context.sendBroadcast(
            Intent(NotificationManager.DISMISS_ACTION)
                .putExtra("instanceKey", 42)
        )
        ShadowLooper.idleMainLooper()

        assertThat(dismissed).isEqualTo(42)
    }

    /**
     * The test above sends the broadcast itself. The real delete intent had no package, and from Android 14 an
     * implicit broadcast from a PendingIntent never reaches a receiver registered as not exported: a swipe in the
     * tray, or on the watch, took the notification away, but the registry kept it, so the overview still showed it.
     * This takes the delete intent the notification really carries.
     */
    @Test
    fun `the delete intent names this package, so the dismiss receiver gets it`() {
        var dismissed: Int? = null
        sut.onDismissed { dismissed = it }
        whenever(preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)).thenReturn(true)
        sut.show(notification(NotificationLevel.NORMAL), "Info")

        val posted = shadowOf(context.getSystemService(AndroidNotificationManager::class.java)).allNotifications.single()
        val deleteIntent = shadowOf(posted.deleteIntent).savedIntent

        assertThat(deleteIntent.`package`).isEqualTo(context.packageName)
        context.sendBroadcast(deleteIntent)
        ShadowLooper.idleMainLooper()
        assertThat(dismissed).isEqualTo(42)
    }

    /**
     * The alert core owns the sound of an alert: the alarm screen, one chime or none. Its card in the tray is a copy,
     * and the channel's sound on top made a WARNING sound twice and a card of a Silent kind ding. Other cards keep it.
     */
    @Test
    fun `the card of an alert is shown in the tray without sound, other cards with it`() {
        whenever(preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)).thenReturn(true)
        val tray = shadowOf(context.getSystemService(AndroidNotificationManager::class.java))

        sut.show(notification(NotificationLevel.IMPORTANT, id = NotificationId.ALERT), "Warning")
        assertThat(tray.allNotifications.single().groupAlertBehavior).isEqualTo(Notification.GROUP_ALERT_SUMMARY)

        // The same instance key, so it replaces the first in the tray
        sut.show(notification(NotificationLevel.IMPORTANT), "Warning")
        assertThat(tray.allNotifications.single().groupAlertBehavior).isEqualTo(Notification.GROUP_ALERT_ALL)
    }
}
