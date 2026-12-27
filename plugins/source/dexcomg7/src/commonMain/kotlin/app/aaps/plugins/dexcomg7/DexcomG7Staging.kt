package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.source.CgmSecondSensor
import app.aaps.core.interfaces.source.PromotionRejectReason

/**
 * Pure helpers + tunable constants for the Dexcom ONE+ dual-sensor (pre-soak / staging) feature.
 * Kept out of [DexcomG7Plugin] so the lifecycle / staging state machine is unit-testable without
 * the DI graph or Android.
 *
 * ⚠️ The time constants below are tunable and kept on the safe side.
 */
internal object DexcomG7Staging {

    private const val HOUR_MS = 60L * 60L * 1000L

    /**
     * Whether a slot's stored MAC describes the transmitter at [deviceAddress].
     *
     * The rule the cross-slot guard rests on. One sensor must never be paired in both slots at once:
     * the two GATT clients share a single ACL link, both subscribe to the same Auth and ExtraData
     * characteristics, and the transmitter sees one interleaved stream of two KEKS handshakes. A
     * field log showed both sides dying inside libkeks 1.6 s after the second connect.
     *
     * Case-insensitive because a MAC reaches the stores from several places — a live scan hit, an
     * applicator parse, a restored session — and only some of them upper-case it.
     */
    fun isSameTransmitter(storedMac: String?, deviceAddress: String): Boolean {
        val stored = storedMac?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val target = deviceAddress.trim().takeIf { it.isNotEmpty() } ?: return false
        return stored.equals(target, ignoreCase = true)
    }

    /**
     * Nominal ONE+/G7 sensor life, used while the sensor has not told its own length. A G7 15-day
     * says so in its 0x52 answer, see `G7ExtendedVersionRx`.
     */
    const val SENSOR_LIFE_MS = 10L * 24L * HOUR_MS

    /** End-of-life grace extension. */
    const val SENSOR_GRACE_MS = 12L * HOUR_MS

    /** End-of-life window: prompt the user to start a new sensor. */
    const val END_OF_LIFE_MS = 12L * HOUR_MS

    /**
     * Minimum time on the body before promotion is allowed. Counted from the start the sensor reports,
     * so a sensor worn for days is settled at once and waits only for [STAGING_MIN_VALID_EGV] readings.
     */
    const val STAGING_MIN_SETTLE_MS = 12L * HOUR_MS

    /** Minimum count of valid staging EGVs before promotion is allowed. */
    const val STAGING_MIN_VALID_EGV = 6

    /**
     * How recent the staging sensor's last reading must be for an EARLY promotion (4 missed readings
     * on a 5-minute sensor). An early promotion takes a sensor that has just been applied, so the
     * loop must not be handed one that went silent.
     */
    const val STAGING_MAX_EGV_AGE_MS = 20L * 60L * 1000L

    /**
     * Whole session, grace period included: what the sensor said ([sessionLengthMs], 15.5 days for
     * a G7 15-day), or 10.5 days while it has not said it.
     */
    fun sessionLengthMs(sessionLengthMs: Long?): Long =
        sessionLengthMs?.takeIf { it > 0L } ?: (SENSOR_LIFE_MS + SENSOR_GRACE_MS)

    /**
     * End of the usable time of a sensor started at [sessionStartMs], grace period included. Null when
     * the start is unknown (0).
     *
     * @param sessionLengthMs the session length the sensor reported, grace included, or null.
     */
    fun expiresAtMs(sessionStartMs: Long, sessionLengthMs: Long? = null): Long? =
        if (sessionStartMs <= 0L) null else sessionStartMs + sessionLengthMs(sessionLengthMs)

    /**
     * Derive a [DexcomG7SensorLifecycle] from a sensor session start. Returns null when the start is
     * unknown (0) so the status screen simply shows nothing special.
     */
    fun computeLifecycle(sessionStartMs: Long, nowMs: Long, sessionLengthMs: Long? = null): DexcomG7SensorLifecycle? {
        val expires = expiresAtMs(sessionStartMs, sessionLengthMs) ?: return null
        val remaining = expires - nowMs
        return DexcomG7SensorLifecycle(
            startedAtEpochMs = sessionStartMs,
            endOfLife = remaining < END_OF_LIFE_MS,
        )
    }

    /**
     * Phase of the staging sensor, for the screens and for the promote gating.
     *
     * @param warming     the staging sensor is warming up / (re)connecting (no glucose yet).
     * @param sessionStartMs staging session start (0 = unknown).
     * @param validEgvCount valid staging EGVs collected so far.
     *
     * The age of the last reading is **not** an input. A stale reading never keeps a soaked sensor
     * out of [CgmSecondSensor.Phase.READY]; it only hides the early ("not settled") promote offer, see
     * [canPromoteEarly]. Callers must invoke this again as time passes. Computing it only when a
     * reading arrives leaves the card on [CgmSecondSensor.Phase.SETTLING] after the soak has ended, and with
     * a stale reading there is then no button at all.
     */
    fun computePhase(
        warming: Boolean,
        sessionStartMs: Long,
        validEgvCount: Int,
        nowMs: Long,
    ): CgmSecondSensor.Phase {
        if (warming) return CgmSecondSensor.Phase.WARMUP
        val settledAt = settledAtMs(sessionStartMs)
        return if (settledAt != null && nowMs >= settledAt && validEgvCount >= STAGING_MIN_VALID_EGV) CgmSecondSensor.Phase.READY
        else CgmSecondSensor.Phase.SETTLING
    }

    /**
     * When a staging sensor started at [sessionStartMs] has soaked [STAGING_MIN_SETTLE_MS], or null when the start is
     * unknown (0). It says nothing about the valid-reading count: [computePhase] decides when promotion is allowed.
     */
    fun settledAtMs(sessionStartMs: Long): Long? =
        if (sessionStartMs <= 0L) null else sessionStartMs + STAGING_MIN_SETTLE_MS

    /** What the staging slot knows about its warm-up after one driver phase — see [applyWarmupPhase]. */
    data class StagingWarmupDecision(val warmupDone: Boolean, val warming: Boolean)

    /**
     * Valid readings the staging sensor needs before the user can switch to it early: one, the first
     * reading after the warm-up. A G7 is made to be used from that point, also without a pre-soak.
     */
    const val EARLY_MIN_VALID_EGV = 1

    /**
     * May the user promote the staging sensor early, before its soak ends?
     *
     * One of the rules of [switchRefusal]. The sensor must have finished its warm-up ([EARLY_MIN_VALID_EGV] valid reading) and have a reading
     * no older than [STAGING_MAX_EGV_AGE_MS], so a silent or dead sensor can never take over the loop.
     * It drops the 12 h soak and the [STAGING_MIN_VALID_EGV] readings, which are quality gates, not
     * safety ones. A sensor in use can fail with no word, and only send a reading now and then: the user
     * must not wait for six readings then (#5761). The user is told the first hours can be less accurate.
     */
    fun canPromoteEarly(validEgvCount: Int, lastValueAtEpochMs: Long?, nowMs: Long): Boolean {
        if (validEgvCount < EARLY_MIN_VALID_EGV) return false
        if (lastValueAtEpochMs == null || lastValueAtEpochMs <= 0L) return false
        val age = nowMs - lastValueAtEpochMs
        return age in 0L..STAGING_MAX_EGV_AGE_MS
    }

    /** How recent the newest staging reading must be before any promotion, manual or automatic. */
    const val PROMOTION_MAX_READING_AGE_MS = 30L * 60L * 1000L

    /**
     * A promotion disconnects the sensor that feeds the loop. A staging reading older than
     * [PROMOTION_MAX_READING_AGE_MS] is a sensor that is not talking, so it must not take over.
     */
    fun readingFreshForPromotion(lastValueAtEpochMs: Long?, nowMs: Long): Boolean {
        if (lastValueAtEpochMs == null || lastValueAtEpochMs <= 0L) return false
        val age = nowMs - lastValueAtEpochMs
        return age in 0L until PROMOTION_MAX_READING_AGE_MS
    }

    /**
     * What the rules of the switch look at, read at one moment.
     *
     * @param present there is a pre-soak sensor.
     * @param failed the pre-soak sensor says that it has failed or that its session is over. It cannot come back.
     * @param sensorInUseOut the sensor in use has failed or ended.
     * @param phase the phase that the screens show.
     * @param sessionStartMs start of the pre-soak sensor, read from its store (0 = unknown).
     */
    data class SwitchFacts(
        val present: Boolean,
        val failed: Boolean,
        val sensorInUseOut: Boolean,
        val phase: CgmSecondSensor.Phase?,
        val sessionStartMs: Long,
        val validEgvCount: Int,
        val lastValueAtMs: Long?,
    )

    /**
     * Why the pre-soak sensor must not replace the sensor in use now, or null when it may. SAFETY-CRITICAL: the only rules
     * for the switch. The plugin refuses by them, and [switchOffer] offers by them, so no button promises what is refused.
     *
     * @param allowEarly the user knowingly gives up the soak.
     * @param byAuto the automatic switch asks. Nobody looks at the sensor then, so it needs the full count of readings.
     */
    fun switchRefusal(facts: SwitchFacts, nowMs: Long, allowEarly: Boolean, byAuto: Boolean = false): PromotionRejectReason? {
        if (!facts.present) return PromotionRejectReason.STAGING_ABSENT
        // A sensor that says it has failed, or that its session is over, must never replace the one
        // that feeds the loop: for up to thirty minutes after the failure its last reading is still
        // fresh enough for the checks below. A problem the sensor can come back from (noise, a
        // temporary problem) is not refused here; the reading checks below decide for it.
        if (facts.failed) return PromotionRejectReason.STAGING_SENSOR_FAILED
        // An early switch by the user needs only the end of the warm-up: one reading, see [canPromoteEarly].
        val minReadings = if (allowEarly && !byAuto) EARLY_MIN_VALID_EGV else STAGING_MIN_VALID_EGV
        if (!facts.sensorInUseOut && facts.validEgvCount < minReadings) return PromotionRejectReason.STAGING_NO_VALID_GLUCOSE
        // The start comes from the store, not from the shown state: a stale start (e.g. cancel/restage)
        // must never authorise an under-soaked promotion onto the loop.
        if (facts.sessionStartMs <= 0L) return PromotionRejectReason.STAGING_NOT_SETTLED
        // The sensor in use has failed or ended: it gives the loop no reading any more. The checks below
        // protect a working sensor from a worse one, so here they only keep the loop without glucose.
        // The pre-soak sensor may still warm up or have few readings: its readings then go to the loop
        // when they come, as those of a new sensor started without a pre-soak do.
        if (facts.sensorInUseOut) return null
        if (allowEarly) {
            // The evidence gates stay: the warm-up is over, and the last reading is recent — never a silent sensor.
            if (!canPromoteEarly(facts.validEgvCount, facts.lastValueAtMs, nowMs)) return PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE
        } else {
            if (nowMs - facts.sessionStartMs < STAGING_MIN_SETTLE_MS) return PromotionRejectReason.STAGING_NOT_SETTLED
            if (facts.phase != CgmSecondSensor.Phase.READY) return PromotionRejectReason.STAGING_NOT_SETTLED
        }
        // A silent pre-soak must not replace the sensor that feeds the loop. The card is recomputed
        // from the clock, so READY can be true with no recent reading. Thirty minutes is the gate
        // for every promotion, the button and the automatic switch alike.
        if (!readingFreshForPromotion(facts.lastValueAtMs, nowMs)) return PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE
        return null
    }

    /** How the user can switch to the pre-soak sensor now, or null when [switchRefusal] refuses it, the early way too. */
    fun switchOffer(facts: SwitchFacts, nowMs: Long): CgmSecondSensor.SwitchOffer? = when {
        switchRefusal(facts, nowMs, allowEarly = false) == null ->
            if (facts.sensorInUseOut) CgmSecondSensor.SwitchOffer.SENSOR_OUT else CgmSecondSensor.SwitchOffer.NORMAL
        switchRefusal(facts, nowMs, allowEarly = true) == null  -> CgmSecondSensor.SwitchOffer.EARLY
        else                                                    -> null
    }

    /**
     * Feed one driver warm-up phase into the staging warm-up latch.
     *
     * Leaving warm-up is an EVENT that is latched once, never re-derived from the live phase: a
     * healthy sensor re-connects on every radio cycle (~5 min) for its whole life, so reading
     * CONNECTING / RECONNECTING as "still warming up" kept the slot in [CgmSecondSensor.Phase.WARMUP] forever —
     * the settling countdown was never shown and the promote button (READY only) stayed unreachable.
     *
     * A slot that has not passed warm-up yet counts as warming whatever the driver is doing right now,
     * including a failed or idle radio: a sensor that never warmed up must not be shown as settling,
     * which would display a 12 h stabilisation countdown for a sensor that has produced nothing.
     *
     * @param warmupDoneBefore the latch as it stands (restored from the store across restarts).
     * @param readyPhase       the driver reports the sensor has finished warm-up.
     */
    fun applyWarmupPhase(warmupDoneBefore: Boolean, readyPhase: Boolean): StagingWarmupDecision {
        val done = warmupDoneBefore || readyPhase
        return StagingWarmupDecision(warmupDone = done, warming = !done)
    }

    /**
     * One staging reading every five minutes, the cadence the counter repair compares a stored
     * total against. A G7 / ONE+ does not produce two thousand readings in twelve hours.
     */
    const val STAGING_READING_INTERVAL_MS = 5L * 60L * 1000L

    /**
     * Same near-duplicate window as [DexcomG7Ingest.DEDUP_WINDOW_MS]. A live reading and the
     * backfill copy of that same moment must count once. Two real readings are five minutes apart,
     * so they both count.
     */
    const val STAGING_DEDUP_WINDOW_MS = 4L * 60L * 1000L

    /**
     * Reasons a slot was stopped on purpose. Anything else is a link that went away on its own and
     * is worth asking for again. The production reconnect watchdog uses this same set.
     */
    val DELIBERATE_SLOT_STOPS = setOf("disconnect", "shutdown", "cancelled")

    /** Whether a down session should be asked to connect again. A session that is up is not. */
    fun slotShouldBeAskedAgain(sessionUp: Boolean, reason: String?): Boolean {
        if (sessionUp) return false
        if (reason != null && reason in DELIBERATE_SLOT_STOPS) return false
        return true
    }

    /** What [acceptCollectedReading] decided, and the high-water mark to store afterwards. */
    data class CollectedReading(val accepted: Boolean, val newestCountedMs: Long)

    /**
     * Whether [timestampMs] is a staging reading we have not counted yet.
     *
     * The pre-soak counter used to increment for every sample the driver delivered, and the driver
     * delivers the live reading and then up to three hours of backfill on every reconnect. The same
     * moments were counted again each cycle, which is how a twelve-hour soak showed thousands of
     * readings. A timestamp at or before [newestCountedMs], or within [STAGING_DEDUP_WINDOW_MS]
     * after it, was already counted.
     *
     * Older backfill that arrives *after* a newer live reading is therefore not added. Those points
     * are the history of a sensor the phone is already counting one reading at a time; counting them
     * as well is what inflated the total. Fed oldest-first, the same window still counts each
     * distinct moment once.
     */
    fun acceptCollectedReading(newestCountedMs: Long, timestampMs: Long): CollectedReading {
        if (timestampMs <= 0L) return CollectedReading(accepted = false, newestCountedMs = newestCountedMs)
        if (newestCountedMs > 0L) {
            if (timestampMs <= newestCountedMs) return CollectedReading(accepted = false, newestCountedMs = newestCountedMs)
            if (timestampMs - newestCountedMs < STAGING_DEDUP_WINDOW_MS) {
                return CollectedReading(accepted = false, newestCountedMs = newestCountedMs)
            }
        }
        return CollectedReading(accepted = true, newestCountedMs = timestampMs)
    }

    /** What [repairCollectedCount] returns. [newestCountedMs] is what to persist. */
    data class CountRepair(val count: Int, val newestCountedMs: Long)

    /**
     * How many distinct readings a sensor on the five-minute cadence can have produced between
     * [sessionStartMs] and [nowMs], or null when the start is unknown.
     */
    fun plausibleReadingCount(sessionStartMs: Long, nowMs: Long): Int? {
        if (sessionStartMs <= 0L || nowMs <= sessionStartMs) return null
        val elapsed = nowMs - sessionStartMs
        return ((elapsed / STAGING_READING_INTERVAL_MS) + 1L).toInt()
    }

    /**
     * Bring a stored pre-soak total back to something a sensor can actually have produced, once.
     *
     * [newestCountedMs] of 0 means this slot has never recorded the high-water mark, so the stored
     * total may be the inflated one. A total more than twice the plausible count is replaced by
     * that count. The high water is then frozen at [nowMs], so the backfill that follows a restart
     * is not added on top. A total that is already tracked, or that a sensor could really have
     * reached, is kept; only a missing high water is filled in.
     */
    fun repairCollectedCount(
        storedCount: Int,
        newestCountedMs: Long,
        sessionStartMs: Long,
        nowMs: Long,
    ): CountRepair {
        val count = storedCount.coerceAtLeast(0)
        if (newestCountedMs > 0L) return CountRepair(count, newestCountedMs)
        if (count == 0) return CountRepair(0, 0L)
        val plausible = plausibleReadingCount(sessionStartMs, nowMs)
        val repaired = if (plausible != null && count > plausible * 2) plausible else count
        return CountRepair(repaired, nowMs.coerceAtLeast(1L))
    }
}
