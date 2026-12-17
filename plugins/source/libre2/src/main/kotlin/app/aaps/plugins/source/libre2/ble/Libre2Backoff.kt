package app.aaps.plugins.source.libre2.ble

/**
 * The wait before the next connect (acceptance D4).
 *
 * The sensor advertises only for a short time each minute, so after a link that brought data the
 * next connect starts at once. Each try after that without a data frame waits longer, up to
 * [MAX_DELAY_MS]. This stops a loop without a pause when the sensor closes each link.
 * A data frame sets the count back to 0.
 */
class Libre2Backoff {

    /** Tries since the last data frame. */
    var failures: Int = 0
        private set

    /** Call when a data frame comes in. */
    fun onData() {
        failures = 0
    }

    /** Call for each new try. Returns the wait in ms, at least [minimum]. */
    fun nextDelay(minimum: Long): Long {
        failures++
        return maxOf(minimum, delayFor(failures))
    }

    fun reset() {
        failures = 0
    }

    companion object {

        const val FIRST_DELAY_MS = 5_000L
        const val MAX_DELAY_MS = 60_000L

        /** 1 try: 0. Then 5 s, 10 s, 20 s, 40 s, and 60 s from then on. */
        fun delayFor(failures: Int): Long =
            if (failures <= 1) 0L
            else (FIRST_DELAY_MS shl (failures - 2).coerceAtMost(4)).coerceAtMost(MAX_DELAY_MS)
    }
}
