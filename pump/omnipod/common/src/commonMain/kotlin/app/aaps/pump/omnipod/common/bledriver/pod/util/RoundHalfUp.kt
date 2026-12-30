package app.aaps.pump.omnipod.common.bledriver.pod.util

import kotlin.math.floor

/**
 * Rounds as Java's `Math.round` did, on every platform: to the nearest whole number, a half up (also for a negative
 * number: -2.5 gives -2), NaN gives 0, and a value out of range gives the nearest Long. `roundToLong` throws on NaN,
 * and on iOS it is `floor(value + 0.5)`, which gives 1 for the largest double below 0.5.
 */
internal fun roundHalfUp(value: Double): Long {
    if (value.isNaN()) return 0L
    val whole = floor(value)
    // exact: the part after the point of a double is a double
    return if (value - whole >= 0.5) whole.toLong() + 1 else whole.toLong()
}
