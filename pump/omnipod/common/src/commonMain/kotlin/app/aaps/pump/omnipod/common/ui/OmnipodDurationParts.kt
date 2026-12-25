package app.aaps.pump.omnipod.common.ui

/**
 * Which wording a "how long ago" text needs, and the numbers that go in it.
 *
 * `readableDuration` in `:core:interfaces` picks the wording and the numbers in one step, and it can only do that on
 * Android, because it reads the plural forms from the resource table. iOS has no such table, so the choice is split in
 * two: this file picks the wording and the numbers, which is ordinary arithmetic and the same everywhere, and the
 * platform spells each number with its unit and its plural form.
 *
 * The boundaries are a copy of `readableDuration`'s, so a copy can drift. `OmnipodDurationPartsParityTest` runs both
 * over the same inputs and fails when they stop agreeing.
 *
 * A negative input lands in [MomentsAgo], because its seconds are below ten. That is what `readableDuration` does with
 * one too, so neither platform needs a clamp: a pump clock a little ahead of the phone reads "moments ago" on both.
 */
internal sealed interface OmnipodDurationParts {

    /** Under ten seconds. */
    data object MomentsAgo : OmnipodDurationParts

    /** Ten seconds to under a minute. */
    data object LessThanAMinute : OmnipodDurationParts

    data class Minutes(val minutes: Int) : OmnipodDurationParts
    data class Hours(val hours: Int) : OmnipodDurationParts
    data class HoursAndMinutes(val hours: Int, val minutes: Int) : OmnipodDurationParts
    data class Days(val days: Int) : OmnipodDurationParts
    data class DaysAndHours(val days: Int, val hours: Int) : OmnipodDurationParts
}

/**
 * The wording and the numbers for [millis] ago.
 *
 * @param millis how long ago, in milliseconds
 */
internal fun omnipodDurationParts(millis: Long): OmnipodDurationParts {
    val seconds = millis / 1000
    val minutes = seconds / 60
    val hours = minutes / 60

    return when {
        seconds < 10           -> OmnipodDurationParts.MomentsAgo
        seconds < 60           -> OmnipodDurationParts.LessThanAMinute
        seconds < 60 * 60      -> OmnipodDurationParts.Minutes(minutes.toInt())

        seconds < 24 * 60 * 60 -> {
            val minutesLeft = (minutes % 60).toInt()
            if (minutesLeft > 0) OmnipodDurationParts.HoursAndMinutes(hours.toInt(), minutesLeft)
            else OmnipodDurationParts.Hours(hours.toInt())
        }

        else                   -> {
            val days = (hours / 24).toInt()
            val hoursLeft = (hours % 24).toInt()
            if (hoursLeft > 0) OmnipodDurationParts.DaysAndHours(days, hoursLeft)
            else OmnipodDurationParts.Days(days)
        }
    }
}
