package app.aaps.core.interfaces.ui

import app.aaps.core.interfaces.notifications.AlarmSound

/**
 * The app's own alarms: the ones AAPS raises about itself rather than the ones a pump reports.
 *
 * A bolus that failed, the "time to eat" timer, an automation reminder. They are
 * [app.aaps.core.interfaces.alerts.Alert]s with
 * [app.aaps.core.interfaces.alerts.AlertLifetime.EVENT], raised under the source `aaps`, so they are one
 * card in the notification list with one sound owner, exactly like a pump's alert. See `_docs/PUMP_DESIGN.md`,
 * section 8.
 *
 * This interface used to also carry two Android activity classes. They are
 * [app.aaps.core.interfaces.ui.AndroidActivities] now: every reader of them was Android, and the only other
 * implementation pointed both at a class that is not an activity, which is what made it plain they did not belong in
 * shared code.
 */
interface UiInteraction {

    /**
     * Raise an alarm: a card that rings, and an alarm screen over whatever the user is looking at.
     *
     * @param key what makes two alarms the same alarm. Raising the same key again updates the alarm that is already
     *   there instead of adding a second one; a different key is a second card, silenced on its own. Before this
     *   existed there was one alarm at a time and a new one replaced whatever was shown, so a bolus error and a
     *   pump-unreachable alarm overwrote each other.
     * @param status the message, shown on the card and on the alarm screen
     * @param title the title, shown on the system notification and on the watch
     * @param sound the alarm sound. Null is the default alarm sound, not silence - which is what it has always
     *   meant here, because the Android path resolved it to `ERROR` in both the channel and the player.
     */
    fun runAlarm(key: String, status: String, title: String, sound: AlarmSound? = null)

    /**
     * The alarm of the "time to eat" timer ([app.aaps.core.interfaces.alerts.EatReminder]). The same alarm as
     * [runAlarm], and its screen and notification offer +5 min, which moves the timer rather than delaying the alarm.
     */
    fun runEatReminderAlarm(status: String, title: String)

    /**
     * [runAlarm], booked to ring at [at] (epoch ms), also when the app does not run then
     * ([app.aaps.core.interfaces.alerts.Alerts.schedule]). Booking the same [key] again moves it.
     *
     * @return false when this phone cannot book it; the caller tells the user
     */
    fun scheduleAlarm(at: Long, key: String, status: String, title: String, sound: AlarmSound? = null): Boolean

    /** [runEatReminderAlarm], booked to ring at [at]. Booking it again moves it. False when it cannot be booked. */
    fun scheduleEatReminderAlarm(at: Long, status: String, title: String): Boolean

    /** Takes back the booking of [key] that has not rung yet. An alarm already ringing is not touched. */
    fun cancelScheduledAlarm(key: String)

    /**
     * Quiet on this phone: everything that rings is silenced ([app.aaps.core.interfaces.alerts.Alerts.silenceAll]).
     *
     * No key, because the surfaces that call this - a swipe of the alarm on the watch, the quick snooze there - give the
     * user no way to pick one; "stop this noise" is all they can say. What an alarm does next follows from what it is: one
     * of the app's own is over and does not come back, while one that lasts rings again after its usual time.
     */
    fun stopAlarm(reason: String)

    /**
     * Dismiss on the watch: the alarm goes away, a BG alarm on every paired phone
     * ([app.aaps.core.interfaces.alerts.Alerts.dismiss]). Another alarm that rings too goes on.
     *
     * [source] and [key] name the alert that the watch shows. Null, from a watch app that does not send them: the alarm that
     * the user hears.
     */
    fun dismissAlarm(reason: String, source: String? = null, key: String? = null) = stopAlarm(reason)

    /**
     * Silence for [minutes] on the watch: the alarm goes quiet on this phone now and rings again after [minutes], on the
     * phone and on the watch, unless it was answered in between. The wait is stored, so it survives a restart of AAPS.
     * [minutes] null is a swipe there: its usual time. [source] and [key] as in [dismissAlarm].
     */
    fun muteAlarm(minutes: Int?, reason: String, source: String? = null, key: String? = null) = stopAlarm(reason)

    /**
     * Ends the alarm of the "time to eat" timer and nothing else. Only the master's timer calls this. Not the user's
     * answer, so the timer is not stopped by it ([app.aaps.core.interfaces.alerts.Alert.onAnswered]).
     */
    fun stopEatReminderAlarm()

    companion object {

        /** The one silence length of an alarm that ends when it is answered. */
        const val MUTE_MINUTES = 5

        /** The source every alarm of the app's own is raised under, as a pump driver uses its own name. */
        const val SOURCE = "aaps"

        /** A command the user started that the pump did not carry out, for example a bolus. */
        const val KEY_COMMAND_FAILED = "command-failed"

        /** A new insulin is in the pump, but its basal program could not be written ([app.aaps.core.interfaces.alerts.CoreAlert.INSULIN_CHANGE_FAILED]). */
        const val KEY_INSULIN_CHANGE_FAILED = "insulin-change-failed"

        /** The "time to eat" timer. */
        const val KEY_EAT_REMINDER = "eat-reminder"

        /** The Alarm action of an automation rule. */
        const val KEY_AUTOMATION_ALARM = "automation-timer"
    }
}
