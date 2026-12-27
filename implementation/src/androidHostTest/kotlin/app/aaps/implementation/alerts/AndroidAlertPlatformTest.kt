package app.aaps.implementation.alerts

import android.app.Activity
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.AlarmIntent
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationHolder
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.ui.AndroidActivities
import app.aaps.core.interfaces.ui.IconsProvider
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.rawRes
import app.aaps.implementation.androidNotification.AlarmNotificationManager
import app.aaps.implementation.androidNotification.vibrator
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import kotlin.reflect.KClass

/**
 * An alarm is in one place at a time (decided 2026-12-17): on its alarm screen, or in the system tray while that screen is
 * not up. Against the real notification manager, so what is asserted is what the user would have in the tray.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidAlertPlatformTest {

    class MainActivity : Activity()
    class AlarmActivity : Activity()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val tray = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
    private val alarmScreen = MutableStateFlow<Pair<String, String>?>(null)
    private val alerts: Alerts = mock { on { alarmScreen } doReturn alarmScreen }
    private val rh: ResourceHelper = mock()
    private val activities = object : AndroidActivities {
        override val main: KClass<*> = MainActivity::class
        override val alarm: KClass<*> = AlarmActivity::class
    }

    private lateinit var sut: AndroidAlertPlatform

    @Before
    fun setUp() {
        doAnswer { (it.arguments[0] as? TextRef.Literal)?.text ?: "text" }.whenever(rh).gs(any<TextRef>())
        doReturn("Dismiss").whenever(rh).gs(CoreUiStrings.dismiss)
        doAnswer { "${it.arguments[1]} min" }.whenever(rh).gs(eq(CoreUiStrings.format_mins), anyVararg())
        doAnswer { "${it.arguments[1]} silence" }.whenever(rh).gs(eq(CoreUiStrings.alarm_silence_time_first), anyVararg())
        val icons: IconsProvider = mock {
            on { getIcon() } doReturn android.R.drawable.ic_dialog_alert
            on { getNotificationIcon() } doReturn android.R.drawable.ic_dialog_alert
        }
        val manager = AlarmNotificationManager(context, mock<AAPSLogger>(), mock<Preferences>(), icons, { activities }, { mock<NotificationHolder>() }, rh)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        sut = AndroidAlertPlatform(context, mock<AAPSLogger>(), rh, { activities }, { manager }, { alerts })
        appInFront(true)
    }

    @After
    fun tearDown() = appInFront(false)

    /** The process lifecycle is one object for the whole process, so each test sets it. */
    private fun appInFront(front: Boolean) = process.handleLifecycleEvent(if (front) Lifecycle.Event.ON_START else Lifecycle.Event.ON_STOP)

    private fun alert(
        text: String = "3.6",
        severity: AlertSeverity = AlertSeverity.CRITICAL,
        kind: AlertKind = BgAlert.LOW,
        key: String = "low",
        lifetime: AlertLifetime = AlertLifetime.CONDITION
    ) = Alert(kind = kind, key = key, severity = severity, title = TextRef.Literal("Title of $key"), text = TextRef.Literal(text), raisedAt = 1L, lifetime = lifetime)

    private fun warning(text: String = "11.2") = alert(text = text, severity = AlertSeverity.WARNING, kind = BgAlert.HIGH, key = "high")

    /** An alarm starts, in the order the core does it: the screen, then what rings. */
    private fun ring(alert: Alert, others: List<Alert> = emptyList()) {
        alarmScreen.value = alert.source to alert.key
        sut.showAlarmScreen(alert, vibrate = true)
        nowRinging(others + alert)
    }

    private fun chime(alert: Alert, others: List<Alert> = emptyList()) {
        sut.chime(alert, AlarmSound.ALARM)
        nowRinging(others + alert)
    }

    private fun nowRinging(alerts: List<Alert>) {
        sut.ringing(alerts)
        ShadowLooper.idleMainLooper()
    }

    private fun inTray(): List<Notification> = shadowOf(tray).allNotifications
    private fun titles(): List<String> = inTray().map { it.extras.getString(Notification.EXTRA_TITLE).orEmpty() }
    private fun buttons(n: Notification): List<String> = n.actions.orEmpty().map { it.title.toString() }

    private fun openScreen(): ActivityController<AlarmActivity> {
        val screen = Robolectric.buildActivity(AlarmActivity::class.java).create().start().resume()
        ShadowLooper.idleMainLooper()
        return screen
    }

    private fun ActivityController<AlarmActivity>.leave() {
        pause().stop()
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun `with AAPS in front an alarm is on its screen only, and the phone vibrates once`() {
        ring(alert())

        val started = shadowOf(context).nextStartedActivity
        assertThat(started.component!!.className).isEqualTo(AlarmActivity::class.java.name)
        assertThat(inTray()).isEmpty()
        assertThat(shadowOf(vibrator(context)).isVibrating).isTrue()

        val screen = openScreen()
        ShadowLooper.idleMainLooper(10, TimeUnit.SECONDS)
        assertThat(inTray()).isEmpty()

        // Answered: the alarm is nowhere
        nowRinging(emptyList())
        screen.leave()
        assertThat(inTray()).isEmpty()
    }

    @Test
    fun `an alarm whose screen the user left without an answer is in the tray until the screen is up again`() {
        ring(alert())
        val screen = openScreen()

        screen.leave()
        assertThat(titles()).containsExactly("Title of low")
        assertThat(buttons(inTray().single())).containsExactly("Dismiss", "15 min silence").inOrder()

        openScreen()
        assertThat(inTray()).isEmpty()
    }

    /** Android may refuse to start the screen: the alarm must not be left with no place at all. */
    @Test
    fun `an alarm whose screen does not come gets a notification after all`() {
        ring(alert())
        assertThat(inTray()).isEmpty()

        ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)

        assertThat(titles()).containsExactly("Title of low")
    }

    @Test
    fun `in the background an alarm is in the tray until its screen opens`() {
        appInFront(false)

        ring(alert())
        assertThat(titles()).containsExactly("Title of low")
        assertThat(inTray().single().flags and Notification.FLAG_ONLY_ALERT_ONCE).isEqualTo(0)

        openScreen()
        assertThat(inTray()).isEmpty()
    }

    @Test
    fun `a new reading changes the text without a new pop-up or vibration`() {
        appInFront(false)
        ring(alert("3.6"))

        nowRinging(listOf(alert("3.4")))

        val notification = inTray().single()
        assertThat(notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()).isEqualTo("3.4")
        assertThat(notification.flags and Notification.FLAG_ONLY_ALERT_ONCE).isNotEqualTo(0)
    }

    @Test
    fun `an alarm answered anywhere leaves the tray, another one stays`() {
        appInFront(false)
        val occlusion = alert(kind = CoreAlert.COMMAND_FAILED, key = "occlusion")
        ring(alert())
        ring(occlusion, others = listOf(alert()))
        assertThat(titles()).containsExactly("Title of low", "Title of occlusion")
        // A fault that lasts has no Dismiss
        assertThat(inTray().map { buttons(it) }).contains(listOf("15 min silence", "30 min silence"))

        nowRinging(listOf(occlusion))

        assertThat(titles()).containsExactly("Title of occlusion")
    }

    @Test
    fun `a warning is one notification, also with AAPS in front, and a new text does not sound again`() {
        chime(warning())

        val first = inTray().single()
        assertThat(buttons(first)).containsExactly("Dismiss", "15 min silence", "30 min silence").inOrder()
        assertThat(first.channelId).isNotEqualTo(AlarmNotificationManager.CHANNEL_SILENT)

        nowRinging(listOf(warning("11.6")))

        val second = inTray().single()
        assertThat(second.extras.getCharSequence(Notification.EXTRA_TEXT).toString()).isEqualTo("11.6")
        // The same channel: on another one its sound would stop in the middle
        assertThat(second.channelId).isEqualTo(first.channelId)
        assertThat(second.flags and Notification.FLAG_ONLY_ALERT_ONCE).isNotEqualTo(0)
    }

    @Test
    fun `a warning leaves the tray for its own screen only, and comes back without a sound`() {
        chime(warning())
        // The screen of another alarm
        ring(alert(), others = listOf(warning()))
        openScreen().also { assertThat(titles()).containsExactly("Title of high") }.leave()
        nowRinging(listOf(warning()))

        alarmScreen.value = BgAlert.SOURCE to "high"
        val screen = openScreen()
        assertThat(inTray()).isEmpty()

        screen.leave()
        assertThat(titles()).containsExactly("Title of high")
        assertThat(inTray().single().channelId).isEqualTo(AlarmNotificationManager.CHANNEL_SILENT)
    }

    private fun wakes(): Int = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.size

    /** The wake is booked some seconds ahead. Left after a quick Dismiss, the phone lit up and the alarm screen flashed. */
    @Test
    fun `an alarm answered before the screen was woken for it wakes nothing`() {
        appInFront(false)
        ring(alert())
        assertThat(wakes()).isGreaterThan(0)

        nowRinging(emptyList())

        assertThat(wakes()).isEqualTo(0)
    }

    @Test
    fun `the screen is woken for the newest alarm only`() {
        appInFront(false)
        ring(alert())
        val one = wakes()
        assertThat(one).isGreaterThan(0)

        ring(alert(kind = CoreAlert.COMMAND_FAILED, key = "occlusion"), others = listOf(alert()))
        assertThat(wakes()).isEqualTo(one)

        // The older one answered: the wake of the newest stays
        nowRinging(listOf(alert(kind = CoreAlert.COMMAND_FAILED, key = "occlusion")))
        assertThat(wakes()).isEqualTo(one)
    }

    /** A rule changed from Warning to Alarm while its alert is on. */
    @Test
    fun `a warning that becomes an alarm pops up again`() {
        appInFront(false)
        chime(warning())

        ring(alert(kind = BgAlert.HIGH, key = "high"))

        val notification = inTray().single()
        assertThat(notification.channelId).isEqualTo(AlarmNotificationManager.CHANNEL_SILENT_URGENT)
        assertThat(notification.flags and Notification.FLAG_ONLY_ALERT_ONCE).isEqualTo(0)
    }

    @Test
    fun `an event offers Dismiss and 5 minutes`() {
        appInFront(false)

        ring(alert(kind = CoreAlert.AUTOMATION_ALARM, key = "automation", lifetime = AlertLifetime.EVENT))

        assertThat(buttons(inTray().single())).containsExactly("Dismiss", "5 min silence").inOrder()
    }

    private fun PendingIntent.intent(): Intent = shadowOf(this).savedIntent

    /** What [AlertAnswerReceiver] reads from a button, and what it then asks of the platform. */
    private fun send(intent: Intent) {
        assertThat(intent.component!!.className).isEqualTo(AlertAnswerReceiver::class.java.name)
        val source = intent.getStringExtra(AlertAnswerReceiver.EXTRA_SOURCE)!!
        val key = intent.getStringExtra(AlertAnswerReceiver.EXTRA_KEY)!!
        if (intent.action == AlertAnswerReceiver.ACTION_DISMISS) sut.dismissFromNotification(source, key)
        else sut.silenceFromNotification(source, key, intent.getIntExtra(AlertAnswerReceiver.EXTRA_MINUTES, 0).takeIf { it > 0 })
    }

    @Test
    fun `the buttons and the swipe answer the alert, and the notification goes at once`() {
        appInFront(false)
        ring(alert())
        val notification = inTray().single()

        send(notification.actions[0].actionIntent.intent())
        verify(alerts).dismiss(BgAlert.SOURCE, "low")
        assertThat(inTray()).isEmpty()

        send(notification.actions[1].actionIntent.intent())
        verify(alerts).silence(BgAlert.SOURCE, "low", 15)

        send(notification.deleteIntent.intent())
        verify(alerts).silence(BgAlert.SOURCE, "low", null)
    }

    @Test
    fun `a tap opens the alarm screen of the alert`() {
        chime(warning())

        val tap = inTray().single().contentIntent.intent()

        assertThat(tap.component!!.className).isEqualTo(AlarmActivity::class.java.name)
        assertThat(tap.action).isEqualTo(AlarmIntent.ACTION_OPEN)
        assertThat(tap.getStringExtra(AlarmIntent.EXTRA_ALERT_SOURCE)).isEqualTo(BgAlert.SOURCE)
        assertThat(tap.getStringExtra(AlarmIntent.EXTRA_ALERT_KEY)).isEqualTo("high")
    }

    /** The Test button of the alarm settings: there is no alert behind it to answer, and what rings does not take it away. */
    @Test
    fun `a test of a sound has no buttons and stays until it is taken back`() {
        val test = warning()
        sut.chime(test, AlarmSound.ALARM, breakThroughDnd = true)
        nowRinging(emptyList())

        assertThat(buttons(inTray().single())).isEmpty()

        sut.withdrawn(test.source, test.key)
        assertThat(inTray()).isEmpty()
    }

    /** The core tells what rings only at the end of its change. A refresh before that took back the wake just booked, and the phone stayed dark. */
    @Test
    fun `a refresh before the core told what rings keeps the screen wake of a background alarm`() {
        appInFront(false)

        sut.showAlarmScreen(alert(), vibrate = true)
        ShadowLooper.idleMainLooper()
        val booked = wakes()
        assertThat(booked).isGreaterThan(0)

        nowRinging(listOf(alert()))
        assertThat(wakes()).isEqualTo(booked)

        nowRinging(emptyList())
        assertThat(wakes()).isEqualTo(0)
    }

    @Test
    fun `the screen of a background alarm is owed while the alarm rings`() {
        appInFront(false)
        ring(alert())
        assertThat(sut.unansweredAlarmIntent()!!.getStringExtra(AlarmIntent.EXTRA_ALERT_KEY)).isEqualTo("low")

        sut.ringing(emptyList())

        assertThat(sut.unansweredAlarmIntent()).isNull()
    }

    /** Made for all 30 at the start, they would fill the notification settings of the phone. */
    @Test
    fun `a BG sound gets its channel at its first chime`() {
        chime(warning())
        assertThat(tray.notificationChannels.filter { "bg_" in it.id }).isEmpty()

        sut.chime(warning(), AlarmSound.BG_HIGH_ACOUSTIC_MEDIUM)

        val channel = tray.notificationChannels.single { "bg_" in it.id }
        assertThat(channel.id).contains(AlarmSound.BG_HIGH_ACOUSTIC_MEDIUM.baseName)
        assertThat(channel.sound.toString()).endsWith("/${AlarmSound.BG_HIGH_ACOUSTIC_MEDIUM.rawRes}")
        assertThat(tray.activeNotifications.map { it.notification.channelId }).contains(channel.id)
    }
}
