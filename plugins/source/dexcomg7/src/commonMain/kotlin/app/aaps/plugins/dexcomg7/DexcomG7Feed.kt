package app.aaps.plugins.dexcomg7

/**
 * Where the loop's glucose comes from now: the phone's own link to the sensor, or only the readings
 * the watch sends back (direct to watch, [app.aaps.plugins.dexcomg7.keys.DexcomG7BooleanKey.WatchReadingsToLoop]).
 *
 * - [PHONE]: the phone got a reading of its own lately. The normal case.
 * - [WATCH_ONLY]: the phone lost the sensor, but the watch still sends readings. The loop runs, but
 *   only while the watch stays near the sensor and the phone. The user must know it, but without a sound: glucose
 *   still arrives, and this also happens at night. The sound stays with the signal loss alarm, when the watch stops too.
 * - [STARTING]: the plugin just started and no reading came yet. The times of the last readings
 *   are kept in memory only, so after a restart nothing says where the next one will come from.
 *   Shown until the first reading, or for [FRESH_MS] at most.
 * - [NONE]: no recent reading from either. The usual signal loss alarm takes care of it.
 */
internal enum class DexcomG7Feed {

    PHONE,
    WATCH_ONLY,
    STARTING,
    NONE;

    companion object {

        /** Two reading intervals and one minute: one missed reading does not change the source. */
        const val FRESH_MS: Long = 11L * 60L * 1000L

        fun isFresh(readingAtMs: Long?, nowMs: Long): Boolean = readingAtMs != null && nowMs - readingAtMs < FRESH_MS

        /** @param startedAtMs when the plugin started, null when not known (then never [STARTING]) */
        fun of(lastPhoneReadingAtMs: Long?, lastWatchReadingAtMs: Long?, nowMs: Long, startedAtMs: Long? = null): DexcomG7Feed = when {
            isFresh(lastPhoneReadingAtMs, nowMs) -> PHONE
            isFresh(lastWatchReadingAtMs, nowMs) -> WATCH_ONLY
            lastPhoneReadingAtMs == null && lastWatchReadingAtMs == null && isFresh(startedAtMs, nowMs) -> STARTING
            else                                 -> NONE
        }
    }
}

/**
 * @param watchOnlySinceMs while [feed] is [DexcomG7Feed.WATCH_ONLY]: the phone's last own reading,
 *   or when the watch-only time was first seen if the phone had none since the app started.
 */
internal data class DexcomG7FeedState(
    val feed: DexcomG7Feed,
    val watchOnlySinceMs: Long? = null,
)
