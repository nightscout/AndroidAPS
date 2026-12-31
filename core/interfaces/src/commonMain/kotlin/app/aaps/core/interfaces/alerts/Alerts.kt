package app.aaps.core.interfaces.alerts

import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.keys.interfaces.TextRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * How bad an alert is. The raiser picks it; the core picks the sound, the card level and whether the alarm screen
 * opens. A raiser never passes a notification level, and a driver never a sound. See `_docs/PUMP_DESIGN.md`, section 2,
 * and `_docs/ALARMS.md`, section 6.
 */
enum class AlertSeverity {

    /**
     * Insulin delivery has stopped or is not safe, a CGM gives no readings, or the glucose is urgent. Rings and opens
     * the alarm screen until the user acts.
     */
    CRITICAL,

    /** The user must act soon: low reservoir, low battery, the pump, patch or sensor expires. A card and one sound. */
    WARNING,

    /** For information only. A card, no sound. */
    INFO
}

/**
 * How an alert ends. The one real difference between a pump's alert and the app's own, and the reason both can use
 * this one path. See `_docs/PUMP_DESIGN.md`, section 8.
 */
enum class AlertLifetime {

    /**
     * The raiser owns it: it lasts until the pump drops it or its action clears it. Neither [Alerts.silence] nor
     * [Alerts.dismiss] ends it: it rings again when its time is over and the cause is still there. Silenced, its card
     * stays without sound; dismissed, its card stays away until it rings again, except the card of a protected kind,
     * which stays without sound for as long as the cause lasts. Every pump alert is one of these.
     */
    CONDITION,

    /**
     * The user owns it: answering it ends it. Dismiss or a swipe resolves it and it does not come back. A bolus error
     * is one of these - nobody will ever resolve it from the pump side - and so is the "time to eat" timer. Only a
     * silence with a length ("Silence 5 min") delays it.
     */
    EVENT
}

/**
 * What raised an alert, which decides how its announcement is written (`_docs/ALARMS.md`, section 6). The core writes
 * one announcement per alert, on the master only.
 */
enum class AlertOrigin {

    /** A pump driver: the announcement is filed under the active pump, with its type and serial. */
    PUMP,

    /** The app itself (`"aaps"`): the announcement is the app's own, with no pump identity. */
    APP,

    /** A CGM driver (`"eversense"`): the announcement is written as the app's own, with no pump identity. */
    CGM,

    /**
     * Nightscout: the alert came from a record that is already there. Nothing is written, or the announcement would
     * come back as a new one.
     */
    NIGHTSCOUT
}

/**
 * A kind of alert. On each phone the user chooses [AlertChoice] for its [group], or for the kind itself when it has no
 * group or is an exception (`_docs/ALARMS.md`, section 6). Each raiser has its own catalogue: [CoreAlert] for the app,
 * one for each driver.
 */
interface AlertKind : AlertSetting {

    /** Unique in the whole app and stable: an exception the user set for it is stored under it. Never change it. */
    override val id: String

    /** The group whose choice and sound it follows, or null for a kind that is its own row in the settings. */
    val group: AlertGroup? get() = null

    /** Where the settings show it: its group's section, else the app's. */
    val section: AlertSection get() = group?.section ?: AlertSection.APP

    /** Who raises alerts of this kind: "aaps", or a driver's id ("carelevo"). */
    val source: String

    /** What kind of raiser that is; it decides how the announcement is written. */
    val origin: AlertOrigin

    /** Its name in the alert settings. */
    override val title: TextRef

    /**
     * A safety kind: urgent low, or a kind with an event that affects dosing ([DosingEffect.affectsDosing]: insulin
     * delivery stopped or not safe, no BG or a BG that cannot be trusted). It always rings: the user cannot set it to
     * Silent or Off. A ringing one is still silenced for a while, as every alert. The same as its group's.
     */
    override val isProtected: Boolean

    /**
     * Whether the core writes the announcement of an alert of this kind (on the master, while "Create announcements
     * from errors" is on). False for a BG alarm (every phone raises its own), an alert from Nightscout (its record is
     * there already) and carbs required (the loop writes its own, under its own setting).
     */
    val announced: Boolean get() = true

    /**
     * The levels its alerts ring with on Ring: [AlertSeverity.CRITICAL] an alarm that rings until answered,
     * [AlertSeverity.WARNING] one sound, [AlertSeverity.INFO] a card. Shown in the alert settings, so the user knows
     * before it happens what to expect (decided 2026-11-27: "not clear when I can expect an Alarm and when just a card").
     * Empty where something else sets it: each BG rule has its own, shown with the rule.
     */
    val levels: Set<AlertSeverity> get() = emptySet()
}

/** What the user chose for a kind of alert, on this phone only. Stored by name: never rename one. */
enum class AlertChoice {

    /** The default: as its severity says. */
    RING,

    /**
     * As [RING], with the phone and the watch vibrating instead of making a sound (decided 2026-11-26): an alarm
     * vibrates until it is answered, a chime once. Only where the phone can vibrate ([AlertPlatform.canVibrate]); where
     * it cannot, it rings.
     */
    VIBRATE,

    /** A card only: no sound, no alarm screen, and the watch is not told. */
    SILENT,

    /** Not shown. It is still written to the log and the history. */
    OFF;

    /** It rings, by sound or by vibration: its alarm screen and chime come as usual. */
    val rings: Boolean get() = this == RING || this == VIBRATE
}

/**
 * What the user chose for alerts of [kind], by the stored [choices] ([Alerts.choices]): its own (an exception, or the choice
 * of a kind with no group), else its group's, else its default (Ring; Off for missed BG readings). A protected kind always
 * rings.
 */
fun chosenFor(kind: AlertKind, choices: Map<String, AlertChoice>): AlertChoice =
    if (kind.isProtected) AlertChoice.RING
    else choices[kind.id] ?: kind.group?.let { choices[it.id] } ?: kind.defaultChoice

/** What this phone does with an alert of [kind] at [now]: [chosenFor], but Silent while the kind is paused ([Alerts.pauses]). */
fun Alerts.choiceAt(kind: AlertKind, now: Long): AlertChoice {
    val chosen = chosenFor(kind, choices.value)
    val paused = !kind.isProtected && (pauses.value[kind.id] ?: 0L) > now
    return if (chosen.rings && paused) AlertChoice.SILENT else chosen
}

/** A step the user can start from the alert, for example "clear the alarm on the patch" or "+5 min". */
class AlertAction(
    val label: TextRef,
    /**
     * A pump driver runs it through the command queue, a CGM driver on its own thread. Returns true when the step was
     * done (or started, for a raiser that ends the alert itself).
     */
    val run: suspend () -> Boolean
)

/**
 * The answers an alert offers where there is room for a few buttons only: its system notification and the watch. The
 * alarm screen has the same Dismiss and more lengths ([Alerts.silenceLengths]). See [Alert.answers].
 */
data class AlertAnswers(
    /** Dismiss: [Alerts.dismiss], on every paired phone for a BG alarm. */
    val dismiss: Boolean,
    /** One Silence button for each length, in minutes: [Alerts.silence], on this phone only. */
    val silenceMinutes: List<Int>
)

class Alert(
    /** Which kind it is: the user's choice for that kind decides whether it rings, and it names the raiser. */
    val kind: AlertKind,
    /** Stable id inside [source]. Raising the same key again updates the alert; it does not ring again. */
    val key: String,
    val severity: AlertSeverity,
    /** Resources, not resolved text, so the core resolves them when it shows them. A pump value goes in as an argument. */
    val title: TextRef,
    val text: TextRef? = null,
    /**
     * When the pump raised it, from the pump or the driver's own store - never the time of the call. A driver that
     * raises it again after a restart passes the same time, so a silence the user gave it still holds. A new
     * occurrence of the same condition has a new time and rings at once.
     */
    val raisedAt: Long,
    val action: AlertAction? = null,
    /** Default [AlertLifetime.CONDITION], because a pump driver always raises one. */
    val lifetime: AlertLifetime = AlertLifetime.CONDITION,
    /**
     * The title of the system notification and of the watch's alarm. A pump alert leaves it null and is shown with
     * its [title]; the app's own alarms pass the title their caller gave, and then the card text is [text] alone.
     */
    val notificationTitle: String? = null,
    /**
     * Whether this alarm can be delayed: the "Silence 5 min" of an alarm that ends when it is answered
     * ([AlertLifetime.EVENT]; one that lasts has a button per silence length instead).
     *
     * False for an alarm whose own action is already the delay - the "time to eat" timer, where "+5 min" moves the
     * timer rather than ringing the same reminder again, and two buttons five minutes apart would only confuse.
     */
    val canMute: Boolean = true,
    /**
     * Whether the watch is told this alarm is ringing.
     *
     * False only for an alarm the watch rings by itself, which is the "time to eat" timer (`EatReminderWatch`).
     * Telling it as well would show the phone's alarm next to the watch's own for one reminder.
     */
    val tellWatch: Boolean = true,
    /**
     * Which sound a CRITICAL alert rings with, or null for the one its severity picks.
     *
     * **A pump driver leaves this null** - it says how bad the alert is and the core picks the sound, which is the
     * rule in `_docs/PUMP_DESIGN.md`. It is here for the app's own alarms, which have always chosen between a bolus
     * error, the eat reminder and the plain alarm, and would otherwise all sound the same.
     */
    val sound: AlarmSound? = null,
    /**
     * Its usual time: how long it stays quiet after a Dismiss, and after a silence with no length picked (a swipe). A BG
     * alarm takes it from its kind (`BgAlert.silenceMinutes`: an urgent low short, a high longer).
     */
    val silenceMinutes: Int = Alerts.SILENCE_MINUTES,
    /** Rings in Do Not Disturb and silent mode whatever the user's override setting says. Urgent low only. */
    val breakThroughDnd: Boolean = false,
    /**
     * How bad it is now, for an alert that gets better and worse under one [key]: the BG alarm. Raised again it is the same
     * alert, whatever its [raisedAt], until its raiser resolves it. It rings again, also over a silence or a Dismiss, when it
     * got worse than the user was told ([AlertStage.covers]). Null for every other alert, which rings once per occurrence.
     * Not saved with a booking.
     */
    val stage: AlertStage? = null,
    /**
     * How bad it is for the other phones: the [stage] that a Dismiss takes to them ([SharedSilence]). It is worse than
     * [stage] when a part of the alarm makes no sound on this phone, by the user's choice, and rings on another one: a high
     * that is Off here. This phone must not ring for that part, so it is not in [stage].
     */
    val sharedStage: AlertStage? = stage,
    /**
     * For an [AlertLifetime.EVENT]: run once when the user answers it - Dismiss, or a swipe of its notification or
     * card. Not when its raiser resolves it, and not when its own [action] ends it.
     *
     * Only the "time to eat" timer sets it: answering its alarm ends the timer, so the overview does not go on showing
     * "the time is up" ([EatReminder.stop]). Not saved with a booking, like [action]: the timer books its alarm again at
     * every app start.
     */
    val onAnswered: (() -> Unit)? = null
) {

    /** Who raised it: a driver ("carelevo", "eversense"), or "aaps" for the app's own alarms. */
    val source: String get() = kind.source

    /** What kind of raiser that is; it decides how the announcement is written. */
    val origin: AlertOrigin get() = kind.origin

    /**
     * Whether it has a Dismiss where it rings (decided 2026-12-17): an [AlertLifetime.EVENT], which is over then, and a
     * BG alarm, which then goes away on every phone. A fault of a pump or a CGM that lasts has none: the user silences it, or
     * does something about it with its [action].
     */
    val canDismiss: Boolean get() = lifetime == AlertLifetime.EVENT || source == BgAlert.SOURCE

    /** Its buttons on the system notification and on the watch. Android shows three at most. */
    val answers: AlertAnswers
        get() = AlertAnswers(
            dismiss = canDismiss,
            silenceMinutes = when {
                lifetime == AlertLifetime.EVENT    -> if (canMute) listOf(UiInteraction.MUTE_MINUTES) else emptyList()
                canDismiss                         -> if (severity == AlertSeverity.CRITICAL) listOf(15) else listOf(15, 30)
                severity == AlertSeverity.CRITICAL -> listOf(15, 30)
                else                               -> listOf(5, 15, 30)
            }
        )
}

/**
 * The one way to tell the user about something that needs an answer: a pump's alert, a CGM's, or the app's own. It
 * was named `PumpAlerts` while only pumps used it (renamed 2026-11-21). The core shows it, rings, silences, writes the
 * announcement and tells the watch, the same for every driver and every platform.
 */
interface Alerts {

    /**
     * Every alert raised and not resolved yet, in the order they were raised. Also one the user turned off
     * ([AlertChoice.OFF]): it is still there, only not shown, so its raiser resolves it as any other.
     */
    val active: StateFlow<List<Alert>>

    /**
     * The user's choices on this phone, by [AlertSetting.id]: of a group, of a kind with no group, and of a kind set
     * apart from its group (an exception, which may also be Ring). A kind does what its own entry, else its group's,
     * says, else its [AlertSetting.defaultChoice].
     */
    val choices: StateFlow<Map<String, AlertChoice>>

    /**
     * Sets what this phone does with alerts of [setting], and applies it at once to the ones that are active. For a
     * kind of a group it is an exception, kept until [clearChoice]. A protected one always rings, so the call is
     * ignored for it.
     */
    fun setChoice(setting: AlertSetting, choice: AlertChoice)

    /** Removes the exception of [kind]: it follows its group again, or rings when it has none. Applied at once. */
    fun clearChoice(kind: AlertKind)

    /**
     * The pauses on this phone: kind id to the end of its pause (epoch ms). A paused kind that rings is
     * [AlertChoice.SILENT] until then - its card is shown, nothing rings - and what is still active of it rings when
     * the pause ends. A pause that ended is gone from the map.
     */
    val pauses: StateFlow<Map<String, Long>>

    /**
     * Pauses [kinds] on this phone until [until] (`_docs/ALARMS.md`, step 2d): before sport or a meal. Pausing a
     * kind again moves the end. A protected kind is never paused; "until switched on again" is the Silent choice.
     */
    fun pause(kinds: Collection<AlertKind>, until: Long)

    /** Ends the pause of [kinds] now: what is active of them rings, when the kind rings. */
    fun resume(kinds: Collection<AlertKind>)

    /**
     * The sound the user chose on this phone (`_docs/ALARMS.md`, step 2e), by [AlertSetting.id]: a kind of a group
     * plays its group's, any other kind its own. One that is not in it plays its alert's own sound. Each phone its own,
     * as the choice to ring.
     */
    val sounds: StateFlow<Map<String, AlertSound>>

    /** Sets the sound of [setting] on this phone; null: the alert's own sound again. It applies from the next ring. */
    fun setSound(setting: AlertSetting, sound: AlertSound?)

    /**
     * Plays [kind]'s sound on this phone (its group's, when it has one) as an alert of [severity] would ring, for
     * [TEST_SECONDS]: CRITICAL the alarm sound, WARNING the chime. The user asked for it, so it sounds also in Do Not
     * Disturb, whatever the override says (decided 2026-11-26). [vibrate]: it vibrates instead, with no sound, as a
     * kind set to Vibrate rings; where the phone cannot vibrate it plays the sound. Nothing is played while an alarm
     * is sounding: a test must never stop a real one.
     *
     * A CRITICAL test also shows as an alarm does: a notification on this phone ([AlertPlatform.showTest]) and the
     * alarm on the watch, so the user sees that it gets there. An answer on the watch ([silence] or [dismiss] with
     * [TEST_KEY]) ends the test. A new test ends the one before.
     *
     * @return false when nothing was played because an alarm is sounding
     */
    fun test(kind: AlertKind, severity: AlertSeverity, vibrate: Boolean = false): Boolean

    /**
     * A BG alarm was dismissed on another phone: the same alarm goes away here too, as [dismiss] does it, and its alarm
     * screen closes. Kept for a while for an alert this phone has not raised yet. One that is over, or from a clock far
     * ahead, changes nothing, and a longer silence of this phone's own stays.
     */
    fun applySharedSilence(silence: SharedSilence)

    /**
     * Until when (epoch ms) the active alert of [source] and [key] is silenced, or 0 when it is not silenced or not
     * active. For a raiser that extends a silence itself, as the BG alarms' smart silence does.
     */
    fun silencedUntil(source: String, key: String): Long

    /**
     * The line that says until when the active alert of [source] and [key] is silenced, as "Silenced until 01:25", or null
     * when it is not silenced or not active. Its card and its alarm screen show it: a silenced alert keeps its card while it
     * lasts, and without the line the user could not see that the silence holds (a tester, 2026-12-24).
     */
    fun silenceNote(source: String, key: String): String? = null

    /**
     * The alert whose card is ringing now, or null.
     *
     * For the watch, where the user cannot pick one: its buttons act on whatever is making the noise. It is the alert of
     * the card that has the sound in the notification list. That list selects urgent low first, then a card with a sound,
     * then a card that only vibrates. Of equal cards it selects the newest.
     *
     * It is null when the card with the sound is not an alert. A driver that still posts its own alarm has such a card.
     * `UiInteraction.muteAlarm` silences everything in that case.
     */
    val sounding: Alert?

    /** The pump reports this alert. */
    fun raise(alert: Alert)

    /** The pump says it is gone, or the user's action cleared it. Stops the sound, removes the card. */
    fun resolve(source: String, key: String)

    /** The pump is removed, discarded or stopped: every alert of [source] ends. */
    fun resolveAll(source: String)

    /**
     * Silence: quiet on this phone only, for [minutes] (decided 2026-12-17). Its card stays without sound, its alarm
     * screen closes, its system notification goes, and it rings again here when the time is over. A protected kind is
     * silenced for [PROTECTED_SILENCE_MAX_MINUTES] at most. Called by the alarm screen, the notification and the watch,
     * never by a driver.
     *
     * [minutes] null is a swipe: [Alert.silenceMinutes], and an [AlertLifetime.EVENT] ends, as with [dismiss].
     */
    fun silence(source: String, key: String, minutes: Int? = null)

    /** [silence] with no length for every alert that rings now: the snooze of the watch, which names no alarm. */
    fun silenceAll()

    /**
     * Dismiss: the alarm goes away on this phone, and a BG alarm on every paired phone, the master included
     * (decided 2026-12-17). Here at once, never waiting for the others: a phone with no connection stops ringing too.
     * Where this phone has no link to the others, or its role may not answer the master's alarms, only here.
     *
     * An [AlertLifetime.EVENT] ends. An [AlertLifetime.CONDITION] that is still there rings again after its usual time
     * ([Alert.silenceMinutes]), on every phone where it was dismissed. Until then it has no card, only a protected kind
     * keeps its card, without sound.
     */
    fun dismiss(source: String, key: String)

    /**
     * Whether [dismiss] of an alert of [source] is for every paired phone now: a BG alarm, while this phone has the link to
     * the others. Its button has the phone badge then.
     */
    fun dismissesEverywhere(source: String): Boolean = false

    /**
     * Its raiser makes a silence longer, as the smart silence of the BG alarms does. Not the user's answer: a dismissed
     * alert stays dismissed, a silenced one keeps its card.
     */
    fun snooze(source: String, key: String, minutes: Int)

    /**
     * The alert whose alarm screen should be up on this phone, as its source and its key, or null for none. An alert
     * takes it when it rings as CRITICAL or when the user opens it, and gives it back when it is answered, wherever that
     * was: on the screen, on the notification, on the watch or on another phone. The screen closes then.
     */
    val alarmScreen: StateFlow<Pair<String, String>?> get() = NO_SCREEN

    /**
     * Called by the alarm screen when the user opened it from the alert's system notification, so [alarmScreen] names
     * the alert that it shows.
     *
     * @return false when the alert is not active: there is nothing to show
     */
    fun screenOpened(source: String, key: String): Boolean = false

    /**
     * Called by the alarm screen when it shows the alert and the user did not open it from a notification, so [alarmScreen]
     * names the alert that is really on the screen: the screen of an older alarm comes back when the user opens AAPS, and
     * the user may have opened and left the screen of another one meanwhile. Does nothing for an alert that was answered.
     */
    fun screenShown(source: String, key: String) = Unit

    /**
     * Called by the alarm screen: run the alert's action, as its button on the card does. A call while the action of
     * this alert runs does nothing.
     */
    fun act(source: String, key: String)

    /**
     * The alerts whose action runs now, each as its source and its key. A pump takes some seconds for an action, and
     * in that time the button that started it is shown as busy and cannot be pressed. An implementation that runs no
     * actions has none.
     */
    val acting: StateFlow<Set<Pair<String, String>>> get() = NONE_ACTING

    /**
     * Books [alert] to be raised at [at] (epoch ms), also when the app does not run then: the platform rings or wakes
     * the app at that time (`_docs/ALARMS.md`, step 1e). Booking the same source and key again moves it. A booking
     * found more than [LATE_LIMIT_MINUTES] after its time (the phone was off) is dropped, not rung late.
     *
     * The booking is saved, so it rings also after the process ended, but its [Alert.action] is not: a raiser whose
     * alert has an action books it again at every app start, as the "time to eat" timer does.
     *
     * @return false when this phone cannot book it (Android: exact alarms not allowed). Nothing is booked then, and
     *   the caller tells the user.
     */
    fun schedule(alert: Alert, at: Long): Boolean

    /** Takes back a booking that has not rung yet. Harmless when there is none. An alert already raised stays. */
    fun unschedule(source: String, key: String)

    companion object {

        private val NONE_ACTING: StateFlow<Set<Pair<String, String>>> = MutableStateFlow(emptySet())
        private val NO_SCREEN: StateFlow<Pair<String, String>?> = MutableStateFlow(null)

        /** A booking this late is dropped: a reminder for something long past is no use. */
        const val LATE_LIMIT_MINUTES = 2

        /** How long [test] plays an alarm sound. */
        const val TEST_SECONDS = 5

        /** The key of a [test], on this phone and on the watch. No alert of a raiser has it. */
        const val TEST_KEY = "test"

        /**
         * The usual time of an alert: how long it is quiet after a Dismiss or a swipe. When it ends and the alert is still
         * active, it rings again (decided 2026-11-19).
         */
        const val SILENCE_MINUTES = 30

        /** The longest silence of a protected kind: insulin delivery stopped or not safe must not wait long. */
        const val PROTECTED_SILENCE_MAX_MINUTES = 30

        /**
         * The silence lengths the alarm screen offers, in minutes: one button each, one tap silences and closes
         * (decided 2026-11-26; it was a row of five to pick from, then a button).
         */
        private val SILENCE_LENGTHS = listOf(15, 30, 60)

        /** How long "Pause all BG alarms" on the alarm screen pauses them, in minutes (decided 2026-11-26). */
        const val PAUSE_ALL_MINUTES = 60

        /** The silence lengths the alarm screen offers for an alert of [kind]: a protected kind only the short ones. */
        fun silenceLengths(kind: AlertKind): List<Int> =
            if (kind.isProtected) SILENCE_LENGTHS.filter { it <= PROTECTED_SILENCE_MAX_MINUTES } else SILENCE_LENGTHS
    }
}

/**
 * What a platform does for alerts beyond the notification list, which already owns the card and the sound.
 */
interface AlertPlatform {

    /**
     * Whether the phone can vibrate without a sound, also from the background, for [AlertChoice.VIBRATE]. Android
     * can. iOS cannot (a notification without a sound does not vibrate) and the desktop has nothing to vibrate, so
     * they do not offer the choice, and a Vibrate stored on another phone rings there.
     */
    val canVibrate: Boolean get() = false

    /**
     * Bring up the alarm screen for [alert], also when the app is in the background. [vibrate]: the alert starts to ring
     * now, so a phone that shows the screen at once vibrates one time with it, as a notification does. False where it
     * rings already, where the user opened it, and for an alarm that vibrates by itself ([AlertChoice.VIBRATE]).
     */
    fun showAlarmScreen(alert: Alert, vibrate: Boolean)

    /**
     * The alerts that ring on this phone now and are not answered, CRITICAL and WARNING, told after every change of one
     * of them. For a platform that keeps a system notification for each of them (Android): an alert that is not in
     * [alerts] any more has none, and one with a new text gets it without another sound. Nothing to do where the
     * system notification is the card's own (iOS).
     */
    fun ringing(alerts: List<Alert>) = Unit

    /**
     * A WARNING alert: show it as a system notification with one sound: [sound], or on Android the user's ringtone
     * [ringtoneUri], with [sound] as its fallback. [vibrateOnly]: it vibrates once instead, with no sound.
     * [breakThroughDnd]: it sounds in Do Not Disturb whatever the override says, for a test the user asked for.
     */
    fun chime(alert: Alert, sound: AlarmSound, ringtoneUri: String? = null, vibrateOnly: Boolean = false, breakThroughDnd: Boolean = false)

    /**
     * The test of a CRITICAL alert ([Alerts.test]): show [alert] as the system notification of an alarm, with no
     * sound and no buttons, so the test looks as the alarm will. The alarm player plays the sound. [withdrawn] takes it
     * back. Nothing to do where an alarm has no system notification of its own while the app is open (iOS, the desktop).
     */
    fun showTest(alert: Alert) = Unit

    /**
     * The alert is silenced until [until] (epoch ms). The core rings it again itself when the time comes, but only
     * while its process runs: a platform that cannot run a timer in the background (iOS) schedules the ring here.
     */
    fun snoozed(alert: Alert, until: Long)

    /** The alert ended, or rings again now: take back whatever [chime] or [snoozed] left for it. */
    fun withdrawn(source: String, key: String)

    /**
     * [alert] is booked for [at] (epoch ms) and must happen also when the app does not run then. Android wakes the
     * app with an exact alarm, and the core raises it. iOS cannot run the app at a time, so it books a notification
     * that rings by itself ([ring] false: no sound, for a kind the user made silent); the core raises the alert when
     * the app runs next.
     *
     * @return false when the phone cannot book it
     */
    fun book(alert: Alert, at: Long, ring: Boolean): Boolean

    /** The booking of [source]/[key] is taken back, or it was raised: take back what [book] left. */
    fun unbook(source: String, key: String)
}
