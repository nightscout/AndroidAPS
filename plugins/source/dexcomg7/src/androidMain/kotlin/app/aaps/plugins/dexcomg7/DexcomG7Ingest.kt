package app.aaps.plugins.dexcomg7

import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.plugins.dexcomg7.driver.G7DisplaySlot
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import kotlin.concurrent.Volatile
import kotlin.math.abs

/**
 * Pure mapping / gate helpers for Dexcom ONE+ → [GV] ingest.
 * Kept beside [DexcomG7Plugin] so UI edits stay out of the insert path.
 *
 * Dedup mirrors Ob1 `getForPreciseTimestamp(..., 4 min)` so backfill + live EGV
 * (and EGV re-poll) do not double-insert near-duplicate points.
 *
 * Provenance: NightscoutFoundation/xDrip `Ob1G5CollectionService.getForPreciseTimestamp`
 * at pin `1e86d9a2a52577ed2c30fbf7b69d75fd56e6918f` (GPL-3.0). See plugins/source/dexcomg7/driver/NOTICE.
 */
internal object DexcomG7Ingest {

    /** Ob1 precise-timestamp window. */
    const val DEDUP_WINDOW_MS: Long = 4L * 60L * 1000L

    private const val RECENT_CAP: Int = 64

    /**
     * One lock for the whole dedup state.
     *
     * Was `synchronized(Any())`, which is JVM only. [AapsLock.withLock] is inline and reentrant, so
     * the `return` statements inside the guarded blocks below still mean what they meant before.
     */
    private val lock = AapsLock()
    private val recentTimestampsMs = ArrayDeque<Long>()
    private val recentSequences = LinkedHashSet<Long>()

    /**
     * Persistent monotonic high-water mark of the last accepted EGV sequence, survived across
     * process restarts via [seed] (rehydrated from `G7SensorStore`). -1 = nothing recorded yet.
     * Prevents an app update / restart from re-ingesting already-stored readings (which the loop
     * rejects as duplicates), because the in-memory [recentSequences] alone is wiped on restart.
     */
    @Volatile
    private var lastAcceptedSequence: Long = -1L

    /**
     * The serial of the sensor that [lastAcceptedSequence] and [recentSequences] belong to, or null
     * when it is not known. See [useSensor].
     */
    private var sequenceOwnerSerial: String? = null

    /**
     * Rehydrate the dedup state after a process restart, so backfilled/re-read EGVs are not
     * re-inserted. [lastSequence] is the persisted high-water mark (-1 if none); [recentTimestampsMs]
     * are recent already-stored reading timestamps (from the DB) to re-seed the near-duplicate window.
     * [serial] is the sensor that [lastSequence] belongs to.
     */
    fun seed(lastSequence: Long, recentTimestampsMs: List<Long>, serial: String? = null) {
        lock.withLock {
            lastAcceptedSequence = lastSequence
            sequenceOwnerSerial = serial
            this.recentTimestampsMs.clear()
            recentTimestampsMs.takeLast(RECENT_CAP).forEach { this.recentTimestampsMs.addLast(it) }
        }
    }

    /**
     * Call it with the serial of the sensor in use before its reading is checked. When it is another
     * sensor than the one the sequence state belongs to, that state is dropped, as in [onSensorChanged].
     *
     * A sensor paired on the start screen replaces the old one without a promotion, so
     * [onSensorChanged] is not called for it. The sensor store drops its saved floor when the serial
     * changes, but this in-memory floor stayed at the old sensor's number. Every live reading of the
     * new sensor was then refused as "already seen", up to the old number: on a real sensor change
     * that is the whole life of the new sensor, until the app is restarted.
     *
     * A null [serial] (no sensor stored) changes nothing.
     */
    fun useSensor(serial: String?) {
        if (serial == null) return
        lock.withLock {
            if (sequenceOwnerSerial != null && sequenceOwnerSerial != serial) {
                recentSequences.clear()
                lastAcceptedSequence = -1L
            }
            sequenceOwnerSerial = serial
        }
    }

    /**
     * Block PersistenceLayer inserts only while the protocol/UI reports `WARMING`.
     * PAIRING / IDLE must not block — otherwise attach-to-ready sensors never ingest.
     */
    fun isWarmupBlockingIngest(phase: G7WarmupState.Phase): Boolean =
        phase == G7WarmupState.Phase.WARMING

    /**
     * @return true if this sample should be inserted (not a near-duplicate of a recent one).
     */
    fun shouldAccept(sample: G7GlucoseSample): Boolean {
        // The rule of direct-to-watch: a reading from any slot but the phone's never comes this way.
        // A watch reading reaches insertCgmSourceData only through shouldAcceptFromWatch, after
        // mayFeedLoopFromWatch. Checked first, so it does not even move the dedup state.
        if (!mayFeedLoop(sample)) return false
        return acceptIfNew(sample)
    }

    /**
     * The dedup for a reading the watch took itself and sent to the phone, see [mayFeedLoopFromWatch].
     *
     * Its sequence is null, so the sequence floor does not apply: a watch reading may fill a hole
     * behind a newer phone reading. The timestamp window still drops the phone's own copy of it.
     */
    fun shouldAcceptFromWatch(sample: G7GlucoseSample): Boolean {
        if (sample.displaySlot != G7DisplaySlot.WATCH || sample.sequence != null) return false
        return acceptIfNew(sample)
    }

    private fun acceptIfNew(sample: G7GlucoseSample): Boolean {
        lock.withLock {
            val seq = sample.sequence
            // Persistent floor: reject anything at or below the last accepted sequence — survives
            // restarts, so backfill/re-reads after an app update are not re-inserted.
            if (seq != null && lastAcceptedSequence >= 0 && seq <= lastAcceptedSequence) {
                return false
            }
            if (seq != null && recentSequences.contains(seq)) {
                return false
            }
            val ts = sample.timestampMs
            for (prev in recentTimestampsMs) {
                if (abs(prev - ts) < DEDUP_WINDOW_MS) {
                    return false
                }
            }
            recentTimestampsMs.addLast(ts)
            if (seq != null) {
                recentSequences.add(seq)
                lastAcceptedSequence = maxOf(lastAcceptedSequence, seq)
            }
            while (recentTimestampsMs.size > RECENT_CAP) {
                recentTimestampsMs.removeFirst()
            }
            while (recentSequences.size > RECENT_CAP) {
                val first = recentSequences.first()
                recentSequences.remove(first)
            }
            return true
        }
    }

    fun mapToGv(sample: G7GlucoseSample): GV =
        GV(
            timestamp = sample.timestampMs,
            value = sample.mgdl,
            raw = null,
            noise = null,
            trendArrow = trendArrowFor(sample.trendSlopeMgdlPerMin),
            sourceSensor = SourceSensor.DEXCOM_G7,
        )

    /**
     * True only for a reading the phone read in its own slot ([G7DisplaySlot.PHONE]).
     *
     * A watch that reads the sensor itself (direct-to-watch) keeps its readings on the watch. The
     * phone's copy of the same reading is the one the loop gets, so this is false for every other
     * slot, whatever path the reading took.
     */
    fun mayFeedLoop(sample: G7GlucoseSample): Boolean = sample.displaySlot.mayFeedLoop

    /** A watch reading more than this ahead of the phone's clock is refused. */
    const val WATCH_MAX_AHEAD_MS: Long = 60L * 1000L

    /**
     * A watch reading older than this is refused. The sensor sends its last 3 hours at each
     * connection, so the watch never has an older reading the phone could miss.
     */
    const val WATCH_MAX_AGE_MS: Long = 3L * 60L * 60L * 1000L

    /** The watch's clock may differ from the phone's by this much, see [watchClockAgrees]. */
    const val WATCH_MAX_CLOCK_SKEW_MS: Long = 60L * 1000L

    /**
     * True when the watch's clock, read when it sent its readings ([watchSentAtMs]), agrees with the
     * phone's clock [nowMs]. A watch reading carries the watch's time: with a wrong watch clock the
     * loop would get a value at the wrong time, too old or too new. The message reaches the phone
     * within seconds, so a larger gap is a wrong clock. Null: a watch app that does not send its time,
     * refused too.
     */
    fun watchClockAgrees(watchSentAtMs: Long?, nowMs: Long): Boolean =
        watchSentAtMs != null && abs(nowMs - watchSentAtMs) <= WATCH_MAX_CLOCK_SKEW_MS

    /** The range of a glucose value the sensor reports, the same as on the watch. */
    private const val WATCH_MIN_MGDL = 40.0
    private const val WATCH_MAX_MGDL = 400.0

    /**
     * True when a reading the watch took itself, in the sensor's watch slot, may reach the loop.
     *
     * Direct-to-watch keeps the watch's readings on the watch, unless the user turned on
     * [app.aaps.plugins.dexcomg7.keys.DexcomG7BooleanKey.WatchReadingsToLoop]. The sensor computes
     * the glucose itself, so the watch gets the same value as the phone, not a second measure. Still,
     * every condition must hold:
     *
     * @param enabled direct to watch and the loop setting are both on
     * @param fromAddress the sensor the watch read
     * @param phoneAddress the production sensor the phone follows and handed to the watch
     */
    fun mayFeedLoopFromWatch(
        enabled: Boolean,
        fromAddress: String?,
        phoneAddress: String?,
        mgdl: Double,
        timestampMs: Long,
        nowMs: Long,
    ): Boolean =
        enabled &&
            !phoneAddress.isNullOrBlank() &&
            fromAddress == phoneAddress &&
            mgdl in WATCH_MIN_MGDL..WATCH_MAX_MGDL &&
            timestampMs >= nowMs - WATCH_MAX_AGE_MS &&
            timestampMs <= nowMs + WATCH_MAX_AHEAD_MS

    /**
     * Turns the sensor's rate of change into the arrow AAPS stores and draws.
     *
     * The sensor reports a slope in mg/dL per minute, not an arrow name. This used to be handed
     * straight to `TrendArrow.fromString`, which compares against labels like "Flat" and
     * "FortyFiveUp": a number never matched one, so every ONE+ reading was stored as
     * [TrendArrow.NONE] and the glucose history drew the invalid-arrow icon on all of them.
     *
     * Thresholds are the usual Dexcom ones: one arrow step per mg/dL/min, doubling above three.
     * A null slope (the sensor's own invalid marker) stays [TrendArrow.NONE] — honest, since no
     * direction was measured.
     */
    fun trendArrowFor(slopeMgdlPerMin: Double?): TrendArrow = when {
        slopeMgdlPerMin == null   -> TrendArrow.NONE
        slopeMgdlPerMin >= 3.0    -> TrendArrow.DOUBLE_UP
        slopeMgdlPerMin >= 2.0    -> TrendArrow.SINGLE_UP
        slopeMgdlPerMin >= 1.0    -> TrendArrow.FORTY_FIVE_UP
        slopeMgdlPerMin > -1.0    -> TrendArrow.FLAT
        slopeMgdlPerMin > -2.0    -> TrendArrow.FORTY_FIVE_DOWN
        slopeMgdlPerMin > -3.0    -> TrendArrow.SINGLE_DOWN
        else                      -> TrendArrow.DOUBLE_DOWN
    }

    /**
     * The loop's sensor changed: a pre-soak sensor took over. The new sensor counts its readings
     * from a low number, so the sequence state of the old sensor is dropped, or the new readings
     * would be refused against the old floor.
     *
     * The timestamps stay. At its first connection the new sensor sends its last 3 hours, and the
     * old sensor has readings for that time already. With the timestamps gone all of them were
     * stored a few seconds beside the old ones, AAPS saw doubled glucose values and limited the
     * loop. With them kept, a reading of the new sensor is stored only where the old one left a hole.
     */
    fun onSensorChanged() {
        lock.withLock {
            recentSequences.clear()
            lastAcceptedSequence = -1L
            sequenceOwnerSerial = null
        }
    }

    /** Reset all dedup state: the timestamps, the sequences and the sequence floor. */
    fun reset() {
        lock.withLock {
            recentTimestampsMs.clear()
            recentSequences.clear()
            lastAcceptedSequence = -1L
            sequenceOwnerSerial = null
        }
    }

    /** Test-only: clear in-memory dedup state. */
    internal fun clearDedupForTests() = reset()
}
