package app.aaps.plugins.source.libre2

import kotlin.math.abs

/**
 * Ties the minutes of a sensor to the phone clock. Pure Kotlin, one per sensor, kept over an app restart.
 *
 * The sensor counts minutes with its own clock, which can run some minutes per day fast or slow. A time made of the
 * sensor start plus the sensor minute therefore moves away from the real time: a value then looks old, or it lies in the
 * future. So the driver keeps the phone time of minute 0 ([zero]), compares it with each value that comes in, and
 * corrects it in small steps. The spacing of the stored values stays close to one minute.
 *
 * @property zero the phone time in ms of sensor minute 0, as it fits the newest minutes.
 * @property late how many Bluetooth frames in a row came later than their time says. One late frame is only a slow link.
 * @property done the quarter hours (sensor minutes) that were handled, so the history gives each one only once. A value
 *   that the user deleted does not come back.
 */
data class Libre2SensorTime(val zero: Long, val late: Int = 0, val done: Set<Int> = emptySet()) {

    fun timeOf(minute: Int): Long = zero + minute * MINUTE_MS

    /** The minute whose [timeOf] is [time]. */
    fun minuteOf(time: Long): Int = ((time - zero) / MINUTE_MS).toInt()

    /** [minute] is the newest minute of the sensor at the phone time [now]. An NFC scan can come at any time in the minute. */
    fun seen(minute: Int, now: Long, fromScan: Boolean): Libre2SensorTime {
        val ahead = timeOf(minute) - now
        val allowed = if (fromScan) MAX_AGE_SCAN_MS else MAX_AGE_FRAME_MS
        return when {
            // A big difference: the phone clock was changed, or no value came for a long time.
            ahead > MAX_AHEAD_MS || ahead < -MAX_BEHIND_MS -> copy(zero = now - minute * MINUTE_MS, late = 0)
            // A minute cannot come before it is over.
            ahead > 0                                      -> copy(zero = zero - minOf(ahead, STEP_MS), late = 0)
            ahead >= -allowed                              -> copy(late = 0)
            fromScan                                       -> this
            late + 1 < LATE_IN_ROW                         -> copy(late = late + 1)
            else                                           -> copy(zero = zero + minOf(-ahead - allowed, STEP_MS))
        }
    }

    /**
     * For a scan after the last minute of the sensor: [minute] was over [minutesAfterEnd] minutes before [now]. The times
     * stay when they fit that, because the stored values have them, and the clock of the sensor is not exact.
     */
    fun seenAfterEnd(minute: Int, now: Long, minutesAfterEnd: Int): Libre2SensorTime {
        val over = now - minutesAfterEnd * MINUTE_MS
        return if (timeOf(minute) <= now && abs(timeOf(minute) - over) <= MAX_END_DRIFT_MS) this
        else copy(zero = over - minute * MINUTE_MS, late = 0)
    }

    /** Marks the quarter hours of [history] as handled, and the one next to the stored minute [stored]. */
    fun handled(history: List<Int>, stored: Int?): Libre2SensorTime {
        val near = stored?.let { (it + QUARTER / 2) / QUARTER * QUARTER }?.takeIf { abs(it - stored) <= NEAR_MINUTES }
        val all = done + history + listOfNotNull(near)
        val newest = all.maxOrNull() ?: return this
        return copy(done = all.filter { it >= newest - KEEP_MINUTES }.toSet())
    }

    /** For the store. */
    fun write(): String = "$zero;$late;${done.sorted().joinToString(",")}"

    companion object {

        private const val MINUTE_MS = 60_000L

        /** The minutes between two history points. */
        private const val QUARTER = 15

        /** A stored value this close to a quarter hour stands for it: half of the longest reading interval. */
        private const val NEAR_MINUTES = 2

        /** Longer than the 8 hours of history that a sensor keeps. */
        private const val KEEP_MINUTES = 10 * 60

        /** The largest correction for one value. A sensor clock drifts less than this in a minute. */
        const val STEP_MS = 2_000L

        /** A frame comes some seconds after its minute, also when the link is made again each minute. */
        const val MAX_AGE_FRAME_MS = 20_000L

        /** A scan reads a minute until the next one is measured. */
        const val MAX_AGE_SCAN_MS = 75_000L

        /** More than this from the phone clock is corrected at once. */
        const val MAX_AHEAD_MS = 10_000L
        const val MAX_BEHIND_MS = 120_000L

        const val LATE_IN_ROW = 3

        /** A sensor clock that is 1% wrong is off by 7 minutes after 12 hours. */
        const val MAX_END_DRIFT_MS = 10 * MINUTE_MS

        /**
         * The first value of a sensor: the time from the sensor [start] (algorithm seconds) when it fits the phone clock,
         * so a sensor that was removed and scanned again keeps its times. Else the phone clock.
         */
        fun first(start: Long, minute: Int, now: Long): Libre2SensorTime {
            val fromStart = Libre2SensorTime(Libre2Readings.startMillis(start))
            val ahead = fromStart.timeOf(minute) - now
            return if (start > 0 && ahead in -MAX_AGE_SCAN_MS..MAX_AHEAD_MS) fromStart else Libre2SensorTime(now - minute * MINUTE_MS)
        }

        /** Reads [write]. Null when it is damaged. */
        fun read(text: String): Libre2SensorTime? {
            val parts = text.split(';')
            if (parts.size != 3) return null
            return Libre2SensorTime(
                zero = parts[0].toLongOrNull() ?: return null,
                late = parts[1].toIntOrNull() ?: 0,
                done = parts[2].split(',').mapNotNull { it.toIntOrNull() }.toSet()
            )
        }
    }
}
