package app.aaps.plugins.source.libre2

import app.aaps.core.data.model.TrendArrow
import app.aaps.plugins.source.libre2.decoding.Libre2Result
import app.aaps.plugins.source.libre2.decoding.SENSOR_EPOCH_SECONDS
import kotlin.math.abs

/** One glucose value with its time, ready to store. */
data class Libre2Reading(val timestamp: Long, val mgdl: Int, val trend: TrendArrow)

/**
 * The readings of one result: the history points, oldest first, and the current value. [current] is null when the
 * result has no current value, and for a sensor that makes no more records. A history point never takes its place.
 */
data class Libre2ReadingSet(val history: List<Libre2Reading>, val current: Libre2Reading?) {

    val all: List<Libre2Reading> get() = history + listOfNotNull(current)
}

/**
 * Turns a result of the decoding into readings with real times.
 */
object Libre2Readings {

    /**
     * The sensor's range in mg/dL. The decoding gives 39 for a value under it and 501 for a value over it. Those are
     * not readings (acceptance B2): they are dropped, never stored as a real 39 or 501. As the Dexcom G7 driver does:
     * reject, do not coerce.
     */
    const val MIN_MGDL = 40
    const val MAX_MGDL = 500
    /** A sensor start this far ahead of the phone is still accepted. */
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

    fun trend(code: Int): TrendArrow = when (code) {
        1    -> TrendArrow.SINGLE_DOWN
        2    -> TrendArrow.FORTY_FIVE_DOWN
        3    -> TrendArrow.FLAT
        4    -> TrendArrow.FORTY_FIVE_UP
        5    -> TrendArrow.SINGLE_UP
        else -> TrendArrow.NONE
    }

    fun startMillis(startAlgorithmSecs: Long): Long = (startAlgorithmSecs + SENSOR_EPOCH_SECONDS) * 1000

    /**
     * The sensor insertion time to record, or null to record nothing (acceptance B5).
     * A start of 0 is "no start". A start in the future, more than [MAX_FUTURE_MS] ahead of the
     * phone, is a wrong clock or a bad scan: recording it would give a wrong sensor age.
     */
    fun insertionMillis(startAlgorithmSecs: Long, nowMillis: Long): Long? =
        startAlgorithmSecs.takeIf { it > 0 }?.let { startMillis(it) }?.takeIf { it <= nowMillis + MAX_FUTURE_MS }

    /**
     * The current reading and the valid history points, oldest first. [time] gives each sensor minute its phone time: the
     * current value is never in the future (acceptance B1), see [Libre2SensorTime.seen].
     *
     * A scan after the end of the sensor gives its last value again. That value is hours old, so it is a history point and
     * not the current value: nothing may take it for a new one.
     */
    fun from(result: Libre2Result, time: Libre2SensorTime): Libre2ReadingSet {
        if (result.status != 0) return Libre2ReadingSet(emptyList(), null)
        // A history point never takes the place of a missing current value: it is older, and it has no trend.
        val current = Libre2Reading(time.timeOf(result.minute), result.glucose, trend(result.trend))
            .takeIf { result.hasGlucose && inRange(result.glucose) }
        val history = result.history
            .filter { it.isValid && it.minute < result.minute && it.minute !in time.done && inRange(it.glucose) }
            .sortedBy { it.minute }
            .distinctBy { it.minute }
            .map { Libre2Reading(time.timeOf(it.minute), it.glucose, TrendArrow.NONE) }
        if (result.minutesAfterEnd > 0) {
            val last = current?.takeIf { result.minute !in time.done }?.copy(trend = TrendArrow.NONE)
            return Libre2ReadingSet(history + listOfNotNull(last), null)
        }
        return Libre2ReadingSet(history, current)
    }

    /** True for a value in the sensor's range. A value out of it is not a reading (B2). */
    fun inRange(mgdl: Int): Boolean = mgdl in MIN_MGDL..MAX_MGDL
}
