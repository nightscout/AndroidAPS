package app.aaps.plugins.source.sibionics

/**
 * When the running sensor session started and when it ends, for the plugin screen.
 *
 * The end is the start plus the lifetime of the sensor type. It is shown only for the types whose
 * lifetime is known here:
 * - Sibionics 2: 32768 readings, one a minute. This is 22 days, 18 hours and 8 minutes.
 * - Sibionics 1 (EU and Chinese): 572 hours, the limit Juggluco uses.
 * - Hematonix: 14 days.
 *
 * For a GS3 no end is shown, as a wrong date is worse than none.
 *
 * @param startMs start of the session, as the sensor reported it
 * @param endMs the maker's end of the session, or null when the lifetime of the type is not known
 */
internal data class SibionicsSensorLife(val startMs: Long, val endMs: Long?) {

    private fun leftMs(nowMs: Long): Long = ((endMs ?: nowMs) - nowMs).coerceAtLeast(0L)

    /** Whole days left at [nowMs], never below zero. */
    fun daysLeft(nowMs: Long): Int = (leftMs(nowMs) / SibionicsConstants.DAY_MS).toInt()

    /** Whole hours left after the whole days at [nowMs], never below zero. */
    fun hoursLeft(nowMs: Long): Int = (leftMs(nowMs) % SibionicsConstants.DAY_MS / HOUR_MS).toInt()

    fun isOver(nowMs: Long): Boolean = endMs != null && nowMs >= endMs

    companion object {

        private const val HOUR_MS = 60L * 60L * 1000L

        /** Null while the sensor has not reported the start of its session yet. */
        fun of(startMs: Long, variant: SibionicsConstants.Variant): SibionicsSensorLife? =
            if (startMs > 0L) SibionicsSensorLife(startMs, lifetimeMs(variant)?.let { startMs + it }) else null

        private fun lifetimeMs(variant: SibionicsConstants.Variant): Long? = when (variant) {
            SibionicsConstants.Variant.SIBIONICS2 -> SIBIONICS2_READINGS * SibionicsConstants.READING_INTERVAL_MS
            SibionicsConstants.Variant.EU,
            SibionicsConstants.Variant.CHINESE    -> SIBIONICS1_LIFETIME_MS
            SibionicsConstants.Variant.HEMATONIX  -> HEMATONIX_LIFETIME_MS
            SibionicsConstants.Variant.GS3        -> null
        }

        /** A Sibionics 2 transmitter keeps this many readings, and its session ends with them. */
        private const val SIBIONICS2_READINGS = 32_768L
        private const val SIBIONICS1_LIFETIME_MS = 572L * HOUR_MS
        private const val HEMATONIX_LIFETIME_MS = 14L * SibionicsConstants.DAY_MS
    }
}
