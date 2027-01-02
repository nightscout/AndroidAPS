package app.aaps.core.interfaces.notifications

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.BgAlert
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AlarmSoundTest {

    @Test
    fun only_the_low_and_high_rows_have_bg_sounds() {
        val withSounds = (AlertGroup.entries + BgAlert.entries).filter { AlarmSound.bgSoundsFor(it).isNotEmpty() }

        assertEquals(listOf(AlertGroup.BG_LOWS, AlertGroup.BG_HIGHS, BgAlert.URGENT_LOW), withSounds)
    }

    @Test
    fun each_of_these_rows_has_every_theme_and_variant_once() {
        val all = BgSoundTheme.entries.flatMap { theme -> theme.variants.map { theme to it } }

        for (setting in listOf(BgAlert.URGENT_LOW, AlertGroup.BG_LOWS, AlertGroup.BG_HIGHS))
            assertEquals(all, AlarmSound.bgSoundsFor(setting).mapNotNull { s -> s.bg?.let { it.theme to it.variant } })
    }

    @Test
    fun the_general_sounds_are_the_five_of_aaps() {
        assertEquals(
            listOf(AlarmSound.ALARM, AlarmSound.URGENT_ALARM, AlarmSound.ERROR, AlarmSound.BOLUS_ERROR, AlarmSound.EAT_REMINDER),
            AlarmSound.general
        )
    }

    @Test
    fun a_voice_says_the_alarm_that_rings() {
        val low = AlarmSound.BG_LOW_VOICE_BRYCE
        assertEquals(AlarmSound.BG_LOW_VOICE_BRYCE, low.forKind(BgAlert.LOW))
        assertEquals(AlarmSound.BG_FALLING_FAST_VOICE_BRYCE, low.forKind(BgAlert.FALLING_FAST))
        assertEquals(AlarmSound.BG_PREDICTED_LOW_VOICE_BRYCE, low.forKind(BgAlert.PREDICTED_LOW))

        val high = AlarmSound.BG_HIGH_VOICE_AMY
        assertEquals(AlarmSound.BG_RISING_FAST_VOICE_AMY, high.forKind(BgAlert.RISING_FAST))
        assertEquals(AlarmSound.BG_HIGH_VOICE_AMY, high.forKind(BgAlert.PERSISTENT_HIGH))
    }

    @Test
    fun a_tone_is_the_same_for_every_alarm_of_the_row() {
        assertEquals(AlarmSound.BG_LOW_ACOUSTIC_HARSH, AlarmSound.BG_LOW_ACOUSTIC_HARSH.forKind(BgAlert.FALLING_FAST))
        assertEquals(AlarmSound.ERROR, AlarmSound.ERROR.forKind(BgAlert.FALLING_FAST))
    }

    @Test
    fun each_bg_sound_has_its_own_file() {
        val bg = AlarmSound.entries - AlarmSound.general.toSet()

        assertEquals(AlarmSound.entries.size, AlarmSound.entries.map { it.fileName }.toSet().size)
        assertTrue(bg.all { it.fileName == "${it.name.lowercase()}.m4a" })
    }
}
