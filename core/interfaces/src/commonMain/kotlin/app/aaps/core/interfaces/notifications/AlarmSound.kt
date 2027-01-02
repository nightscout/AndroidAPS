package app.aaps.core.interfaces.notifications

import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertSetting
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.keys.interfaces.TextRef

/**
 * One of the alarm sounds AAPS ships.
 *
 * These used to travel as bare `R.raw.*` ints. An id is Android only, so it kept every declaring
 * file out of common code, and it carried two further problems that this type removes:
 *
 * - **Two different "no sound".** `runAlarm` took `soundId: Int = 0` while `AapsNotification` took a
 *   nullable id, and the player guarded with `if (soundRes == 0) return` in two places. Absence is
 *   now spelled `null`, once, and the compiler enforces it.
 * - **An id in an Intent.** The chosen sound is passed to the full screen alarm activity as an
 *   extra, and a resource id is a build specific number - the same value means something else in
 *   the next build. The stable [name] travels instead.
 *
 * Deliberately a closed set: the sound files are in `:core:ui/res/raw`, one per entry, with the name [fileName].
 * To add one, add an entry here. The `when` in the Android resolver then does not compile until it is handled.
 *
 * There are two sorts. The [general] ones are offered for every alert kind. The others have a [bg]: they come from Trio
 * (`ACKNOWLEDGEMENTS.md`) and are offered only for the BG alarms they were made for ([bgSoundsFor]).
 *
 * The [name] is stored with the user's choice: never change one.
 *
 * [title] is the name the user sees: on the Android alarm channels and in the sound choice of an alert kind. For a BG
 * alarm sound it is the name of its theme.
 */
enum class AlarmSound(val title: TextRef, val fileName: String, val bg: BgSound? = null) {

    /** Standard alarm. */
    ALARM(InterfacesStrings.alarm_channel_standard, "alarm.mp3"),

    /** Urgent alarm - used for the Nightscout urgent announcement path. */
    URGENT_ALARM(InterfacesStrings.alarm_channel_urgent, "urgentalarm.mp3"),

    /** General error. */
    ERROR(InterfacesStrings.alarm_channel_error, "error.mp3"),

    /** Bolus delivery failure. */
    BOLUS_ERROR(InterfacesStrings.alarm_channel_bolus_error, "boluserror.mp3"),

    /** The "time to eat" timer. A soft kitchen timer, so it is not taken for a warning. */
    EAT_REMINDER(InterfacesStrings.alarm_channel_eat_reminder, "eatreminder.mp3"),

    BG_URGENT_LOW_ACOUSTIC_MILD(BgSound(BgAlert.URGENT_LOW, BgSoundTheme.ACOUSTIC, BgSoundVariant.MILD), "bg_urgent_low_acoustic_mild.m4a"),
    BG_URGENT_LOW_ACOUSTIC_MEDIUM(BgSound(BgAlert.URGENT_LOW, BgSoundTheme.ACOUSTIC, BgSoundVariant.MEDIUM), "bg_urgent_low_acoustic_medium.m4a"),
    BG_URGENT_LOW_ACOUSTIC_HARSH(BgSound(BgAlert.URGENT_LOW, BgSoundTheme.ACOUSTIC, BgSoundVariant.HARSH), "bg_urgent_low_acoustic_harsh.m4a"),
    BG_URGENT_LOW_ELECTRONIC_MILD(BgSound(BgAlert.URGENT_LOW, BgSoundTheme.ELECTRONIC, BgSoundVariant.MILD), "bg_urgent_low_electronic_mild.m4a"),
    BG_URGENT_LOW_ELECTRONIC_MEDIUM(BgSound(BgAlert.URGENT_LOW, BgSoundTheme.ELECTRONIC, BgSoundVariant.MEDIUM), "bg_urgent_low_electronic_medium.m4a"),
    BG_URGENT_LOW_ELECTRONIC_HARSH(BgSound(BgAlert.URGENT_LOW, BgSoundTheme.ELECTRONIC, BgSoundVariant.HARSH), "bg_urgent_low_electronic_harsh.m4a"),
    BG_URGENT_LOW_VOICE_AMY(BgSound(BgAlert.URGENT_LOW, BgSoundTheme.VOICE, BgSoundVariant.AMY), "bg_urgent_low_voice_amy.m4a"),
    BG_URGENT_LOW_VOICE_BRYCE(BgSound(BgAlert.URGENT_LOW, BgSoundTheme.VOICE, BgSoundVariant.BRYCE), "bg_urgent_low_voice_bryce.m4a"),
    BG_LOW_ACOUSTIC_MILD(BgSound(BgAlert.LOW, BgSoundTheme.ACOUSTIC, BgSoundVariant.MILD), "bg_low_acoustic_mild.m4a"),
    BG_LOW_ACOUSTIC_MEDIUM(BgSound(BgAlert.LOW, BgSoundTheme.ACOUSTIC, BgSoundVariant.MEDIUM), "bg_low_acoustic_medium.m4a"),
    BG_LOW_ACOUSTIC_HARSH(BgSound(BgAlert.LOW, BgSoundTheme.ACOUSTIC, BgSoundVariant.HARSH), "bg_low_acoustic_harsh.m4a"),
    BG_LOW_ELECTRONIC_MILD(BgSound(BgAlert.LOW, BgSoundTheme.ELECTRONIC, BgSoundVariant.MILD), "bg_low_electronic_mild.m4a"),
    BG_LOW_ELECTRONIC_MEDIUM(BgSound(BgAlert.LOW, BgSoundTheme.ELECTRONIC, BgSoundVariant.MEDIUM), "bg_low_electronic_medium.m4a"),
    BG_LOW_ELECTRONIC_HARSH(BgSound(BgAlert.LOW, BgSoundTheme.ELECTRONIC, BgSoundVariant.HARSH), "bg_low_electronic_harsh.m4a"),
    BG_LOW_VOICE_AMY(BgSound(BgAlert.LOW, BgSoundTheme.VOICE, BgSoundVariant.AMY), "bg_low_voice_amy.m4a"),
    BG_LOW_VOICE_BRYCE(BgSound(BgAlert.LOW, BgSoundTheme.VOICE, BgSoundVariant.BRYCE), "bg_low_voice_bryce.m4a"),
    BG_HIGH_ACOUSTIC_MILD(BgSound(BgAlert.HIGH, BgSoundTheme.ACOUSTIC, BgSoundVariant.MILD), "bg_high_acoustic_mild.m4a"),
    BG_HIGH_ACOUSTIC_MEDIUM(BgSound(BgAlert.HIGH, BgSoundTheme.ACOUSTIC, BgSoundVariant.MEDIUM), "bg_high_acoustic_medium.m4a"),
    BG_HIGH_ACOUSTIC_HARSH(BgSound(BgAlert.HIGH, BgSoundTheme.ACOUSTIC, BgSoundVariant.HARSH), "bg_high_acoustic_harsh.m4a"),
    BG_HIGH_ELECTRONIC_MILD(BgSound(BgAlert.HIGH, BgSoundTheme.ELECTRONIC, BgSoundVariant.MILD), "bg_high_electronic_mild.m4a"),
    BG_HIGH_ELECTRONIC_MEDIUM(BgSound(BgAlert.HIGH, BgSoundTheme.ELECTRONIC, BgSoundVariant.MEDIUM), "bg_high_electronic_medium.m4a"),
    BG_HIGH_ELECTRONIC_HARSH(BgSound(BgAlert.HIGH, BgSoundTheme.ELECTRONIC, BgSoundVariant.HARSH), "bg_high_electronic_harsh.m4a"),
    BG_HIGH_VOICE_AMY(BgSound(BgAlert.HIGH, BgSoundTheme.VOICE, BgSoundVariant.AMY), "bg_high_voice_amy.m4a"),
    BG_HIGH_VOICE_BRYCE(BgSound(BgAlert.HIGH, BgSoundTheme.VOICE, BgSoundVariant.BRYCE), "bg_high_voice_bryce.m4a"),
    BG_PREDICTED_LOW_VOICE_AMY(BgSound(BgAlert.PREDICTED_LOW, BgSoundTheme.VOICE, BgSoundVariant.AMY), "bg_predicted_low_voice_amy.m4a"),
    BG_PREDICTED_LOW_VOICE_BRYCE(BgSound(BgAlert.PREDICTED_LOW, BgSoundTheme.VOICE, BgSoundVariant.BRYCE), "bg_predicted_low_voice_bryce.m4a"),
    BG_FALLING_FAST_VOICE_AMY(BgSound(BgAlert.FALLING_FAST, BgSoundTheme.VOICE, BgSoundVariant.AMY), "bg_falling_fast_voice_amy.m4a"),
    BG_FALLING_FAST_VOICE_BRYCE(BgSound(BgAlert.FALLING_FAST, BgSoundTheme.VOICE, BgSoundVariant.BRYCE), "bg_falling_fast_voice_bryce.m4a"),
    BG_RISING_FAST_VOICE_AMY(BgSound(BgAlert.RISING_FAST, BgSoundTheme.VOICE, BgSoundVariant.AMY), "bg_rising_fast_voice_amy.m4a"),
    BG_RISING_FAST_VOICE_BRYCE(BgSound(BgAlert.RISING_FAST, BgSoundTheme.VOICE, BgSoundVariant.BRYCE), "bg_rising_fast_voice_bryce.m4a");

    constructor(bg: BgSound, fileName: String) : this(bg.theme.title, fileName, bg)

    /** [fileName] without its extension: the name of the Android resource, and part of the id of its channels. */
    val baseName: String get() = fileName.substringBefore('.')

    /**
     * The sound to play for an alert of [kind] when the user chose this one for its row. A row such as Lows holds more
     * than one alarm. A tone is the same for all of them, but a voice must say the alarm that rings: "low" is wrong
     * while glucose falls fast from a normal value. Persistent high has no voice of its own and uses the one of high.
     */
    fun forKind(kind: AlertKind): AlarmSound {
        val chosen = bg?.takeIf { it.theme == BgSoundTheme.VOICE } ?: return this
        val alarm = if (kind == BgAlert.PERSISTENT_HIGH) BgAlert.HIGH else kind
        return entries.firstOrNull { it.bg?.alarm == alarm && it.bg.theme == chosen.theme && it.bg.variant == chosen.variant } ?: this
    }

    companion object {

        /** The sounds offered for every alert kind. */
        val general: List<AlarmSound> = entries.filter { it.bg == null }

        /** The BG alarm sounds offered on the row of [setting]. Empty for a row that has none. */
        fun bgSoundsFor(setting: AlertSetting): List<AlarmSound> {
            val alarm = when (setting) {
                BgAlert.URGENT_LOW  -> BgAlert.URGENT_LOW
                AlertGroup.BG_LOWS  -> BgAlert.LOW
                AlertGroup.BG_HIGHS -> BgAlert.HIGH
                else                -> return emptyList()
            }
            return entries.filter { it.bg?.alarm == alarm }
        }
    }
}
