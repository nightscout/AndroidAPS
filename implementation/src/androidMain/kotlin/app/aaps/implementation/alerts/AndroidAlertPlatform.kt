package app.aaps.implementation.alerts

import android.app.Activity
import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmIntent
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertAnswers
import app.aaps.core.interfaces.alerts.AlertPlatform
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.BgAlarms
import app.aaps.core.interfaces.alerts.NightscoutAnnouncements
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.ui.AndroidActivities
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.ui.CoreUiStrings
import app.aaps.implementation.androidNotification.AlarmNotificationManager
import app.aaps.implementation.androidNotification.AlertNotification
import app.aaps.implementation.androidNotification.vibrator
import app.aaps.implementation.ui.UiInteractionImpl
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android binds the shared [AlertsImpl], because it has a [AlertPlatform]. A platform without one has no pump
 * alerts, and so no driver that needs them.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object AlertsAndroidBindings {

    @Provides
    fun alerts(impl: AlertsImpl): Alerts = impl

    /** The app's own alarms are alerts too, and the shared implementation needs the same platform half. */
    @Provides
    fun uiInteraction(impl: UiInteractionImpl): UiInteraction = impl

    /** The BG alarms raise through the alerts, so they are here where the alerts are. */
    @Provides
    fun bgAlarms(impl: BgAlarmsImpl): BgAlarms = impl

    /** A Nightscout announcement is an alert, so it is here where the alerts are. */
    @Provides
    fun nightscoutAnnouncements(impl: NightscoutAnnouncementsImpl): NightscoutAnnouncements = impl
}

/**
 * The Android side of pump alerts beyond the notification list:
 * - the alarm screen is `ErrorActivity` showing the alert, started at once when AAPS is in front, and otherwise woken
 *   with the screen through [AlarmNotificationManager.scheduleScreenWakeAndLaunch], as every background alarm;
 * - an alert that rings has one system notification with its answers, and an alarm is in one place at a time (decided
 *   2026-12-17): a CRITICAL one has it only while no alarm screen is up, a WARNING also while AAPS is open. See [refreshTray];
 * - a WARNING sounds once through [AlarmNotificationManager.postChime];
 * - the end of a silence is an exact alarm to [AlertWakeReceiver], because a coroutine timer runs late while the
 *   phone sleeps.
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class AndroidAlertPlatform(
    private val context: Context,
    private val aapsLogger: AAPSLogger,
    private val rh: TextResolver,
    // Providers: both reach Android when they are built, which must not happen while the graph is built.
    private val androidActivities: () -> AndroidActivities,
    private val alarmNotificationManager: () -> AlarmNotificationManager,
    // A provider: the alert core takes this class
    private val alerts: () -> Alerts
) : AlertPlatform {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /**
     * The alarm screen that was asked for while AAPS was not on the screen, and has not been shown since.
     *
     * Read by `ComposeMainActivity` when the app comes to the front, so an alarm that rang in the user's pocket is
     * the first thing they see (#5338). It used to live in `AlarmNotificationManager.unansweredAlarm`, set by
     * `postFullScreenAlarm` - the path `UiInteraction.runAlarm` took before every alarm became an alert.
     *
     * Owed only while its alert rings, see [unansweredAlarmIntent]. Kept after the answer, a screen that could not open in
     * the background came back each time AAPS came to the front (found on the Pixel, 2026-11-27).
     */
    @Volatile private var unanswered: Intent? = null

    /** What the system tray shows of an alert. An update stays on [channelId]: on another channel a chime that still sounds stops. */
    private class Shown(val severity: AlertSeverity, val title: String, val body: String, val answers: AlertAnswers, val channelId: String)

    /** The last screen wake that was booked, and the alert it is for. Written on the main thread only. */
    @Volatile private var screenWake: Pair<Pair<String, String>, PendingIntent>? = null

    /** Guards [ringing] and [shown]. Taken while the alert core holds its own lock, so never call the core from inside it. */
    private val trayLock = Any()

    /** The alerts that ring now, as the core told last. */
    private var ringing: List<Alert> = emptyList()

    /** The notifications of alerts in the system tray, by [requestCode]. */
    private val shown = mutableMapOf<Int, Shown>()

    /** Alarm screens asked for and not started yet: until then it is not known whether an alarm needs a notification. */
    private val screensAsked = AtomicInteger()

    /** Main thread only, as the two below: whether an alarm screen is on the screen of the phone. */
    private val screensUp = mutableSetOf<Activity>()

    /** An alarm screen was started and should be up before this time ([SystemClock.elapsedRealtime]). */
    private var screenExpectedUntil = 0L

    /** Started on first use: building the graph must not reach Android. */
    private val watchScreens: Unit by lazy {
        (context.applicationContext as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) = up(activity)

            // Also here: an alarm screen that was up before this class watched
            override fun onActivityResumed(activity: Activity) = up(activity)

            override fun onActivityStopped(activity: Activity) {
                if (!screensUp.remove(activity)) return
                // Made again for a new configuration, it is up again in a moment
                if (activity.isChangingConfigurations) expectScreen() else refreshTray()
            }

            private fun up(activity: Activity) {
                if (activity.javaClass != androidActivities().alarm.java || !screensUp.add(activity)) return
                screenExpectedUntil = 0L
                refreshTray()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    override fun showAlarmScreen(alert: Alert, vibrate: Boolean) {
        watchScreens
        val intent = screenIntent(alert.source, alert.key).apply {
            putExtra(AlarmIntent.EXTRA_TITLE, rh.gs(alert.title))
            putExtra(AlarmIntent.EXTRA_STATUS, alert.text?.let { rh.gs(it) } ?: "")
        }
        screensAsked.incrementAndGet()
        // The core tells what rings at the end of this change, as for [chime]. A refresh that runs before that found no such
        // alarm, and took back the screen wake just booked for it: the phone stayed dark
        synchronized(trayLock) { ringsNow(alert) }
        // ProcessLifecycleOwner is read on the main thread only.
        mainHandler.post {
            try {
                startAlarmScreen(alert, intent, vibrate)
            } finally {
                screensAsked.decrementAndGet()
                refreshTray()
            }
        }
    }

    private fun startAlarmScreen(alert: Alert, intent: Intent, vibrate: Boolean) {
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            try {
                context.startActivity(intent)
                unanswered = null
                expectScreen()
                // It has no notification, which would vibrate
                if (vibrate) alarmNotificationManager().vibrateOnce(alert.breakThroughDnd)
                return
            } catch (e: Exception) {
                aapsLogger.error(LTag.NOTIFICATION, "Pump alert screen did not start, waking the screen instead", e)
            }
        }
        // In the background Android does not let an app put a screen over another app (#5338), unless the user
        // allowed AAPS to display over other apps. Started now for that case; the screen wake below still runs,
        // because a locked phone needs it, and the screen stays owed until the alert is answered.
        if (Settings.canDrawOverlays(context)) {
            try {
                context.startActivity(intent)
                aapsLogger.debug(LTag.NOTIFICATION, "Alarm screen started over other apps: ${alert.source}/${alert.key}")
            } catch (e: Exception) {
                aapsLogger.error(LTag.NOTIFICATION, "Alarm screen did not start over other apps", e)
            }
        }
        // Not shown, so it is owed to the user the next time they open AAPS.
        unanswered = intent
        val pendingIntent = PendingIntent.getActivity(
            context, requestCode(alert.source, alert.key), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // One screen: the newest alarm has it
        cancelScreenWake()
        alarmNotificationManager().scheduleScreenWakeAndLaunch(pendingIntent)
        screenWake = (alert.source to alert.key) to pendingIntent
    }

    /** Main thread. */
    private fun cancelScreenWake() {
        screenWake?.let { (_, open) -> alarmNotificationManager().cancelScreenWake(open) }
        screenWake = null
    }

    private fun screenIntent(source: String, key: String): Intent = Intent(context, androidActivities().alarm.java)
        .putExtra(AlarmIntent.EXTRA_ALERT_SOURCE, source)
        .putExtra(AlarmIntent.EXTRA_ALERT_KEY, key)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** Main thread. An alarm screen is about to be up. One that does not come must not leave the alarm with no place at all. */
    private fun expectScreen() {
        screenExpectedUntil = SystemClock.elapsedRealtime() + SCREEN_START_MS
        mainHandler.postDelayed(::refreshTray, SCREEN_START_MS)
    }

    /**
     * The alarm screen owed to the user, or null. A copy, so the caller starting it cannot change what is held here. Not for an
     * alert that was answered or is over meanwhile.
     */
    fun unansweredAlarmIntent(): Intent? {
        val owed = unanswered ?: return null
        val source = owed.getStringExtra(AlarmIntent.EXTRA_ALERT_SOURCE)
        val key = owed.getStringExtra(AlarmIntent.EXTRA_ALERT_KEY)
        val rings = synchronized(trayLock) { ringing.any { it.severity == AlertSeverity.CRITICAL && it.source == source && it.key == key } }
        return if (rings) Intent(owed) else null
    }

    override fun ringing(alerts: List<Alert>) {
        val nothing = synchronized(trayLock) {
            ringing = alerts
            alerts.isEmpty() && shown.isEmpty() && screenWake == null
        }
        // After the alarm screen that the same change asked for
        if (!nothing) mainHandler.post(::refreshTray)
    }

    /**
     * Main thread. Brings the system tray in line with what rings: one notification per alert, but none for an alarm the user
     * has on the screen. An alarm screen answers one alarm after another, so while it is up no CRITICAL alert has a
     * notification; a WARNING loses its own only to its own screen, which the user opened from it.
     *
     * A new CRITICAL alert pops up and vibrates here, also when the user leaves the alarm screen without an answer. A new
     * text does neither, nor does a WARNING: its one sound was [chime].
     */
    private fun refreshTray() {
        if (screensAsked.get() > 0) return
        watchScreens
        val screenUp = screensUp.isNotEmpty()
        val alarmHasScreen = screenUp || SystemClock.elapsedRealtime() < screenExpectedUntil
        val onScreen = alerts().alarmScreen.value
        synchronized(trayLock) {
            // Answered before the screen was woken for it: it must not light up, and show an alarm screen that closes at once
            screenWake?.let { (id, _) -> if (ringing.none { it.source to it.key == id }) cancelScreenWake() }
            val wanted = ringing
                .filterNot { if (it.severity == AlertSeverity.CRITICAL) alarmHasScreen else screenUp && onScreen == it.source to it.key }
                .associateBy { requestCode(it.source, it.key) }
            (shown.keys - wanted.keys).forEach { takeFromTray(it) }
            wanted.forEach { (code, alert) -> putInTray(code, alert) }
        }
    }

    /** Caller holds [trayLock]. */
    private fun takeFromTray(code: Int) {
        shown.remove(code)
        alarmNotificationManager().cancelAlert(code)
    }

    /** Caller holds [trayLock]. Does nothing when the notification shows this already. */
    private fun putInTray(code: Int, alert: Alert) {
        val old = shown[code]
        val notification = notificationOf(alert)
        if (old != null && old.severity == alert.severity && old.title == notification.title && old.body == notification.body && old.answers == alert.answers) return
        val critical = alert.severity == AlertSeverity.CRITICAL
        val channelId = when {
            critical                              -> AlarmNotificationManager.CHANNEL_SILENT_URGENT
            old?.severity == AlertSeverity.WARNING -> old.channelId
            else                                  -> AlarmNotificationManager.CHANNEL_SILENT
        }
        alarmNotificationManager().postAlert(code, notification, channelId, critical, quiet = !critical || old?.severity == AlertSeverity.CRITICAL)
        shown[code] = shownOf(alert, notification, channelId)
    }

    private fun shownOf(alert: Alert, notification: AlertNotification, channelId: String) =
        Shown(alert.severity, notification.title, notification.body, alert.answers, channelId)

    // A tablet may have no vibrator: there Vibrate is not offered, and a stored one rings
    override val canVibrate: Boolean by lazy { vibrator(context).hasVibrator() }

    override fun chime(alert: Alert, sound: AlarmSound, ringtoneUri: String?, vibrateOnly: Boolean, breakThroughDnd: Boolean) {
        val code = requestCode(alert.source, alert.key)
        val manager = alarmNotificationManager()
        if (breakThroughDnd) {
            // A test of the sound: there is no alert behind it to answer
            manager.postChime(code, AlertNotification(titleOf(alert), textOf(alert)), sound, ringtoneUri, vibrateOnly, breakThroughDnd = true)
            return
        }
        synchronized(trayLock) {
            val notification = notificationOf(alert)
            // The sound the core chose: the user's for this kind on this phone, else the alert's own
            val channelId = manager.postChime(code, notification, sound, ringtoneUri, vibrateOnly)
            shown[code] = shownOf(alert, notification, channelId)
            // The core tells what rings at the end of this change. A refresh that runs before that must not take it away
            ringsNow(alert)
        }
    }

    // Not in [shown]: there is no alert behind it, so the tray refresh leaves it alone and [withdrawn] takes it away
    override fun showTest(alert: Alert) {
        val notification = AlertNotification(titleOf(alert), textOf(alert))
        alarmNotificationManager().postAlert(requestCode(alert.source, alert.key), notification, AlarmNotificationManager.CHANNEL_SILENT_URGENT, critical = true, quiet = false)
    }

    /** Caller holds [trayLock]. [alert] rings, before the core tells so with [ringing]. */
    private fun ringsNow(alert: Alert) {
        ringing = ringing.filterNot { it.source == alert.source && it.key == alert.key } + alert
    }

    /** As the watch and the iOS notification show it: the title the caller gave, else the alert's own. */
    private fun titleOf(alert: Alert): String = alert.notificationTitle ?: rh.gs(alert.title)

    private fun textOf(alert: Alert): String = alert.text?.let { rh.gs(it) } ?: ""

    /**
     * [alert] with the buttons it has ([Alert.answers]). A tap opens its alarm screen, a swipe silences it on this phone.
     * Three buttons share the width of the notification and Android cuts a long text at its end, so the time comes first.
     */
    private fun notificationOf(alert: Alert) = AlertNotification(
        title = titleOf(alert),
        body = textOf(alert),
        actions = buildList {
            if (alert.answers.dismiss) add(
                NotificationCompat.Action(0, rh.gs(CoreUiStrings.dismiss), answerIntent(alert, AlertAnswerReceiver.ACTION_DISMISS))
            )
            alert.answers.silenceMinutes.forEach { minutes ->
                add(
                    NotificationCompat.Action(
                        0,
                        rh.gs(CoreUiStrings.alarm_silence_time_first, rh.gs(CoreUiStrings.format_mins, minutes)),
                        answerIntent(alert, AlertAnswerReceiver.silenceAction(minutes), minutes)
                    )
                )
            }
        },
        onTap = PendingIntent.getActivity(
            context, requestCode(alert.source, alert.key), screenIntent(alert.source, alert.key).setAction(AlarmIntent.ACTION_OPEN),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        ),
        onSwipe = answerIntent(alert, AlertAnswerReceiver.ACTION_SWIPE)
    )

    private fun answerIntent(alert: Alert, action: String, minutes: Int = 0): PendingIntent = PendingIntent.getBroadcast(
        context, requestCode(alert.source, alert.key),
        Intent(context, AlertAnswerReceiver::class.java)
            .setAction(action)
            .putExtra(AlertAnswerReceiver.EXTRA_SOURCE, alert.source)
            .putExtra(AlertAnswerReceiver.EXTRA_KEY, alert.key)
            .putExtra(AlertAnswerReceiver.EXTRA_MINUTES, minutes),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** Dismiss on the notification of an alert. */
    fun dismissFromNotification(source: String, key: String) {
        aapsLogger.debug(LTag.NOTIFICATION, "Alert $source/$key dismissed on its notification")
        alerts().dismiss(source, key)
        answered(source, key)
    }

    /** A Silence button on the notification of an alert, or its swipe, which has no length. */
    fun silenceFromNotification(source: String, key: String, minutes: Int?) {
        aapsLogger.debug(LTag.NOTIFICATION, "Alert $source/$key silenced on its notification${minutes?.let { " for $it min" } ?: ", swiped"}")
        alerts().silence(source, key, minutes)
        answered(source, key)
    }

    /** The notification goes also when there is no such alert any more: it was left by a run of the app that died. */
    private fun answered(source: String, key: String) = synchronized(trayLock) { takeFromTray(requestCode(source, key)) }

    override fun snoozed(alert: Alert, until: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val wake = wakeIntent(alert.source, alert.key)
        try {
            if (alarmManager.canScheduleExactAlarms()) alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, until, wake)
            else alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, until, wake)
        } catch (e: SecurityException) {
            // The permission went away between the check and the call. The timer of the shared code still runs.
            aapsLogger.error(LTag.NOTIFICATION, "Pump alert silence end not scheduled", e)
        }
    }

    override fun withdrawn(source: String, key: String) {
        answered(source, key)
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(wakeIntent(source, key))
    }

    /**
     * `setAlarmClock`, as the automation reminder and the "time to eat" timer always used: exact, it fires while the
     * phone is idle, and it starts the app. It needs `SCHEDULE_EXACT_ALARM` unless AAPS is excluded from battery
     * optimization (`PluginPermissionsImpl` asks for it); without it nothing is booked. [ring] is not needed here: the
     * core raises the alert when the app wakes, and its sound follows the user's choice then.
     */
    override fun book(alert: Alert, at: Long, ring: Boolean): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (!alarmManager.canScheduleExactAlarms()) {
            aapsLogger.warn(LTag.NOTIFICATION, "Exact alarms not allowed - alert ${alert.source}/${alert.key} not booked")
            return false
        }
        val show = PendingIntent.getActivity(
            context, requestCode(alert.source, alert.key),
            Intent(context, androidActivities().main.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return try {
            alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), bookingIntent(alert.source, alert.key))
            true
        } catch (e: SecurityException) {
            // The permission was taken away between the check above and this call.
            aapsLogger.error(LTag.NOTIFICATION, "Exact alarms revoked - alert ${alert.source}/${alert.key} not booked", e)
            false
        }
    }

    override fun unbook(source: String, key: String) {
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(bookingIntent(source, key))
    }

    private fun wakeIntent(source: String, key: String): PendingIntent = PendingIntent.getBroadcast(
        context, requestCode(source, key),
        Intent(context, AlertWakeReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** The same receiver as [wakeIntent], but its own action, so a booking and a silence of one alert do not replace each other. */
    private fun bookingIntent(source: String, key: String): PendingIntent = PendingIntent.getBroadcast(
        context, requestCode(source, key),
        Intent(context, AlertWakeReceiver::class.java).setAction(AlertWakeReceiver.ACTION_BOOKING),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** One number per alert, for its notification and its pending intents; 0..65535, so the ids stay in their range. */
    private fun requestCode(source: String, key: String): Int = "$source/$key".hashCode() and 0xFFFF

    private companion object {

        /** How long the start of an alarm screen may take before the alarm gets a notification after all. */
        const val SCREEN_START_MS = 3_000L
    }
}
