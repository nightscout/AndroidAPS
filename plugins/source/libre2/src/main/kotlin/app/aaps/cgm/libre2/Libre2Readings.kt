package app.aaps.cgm.libre2

import app.aaps.cgm.libre2.nativelib.Libre2Result
import app.aaps.core.data.model.TrendArrow
import kotlin.math.abs

/** One glucose value with its time, ready to store. */
data class Libre2Reading(val timestamp: Long, val mgdl: Int, val trend: TrendArrow)

/**
 * Turns a native result into readings with real times. Pure Kotlin, so it can be unit tested
 * without the native library.
 */
object Libre2Readings {

    /** Same value as `Libre2Native.BASE_SECS`, kept here so tests do not load the native library. */
    const val BASE_SECS = 1262304000L

    /**
     * The sensor's range in mg/dL. The native code gives 39 for a value under it and 501 for a value over it. Those are
     * not readings (acceptance B2): they are dropped, never stored as a real 39 or 501. As the Dexcom G7 driver does:
     * reject, do not coerce.
     */
    const val MIN_MGDL = 40
    const val MAX_MGDL = 500
    /** A time this far ahead of the phone is still accepted (acceptance B1 allows 2 minutes). */
    const val MAX_FUTURE_MS = 60_000L
    /** The loop's doubled-value guard rejects gaps of 20 seconds or less. */
    const val MIN_SPACING_MS = 20_000L

    /** Keeps measured times unchanged and checks both sides, including backfilled values. */
    fun spaced(readings: List<Libre2Reading>, storedTimes: List<Long>): List<Libre2Reading> {
        val times = storedTimes.toMutableList()
        return readings.sortedBy { it.timestamp }.filter { reading ->
            if (times.any { abs(it - reading.timestamp) <= MIN_SPACING_MS }) false
            else {
                times += reading.timestamp
                true
            }
        }
    }

    /** When the time from the sensor start is further than this from now, we use now instead. */
    private const val MAX_CLOCK_DIFF = 15 * 60 * 1000L

    fun trend(code: Int): TrendArrow = when (code) {
        1    -> TrendArrow.SINGLE_DOWN
        2    -> TrendArrow.FORTY_FIVE_DOWN
        3    -> TrendArrow.FLAT
        4    -> TrendArrow.FORTY_FIVE_UP
        5    -> TrendArrow.SINGLE_UP
        else -> TrendArrow.NONE
    }

    fun startMillis(startAlgorithmSecs: Long): Long = (startAlgorithmSecs + BASE_SECS) * 1000

    /**
     * The sensor insertion time to record, or null to record nothing (acceptance B5).
     * A start of 0 is "no start". A start in the future, more than [MAX_FUTURE_MS] ahead of the
     * phone, is a wrong clock or a bad scan: recording it would give a wrong sensor age.
     */
    fun insertionMillis(startAlgorithmSecs: Long, nowMillis: Long): Long? =
        startAlgorithmSecs.takeIf { it > 0 }?.let { startMillis(it) }?.takeIf { it <= nowMillis + MAX_FUTURE_MS }

    /**
     * The current reading and the valid history points, oldest first.
     *
     * Times come from the sensor start plus the sensor minute. That gives the same time for the
     * same point on every scan, which the database needs to find duplicates. When that time does
     * not fit the phone clock, the current reading is put at [nowMillis] and history is counted back
     * from it.
     */
    fun from(result: Libre2Result, nowMillis: Long, withHistory: Boolean): List<Libre2Reading> {
        if (result.status != 0) return emptyList()
        val fromStart = result.start > 0 && abs(startMillis(result.start) + result.minute * 60_000L - nowMillis) <= MAX_CLOCK_DIFF
        fun timeOf(minute: Int): Long =
            if (fromStart) startMillis(result.start) + minute * 60_000L
            else nowMillis - (result.minute - minute) * 60_000L

        val readings = mutableListOf<Libre2Reading>()
        if (withHistory) {
            result.history
                .filter { it.isValid && it.minute < result.minute }
                .sortedBy { it.minute }
                .filter { inRange(it.glucose) }
                .forEach { readings += Libre2Reading(timeOf(it.minute), it.glucose, TrendArrow.NONE) }
        }
        if (result.hasGlucose && inRange(result.glucose)) readings += Libre2Reading(timeOf(result.minute), result.glucose, trend(result.trend))
        return readings.filter { it.timestamp <= nowMillis + MAX_FUTURE_MS }.distinctBy { it.timestamp }
    }

    /** True for a value in the sensor's range. A value out of it is not a reading (B2). */
    fun inRange(mgdl: Int): Boolean = mgdl in MIN_MGDL..MAX_MGDL
}
