package app.aaps.core.interfaces.notifications

import app.aaps.core.interfaces.alerts.AlertCard
import kotlin.time.Clock

data class AapsNotification(
    val id: NotificationId,
    val instanceKey: Int,
    val text: String,
    val level: NotificationLevel,
    val date: Long = Clock.System.now().toEpochMilliseconds(),
    val validTo: Long = 0L,
    val sound: AlarmSound? = null,
    val actions: List<NotificationAction> = emptyList(),
    val validityCheck: (() -> Boolean)? = null,
    /**
     * The title this alarm is announced with, on the system notification and on the watch.
     *
     * Null means "whatever the level is called", which is what every notification used to get: the watch was always
     * told "Urgent alarm" whatever had rung. `UiInteraction.runAlarm` has always carried a title from its caller and
     * sent it to the watch itself; now that its alarms are cards like any other, the card has to carry it or the
     * title is lost. Only the alarm path sets it.
     */
    val alarmTitle: String? = null,
    /** The card of an alert: how it is answered. Null for every other card. */
    val alertCard: AlertCard? = null,
    /**
     * Whether the watch is told this alarm is ringing.
     *
     * False only for an alarm the watch rings by itself - the "time to eat" timer. Everything else tells it, which
     * is what every card did before this field existed.
     */
    val tellWatch: Boolean = true,
    /** Its [sound] rings in Do Not Disturb and silent mode whatever the user's override says: urgent low only. */
    val breakThroughDnd: Boolean = false,
    /**
     * Android: a ringtone of the phone the user chose for this alarm (`_docs/ALARMS.md`, step 2e), played instead of
     * [sound]. [sound] stays the fallback: a ringtone that was deleted or cannot be read must not leave the alarm silent.
     */
    val ringtoneUri: String? = null,
    /**
     * The text of the system notification and the watch, when it is not [text]. An alert's card starts its text with
     * the alert's title, because the card in the app has no title line; the system notification and the watch show
     * that title above the text already ([alarmTitle]), so they get the alert's text alone. Only the alarm path sets it.
     */
    val systemText: String? = null,
    /**
     * Its alarm vibrates until it is answered instead of playing [sound], on the phone and on the watch: the user chose
     * Vibrate for its kind ([app.aaps.core.interfaces.alerts.AlertChoice.VIBRATE]). [sound] is still set, so it is
     * the alarm that owns the sound slot, and the fallback where the phone cannot vibrate.
     */
    val vibrateOnly: Boolean = false
) {

    /** What the system notification and the watch show under the title. */
    val systemBody: String get() = systemText ?: text

    /**
     * Whether the notification list opens by itself for it when the user comes to AAPS: an important card that the user
     * has not seen in another place. An alert has its alarm screen or its system notification, so the list does not open
     * for it, also after the answer (decided 2026-12-17: an alarm is in one place at a time).
     */
    val opensList: Boolean get() = alertCard == null && level.priority <= NotificationLevel.IMPORTANT.priority
}
