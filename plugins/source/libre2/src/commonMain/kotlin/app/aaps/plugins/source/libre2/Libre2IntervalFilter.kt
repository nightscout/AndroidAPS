package app.aaps.plugins.source.libre2

import app.aaps.core.data.model.TrendArrow
import kotlin.math.abs

/**
 * Decides which of the one-minute Bluetooth values are stored, for the reading interval setting
 * (`Libre2IntKey.ReadingInterval`, 1 to 5 minutes):
 *
 * - 1 minute: every value is stored as it is, with the sensor's own trend arrow.
 * - 2 to 5 minutes: a value is stored only when at least the interval minus 30 seconds has passed
 *   since the last stored value (see [minIntervalMs]). The value itself is not changed: the
 *   decoding already smooths it. The trend arrow is made from the change between the newest value
 *   and the value about 15 minutes before it, in mg/dL per minute (see [trendOf]). This is the same
 *   way the Trio iOS app (LibreTransmitter) does it for five-minute values.
 *
 * The filter sees every value, also at 1 minute, so it has the trend history and the time of the last
 * stored value when the interval is changed.
 *
 * Nightscout, Health Connect, the loop and the screen all read the stored values, so all of them get
 * the same values.
 *
 * Pure Kotlin and not thread safe: the caller must hold its own lock.
 */
class Libre2IntervalFilter {

    /** The one-minute values of the last 15 minutes, also the ones that are not stored. */
    private val recent = ArrayDeque<Libre2Reading>()

    /** Time of the last stored value, 0 when none is known. */
    var lastStored: Long = 0L
        private set

    /**
     * Sets the time of the last stored value when it is newer: from the database after a restart, and after each write
     * of a value that [offer] gave. [offer] does not set it, so a failed write, or a driver that is not active, does not
     * make the next value wait.
     */
    fun knownStored(timestamp: Long) {
        if (timestamp > lastStored) lastStored = timestamp
    }

    /**
     * Adds one current value. Returns the value to store, or null when the last stored value is too
     * new for [intervalMinutes].
     */
    fun offer(reading: Libre2Reading, intervalMinutes: Int): Libre2Reading? {
        if (recent.none { it.timestamp == reading.timestamp }) recent.addLast(reading)
        // Keep only the window that the trend needs.
        recent.removeAll { it.timestamp < reading.timestamp - TREND_WINDOW_MS || it.timestamp > reading.timestamp }
        // A last value far in the future was stored with a wrong phone clock. It must not block the values until then.
        val since = reading.timestamp - lastStored
        if (since > -MAX_AHEAD_MS && since < minIntervalMs(intervalMinutes)) return null
        return if (intervalMinutes <= 1) reading else reading.copy(trend = trendFor(reading))
    }

    /**
     * Compares the newest value with the oldest one of the last 15 minutes. When there is not yet
     * enough history (for example just after a restart), the sensor's own trend of [newest] is kept.
     */
    private fun trendFor(newest: Libre2Reading): TrendArrow {
        val oldest = recent.minByOrNull { it.timestamp } ?: return newest.trend
        val minutes = (newest.timestamp - oldest.timestamp) / 60_000.0
        if (minutes * 60_000 < MIN_TREND_SPAN_MS) return newest.trend
        return trendOf((newest.mgdl - oldest.mgdl) / minutes)
    }

    /**
     * Older values are only kept when they are not close to a value that is already stored (see
     * [backfillGapMs]), so they fill only real gaps. [stored] are the times of the stored values.
     */
    fun backfill(readings: List<Libre2Reading>, stored: List<Long>, intervalMinutes: Int): List<Libre2Reading> {
        val gap = backfillGapMs(intervalMinutes)
        val kept = mutableListOf<Long>().apply { addAll(stored) }
        return readings.filter { reading ->
            val far = kept.none { abs(it - reading.timestamp) < gap }
            if (far) kept += reading.timestamp
            far
        }
    }

    companion object {

        /**
         * A new value is used only this long after the last stored one: the interval minus 30
         * seconds, for timing jitter. 30 seconds at 1 minute, 4.5 minutes at 5 minutes.
         */
        fun minIntervalMs(intervalMinutes: Int): Long = intervalMinutes.coerceAtLeast(1) * 60_000L - 30_000L

        /**
         * A back filled value must be at least this far away from a stored one: half of the interval plus a minute.
         * 1.5 minutes at 1 minute, 3.5 minutes at 5 minutes. The time of a minute can move a little between the
         * value and its history point (see [Libre2SensorTime]), and then the same value must not be stored twice.
         */
        fun backfillGapMs(intervalMinutes: Int): Long = intervalMinutes.coerceAtLeast(1) * 30_000L + 60_000L

        /** The largest back fill gap, for reading the stored values around back filled ones. */
        const val MAX_BACKFILL_GAP_MS = 210_000L

        /** A last stored value further ahead than this has a wrong time. */
        private const val MAX_AHEAD_MS = 5 * 60_000L

        /** The oldest trend point is 15 minutes old. 30 seconds are added for timing jitter. */
        const val TREND_WINDOW_MS = 930_000L

        /** With less history than this, the sensor's own trend is used. */
        const val MIN_TREND_SPAN_MS = 300_000L

        /**
         * Trio's limits (LibreTransmitter `GetGlucoseTrend`), in mg/dL per minute.
         *
         * Two things are different on purpose, because they are bugs in Trio:
         * - Trio gives its trend points wrong times (0 to 6 minutes instead of 0 to 15 minutes), so
         *   its rates are about 2.5 times too high. Here the real times are used.
         * - Trio shows a flat arrow when glucose rises faster than 3.5 mg/dL per minute, and has no
         *   double up arrow. Here that is a double up arrow, like the double down arrow on the other side.
         *
         * A rate above 40 mg/dL per minute is not possible, so there is no arrow for it.
         */
        fun trendOf(mgdlPerMinute: Double): TrendArrow = when {
            mgdlPerMinute <= -3.5 -> TrendArrow.DOUBLE_DOWN
            mgdlPerMinute <= -2.0 -> TrendArrow.SINGLE_DOWN
            mgdlPerMinute <= -1.0 -> TrendArrow.FORTY_FIVE_DOWN
            mgdlPerMinute <= 1.0  -> TrendArrow.FLAT
            mgdlPerMinute <= 2.0  -> TrendArrow.FORTY_FIVE_UP
            mgdlPerMinute <= 3.5  -> TrendArrow.SINGLE_UP
            mgdlPerMinute <= 40.0 -> TrendArrow.DOUBLE_UP
            else                  -> TrendArrow.NONE
        }
    }
}
