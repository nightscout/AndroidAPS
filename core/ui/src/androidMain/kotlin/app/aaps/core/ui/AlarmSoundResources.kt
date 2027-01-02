package app.aaps.core.ui

import androidx.annotation.RawRes
import app.aaps.core.interfaces.notifications.AlarmSound

/**
 * The Android resource behind an [AlarmSound].
 *
 * This is the single place that knows sounds are `R.raw` files at all, which is what lets every
 * declaring interface stay free of Android. It lives in `:core:ui` because that is the module owning
 * the audio files; the `when` is exhaustive, so a new [AlarmSound] fails to compile until it is
 * given a file here.
 */
@get:RawRes
val AlarmSound.rawRes: Int
    get() = when (this) {
        AlarmSound.ALARM                           -> R.raw.alarm
        AlarmSound.URGENT_ALARM                    -> R.raw.urgentalarm
        AlarmSound.ERROR                           -> R.raw.error
        AlarmSound.BOLUS_ERROR                     -> R.raw.boluserror
        AlarmSound.EAT_REMINDER                    -> R.raw.eatreminder

        AlarmSound.BG_URGENT_LOW_ACOUSTIC_MILD     -> R.raw.bg_urgent_low_acoustic_mild
        AlarmSound.BG_URGENT_LOW_ACOUSTIC_MEDIUM   -> R.raw.bg_urgent_low_acoustic_medium
        AlarmSound.BG_URGENT_LOW_ACOUSTIC_HARSH    -> R.raw.bg_urgent_low_acoustic_harsh
        AlarmSound.BG_URGENT_LOW_ELECTRONIC_MILD   -> R.raw.bg_urgent_low_electronic_mild
        AlarmSound.BG_URGENT_LOW_ELECTRONIC_MEDIUM -> R.raw.bg_urgent_low_electronic_medium
        AlarmSound.BG_URGENT_LOW_ELECTRONIC_HARSH  -> R.raw.bg_urgent_low_electronic_harsh
        AlarmSound.BG_URGENT_LOW_VOICE_AMY         -> R.raw.bg_urgent_low_voice_amy
        AlarmSound.BG_URGENT_LOW_VOICE_BRYCE       -> R.raw.bg_urgent_low_voice_bryce
        AlarmSound.BG_LOW_ACOUSTIC_MILD            -> R.raw.bg_low_acoustic_mild
        AlarmSound.BG_LOW_ACOUSTIC_MEDIUM          -> R.raw.bg_low_acoustic_medium
        AlarmSound.BG_LOW_ACOUSTIC_HARSH           -> R.raw.bg_low_acoustic_harsh
        AlarmSound.BG_LOW_ELECTRONIC_MILD          -> R.raw.bg_low_electronic_mild
        AlarmSound.BG_LOW_ELECTRONIC_MEDIUM        -> R.raw.bg_low_electronic_medium
        AlarmSound.BG_LOW_ELECTRONIC_HARSH         -> R.raw.bg_low_electronic_harsh
        AlarmSound.BG_LOW_VOICE_AMY                -> R.raw.bg_low_voice_amy
        AlarmSound.BG_LOW_VOICE_BRYCE              -> R.raw.bg_low_voice_bryce
        AlarmSound.BG_HIGH_ACOUSTIC_MILD           -> R.raw.bg_high_acoustic_mild
        AlarmSound.BG_HIGH_ACOUSTIC_MEDIUM         -> R.raw.bg_high_acoustic_medium
        AlarmSound.BG_HIGH_ACOUSTIC_HARSH          -> R.raw.bg_high_acoustic_harsh
        AlarmSound.BG_HIGH_ELECTRONIC_MILD         -> R.raw.bg_high_electronic_mild
        AlarmSound.BG_HIGH_ELECTRONIC_MEDIUM       -> R.raw.bg_high_electronic_medium
        AlarmSound.BG_HIGH_ELECTRONIC_HARSH        -> R.raw.bg_high_electronic_harsh
        AlarmSound.BG_HIGH_VOICE_AMY               -> R.raw.bg_high_voice_amy
        AlarmSound.BG_HIGH_VOICE_BRYCE             -> R.raw.bg_high_voice_bryce
        AlarmSound.BG_PREDICTED_LOW_VOICE_AMY      -> R.raw.bg_predicted_low_voice_amy
        AlarmSound.BG_PREDICTED_LOW_VOICE_BRYCE    -> R.raw.bg_predicted_low_voice_bryce
        AlarmSound.BG_FALLING_FAST_VOICE_AMY       -> R.raw.bg_falling_fast_voice_amy
        AlarmSound.BG_FALLING_FAST_VOICE_BRYCE     -> R.raw.bg_falling_fast_voice_bryce
        AlarmSound.BG_RISING_FAST_VOICE_AMY        -> R.raw.bg_rising_fast_voice_amy
        AlarmSound.BG_RISING_FAST_VOICE_BRYCE      -> R.raw.bg_rising_fast_voice_bryce
    }
