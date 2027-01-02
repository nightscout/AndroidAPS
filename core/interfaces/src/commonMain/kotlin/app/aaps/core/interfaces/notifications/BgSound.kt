package app.aaps.core.interfaces.notifications

import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.keys.interfaces.TextRef

/** What makes an [AlarmSound] a BG alarm sound: the [alarm] it was made for, its [theme] and its [variant]. */
data class BgSound(val alarm: BgAlert, val theme: BgSoundTheme, val variant: BgSoundVariant)

/**
 * A set of BG alarm sounds, one line in the sound menu. The user picks one of its [variants] below the menu. The first
 * choice of a theme starts with [defaultVariant].
 */
enum class BgSoundTheme(val title: TextRef, val variants: List<BgSoundVariant>, val defaultVariant: BgSoundVariant) {

    ACOUSTIC(InterfacesStrings.bg_sound_acoustic, BgSoundVariant.LEVELS, BgSoundVariant.MEDIUM),
    ELECTRONIC(InterfacesStrings.bg_sound_electronic, BgSoundVariant.LEVELS, BgSoundVariant.MEDIUM),

    /** A voice that says the alarm. Its words are true only for one alarm, see [AlarmSound.forKind]. */
    VOICE(InterfacesStrings.bg_sound_voice, BgSoundVariant.VOICES, BgSoundVariant.AMY)
}

/** How urgent a tone sounds, or who speaks. Each one is its own recording. */
enum class BgSoundVariant(val title: TextRef) {

    MILD(InterfacesStrings.bg_sound_mild),
    MEDIUM(InterfacesStrings.bg_sound_medium),
    HARSH(InterfacesStrings.bg_sound_harsh),
    AMY(TextRef.Literal("Amy")),
    BRYCE(TextRef.Literal("Bryce"));

    companion object {

        val LEVELS = listOf(MILD, MEDIUM, HARSH)
        val VOICES = listOf(AMY, BRYCE)
    }
}
