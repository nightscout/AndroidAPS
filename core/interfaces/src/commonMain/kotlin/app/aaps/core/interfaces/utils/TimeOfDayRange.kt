package app.aaps.core.interfaces.utils

/**
 * Tells if a time on the clock is in a daily time range.
 *
 * All three values are seconds from midnight on the clock (08:30 is 30 600). The range includes [from] and [to].
 * A range whose [to] is before its [from] goes over midnight: 20:00 to 02:00 has 23:00 and 01:00 in it, and it
 * does not have 12:00.
 *
 * The phone and the watch use this one rule for the time range of a QuickWizard entry, so the two cannot give
 * different answers. Give it the time on the clock, not the seconds that passed since midnight: on the day of a
 * daylight saving change those two are one hour apart.
 */
fun secondsOfDayInRange(secondsOfDay: Int, from: Int, to: Int): Boolean =
    if (to >= from) secondsOfDay in from..to
    else secondsOfDay >= from || secondsOfDay <= to
