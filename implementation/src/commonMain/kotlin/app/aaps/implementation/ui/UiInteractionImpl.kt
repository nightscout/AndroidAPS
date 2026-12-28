package app.aaps.implementation.ui

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertAction
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.alerts.EatReminder
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.ui.CoreUiStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * The app's own alarms, as [Alerts] with [AlertLifetime.EVENT].
 *
 * Shared code, because there is nothing platform specific left in it. The card, the sound, the alarm screen, the
 * silence, the re-ring and the announcement all belong to [Alerts] and its platform half, which Android and iOS both
 * have. What this class adds is only the shape of an app alarm: the source, the severity, and the "+5 min" of the
 * "time to eat" timer.
 *
 * Before this, `runAlarm` was Android-only, 150 lines of activity starts, notification channels and an in-process
 * re-ring timer, and `IosUiInteraction.runAlarm` wrote a line in the log and did nothing. So a bolus failure
 * announced itself on Android and was silent on iOS, from the same shared caller
 * (`CommandQueueImplementation`). See `_docs/PUMP_DESIGN.md`, section 8.
 *
 * Not contributed from here: each platform binds it once it has a `AlertPlatform`, the same rule
 * `AlertsImpl` follows, so a platform without one has no alarms rather than alarms that do nothing.
 */
@SingleIn(AppScope::class)
@Inject
class UiInteractionImpl(
    private val aapsLogger: AAPSLogger,
    private val alerts: Alerts,
    // A provider: the registry builds the notification platform, which on Android reaches back here.
    private val notificationManager: () -> NotificationManager,
    private val dateUtil: DateUtil,
    // A provider: EatReminder needs UiInteraction back, to silence its own alarm.
    private val eatReminder: () -> EatReminder
) : UiInteraction {

    override fun runAlarm(key: String, status: String, title: String, sound: AlarmSound?) {
        aapsLogger.debug(LTag.CORE, "Alarm $key: $title - $status (sound=$sound)")
        alerts.raise(alarm(key, status, title, sound))
    }

    override fun runEatReminderAlarm(status: String, title: String) {
        aapsLogger.debug(LTag.CORE, "Eat reminder alarm: $title - $status")
        alerts.raise(eatReminderAlarm(status, title))
    }

    override fun scheduleAlarm(at: Long, key: String, status: String, title: String, sound: AlarmSound?): Boolean =
        alerts.schedule(alarm(key, status, title, sound), at)

    override fun scheduleEatReminderAlarm(at: Long, status: String, title: String): Boolean =
        alerts.schedule(eatReminderAlarm(status, title), at)

    override fun cancelScheduledAlarm(key: String) = alerts.unschedule(UiInteraction.SOURCE, key)

    private fun alarm(key: String, status: String, title: String, sound: AlarmSound?) =
        alert(key, status, title, sound, action = null, canMute = true, tellWatch = true)

    /**
     * The "time to eat" timer's alarm, with "+5 min" as the alert's own action.
     *
     * That button moves the **timer**, it does not delay the alarm: a user who needs five more minutes before eating
     * wants the reminder five minutes later, not the same reminder again. `extend()` silences this alarm itself and
     * starts the new one, and when it fails nothing has changed, so the alarm goes on ringing - which is why an
     * action that fails leaves an event alert exactly as it was.
     *
     * Answering it - Dismiss on its screen, a swipe - ends the timer, as Stop does. The answer used to end only
     * the alarm, when it became a core alert, and the overview went on showing "the time is up" until Dismiss.
     */
    private fun eatReminderAlarm(status: String, title: String) =
        alert(
            key = UiInteraction.KEY_EAT_REMINDER,
            status = status,
            title = title,
            sound = AlarmSound.EAT_REMINDER,
            action = AlertAction(
                label = CoreUiStrings.eat_reminder_extend.withArgs(EatReminder.EXTEND_MINUTES)
            ) { eatReminder().extend() },
            // "+5 min" already is the delay, so a "Silence 5 min" beside it would be two buttons five minutes apart.
            canMute = false,
            // The watch rings this one itself (`EatReminderWatch`), so telling it as well would show two reminders.
            tellWatch = false,
            onAnswered = { eatReminder().stop() }
        )

    /** One of the app's own alarms, raised now or booked; a booked one gets the time of its booking. */
    private fun alert(
        key: String,
        status: String,
        title: String,
        sound: AlarmSound?,
        action: AlertAction?,
        canMute: Boolean,
        tellWatch: Boolean,
        onAnswered: (() -> Unit)? = null
    ): Alert {
        // The app's own kind for this alarm; it is filed as the app's, not under the pump
        val kind = CoreAlert.ofRunAlarmKey(key)
        return Alert(
            kind = kind,
            key = key,
            // The kind's, which is critical for every kind of runAlarm: each caller is telling the user that something
            // they rely on did not happen, and the alarm screen and the ringing card are what they always got.
            severity = kind.severity,
            // The caller's title is the headline on the alarm screen and on the notification, and its status is the
            // message under it - which is how this looked before every alarm became an alert.
            title = TextRef.Literal(title),
            text = TextRef.Literal(status),
            raisedAt = dateUtil.now(),
            action = action,
            lifetime = AlertLifetime.EVENT,
            notificationTitle = title,
            canMute = canMute,
            tellWatch = tellWatch,
            // Null has always meant the default alarm sound here, not silence: the Android path resolved it to ERROR
            // in the channel and in the player, and only a test ever passed null.
            sound = sound ?: AlarmSound.ERROR,
            onAnswered = onAnswered
        )
    }

    override fun stopAlarm(reason: String) {
        aapsLogger.debug(LTag.CORE, "stopAlarm: $reason")
        alerts.silenceAll()
        // What still rings is the card of a driver that does not use the alerts yet
        notificationManager().muteAllAlarms()
    }

    /** The alert that the watch shows, or with none named the one that the user hears. */
    private fun answered(source: String?, key: String?): Pair<String, String>? =
        if (source != null && key != null) source to key else alerts.sounding?.let { it.source to it.key }

    /** When the card that sounds is not an alert, all there is to do is to take the card away. */
    override fun dismissAlarm(reason: String, source: String?, key: String?) {
        val (alertSource, alertKey) = answered(source, key) ?: return stopAlarm(reason)
        aapsLogger.debug(LTag.CORE, "dismissAlarm $alertSource/$alertKey: $reason")
        alerts.dismiss(alertSource, alertKey)
    }

    /**
     * Quiet now, ringing again in [minutes].
     *
     * A silence of the one alert that is ringing, not a mute of everything: the card goes back without its sound, so
     * the phone is quiet, and the stored silence brings it back - after a restart too, and on iOS through a
     * notification scheduled for that moment. A second alarm that is also ringing keeps ringing, which is the point
     * of silencing one rather than all.
     *
     * When the sounding card is not an alert at all - a driver that still posts its own alarm, until step 3 reaches
     * it - there is nothing to silence for a time, so this silences everything instead. The user gets quiet either way;
     * what they do not get is the alarm coming back, and the log says so.
     */
    override fun muteAlarm(minutes: Int?, reason: String, source: String?, key: String?) {
        val (alertSource, alertKey) = answered(source, key) ?: run {
            aapsLogger.debug(LTag.CORE, "muteAlarm: nothing ringing is an alert, silencing everything ($reason)")
            stopAlarm(reason)
            return
        }
        aapsLogger.debug(LTag.CORE, "muteAlarm $alertSource/$alertKey for ${minutes ?: "its usual"} min: $reason")
        alerts.silence(alertSource, alertKey, minutes)
    }

    /**
     * Resolved as its raiser, not silenced as the user: a silence is the user's answer, which ends the timer, and +5 min
     * ends this alarm right after it moved the timer.
     */
    override fun stopEatReminderAlarm() {
        aapsLogger.debug(LTag.CORE, "stopEatReminderAlarm")
        alerts.resolve(UiInteraction.SOURCE, UiInteraction.KEY_EAT_REMINDER)
    }
}
