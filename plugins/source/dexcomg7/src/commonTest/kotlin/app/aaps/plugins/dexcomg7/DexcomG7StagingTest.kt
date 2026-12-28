package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.source.CgmSecondSensor
import app.aaps.core.interfaces.source.CgmSecondSensor.SwitchOffer
import app.aaps.core.interfaces.source.PromotionRejectReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DexcomG7StagingTest {

    private val now = 1_000_000_000_000L
    private val hour = 60L * 60L * 1000L

    // ---- the switch: one set of rules for what is refused and what is offered ----

    private val ready = DexcomG7Staging.SwitchFacts(
        present = true,
        failed = false,
        sensorInUseOut = false,
        phase = CgmSecondSensor.Phase.READY,
        sessionStartMs = now - 13L * hour,
        validEgvCount = 100,
        lastValueAtMs = now - 60_000L,
    )
    private val settling = ready.copy(phase = CgmSecondSensor.Phase.SETTLING, sessionStartMs = now - 3L * hour)
    private val warming = ready.copy(phase = CgmSecondSensor.Phase.WARMUP, sessionStartMs = now - hour / 6L, validEgvCount = 0, lastValueAtMs = null)

    private fun offer(facts: DexcomG7Staging.SwitchFacts) = DexcomG7Staging.switchOffer(facts, now)

    @Test
    fun `the switch is offered when the sensor is ready and reads`() {
        assertEquals(SwitchOffer.NORMAL, offer(ready))
        assertEquals(SwitchOffer.EARLY, offer(settling))
        assertNull(offer(warming))
        assertNull(offer(settling.copy(validEgvCount = 0, lastValueAtMs = null)))
        // A silent sensor must not replace the one that feeds the loop
        assertNull(offer(settling.copy(lastValueAtMs = now - 2L * hour)))
        assertNull(offer(ready.copy(lastValueAtMs = now - 2L * hour)))
    }

    /** The sensor in use gives the loop nothing any more: any pre-soak sensor that has not failed can take over at once. */
    @Test
    fun `when the sensor in use is out the switch is offered in the warm-up too`() {
        for (facts in listOf(warming, settling, ready, ready.copy(lastValueAtMs = now - 2L * hour)))
            assertEquals(SwitchOffer.SENSOR_OUT, offer(facts.copy(sensorInUseOut = true)))
        assertNull(offer(warming.copy(sensorInUseOut = true, failed = true)))
        assertNull(offer(warming.copy(sensorInUseOut = true, sessionStartMs = 0L)))
    }

    /** For up to thirty minutes after the failure its last reading is still fresh. */
    @Test
    fun `a sensor that has failed is never offered`() {
        assertNull(offer(ready.copy(failed = true)))
        assertNull(offer(settling.copy(failed = true)))
        assertNull(offer(ready.copy(present = false)))
    }

    /** No button may promise what the switch then refuses, and none may be missing where the switch would work. */
    @Test
    fun `what is offered is what the switch allows`() {
        val counts = listOf(0, 1, 5, 6)
        val ages = listOf(null, 0L, 19L, 20L, 29L, 30L).map { minutes -> minutes?.let { now - it * 60_000L } }
        val starts = listOf(0L, now - hour, now - 12L * hour)
        for (phase in CgmSecondSensor.Phase.entries) for (count in counts) for (at in ages) for (start in starts)
            for (failed in listOf(false, true)) for (out in listOf(false, true)) {
                val facts = DexcomG7Staging.SwitchFacts(true, failed, out, phase, start, count, at)
                val normal = DexcomG7Staging.switchRefusal(facts, now, allowEarly = false) == null
                val early = DexcomG7Staging.switchRefusal(facts, now, allowEarly = true) == null
                when (offer(facts)) {
                    SwitchOffer.NORMAL     -> assertTrue(normal && !out, "$facts")
                    SwitchOffer.SENSOR_OUT -> assertTrue(normal && out, "$facts")
                    SwitchOffer.EARLY      -> assertTrue(early && !normal, "$facts")
                    null                   -> assertFalse(early || normal, "$facts")
                }
            }
    }

    /** Nobody looks at the sensor when the switch happens by itself. */
    @Test
    fun `the automatic switch needs six readings`() {
        val five = settling.copy(validEgvCount = 5)
        assertNull(DexcomG7Staging.switchRefusal(five, now, allowEarly = true))
        assertEquals(PromotionRejectReason.STAGING_NO_VALID_GLUCOSE, DexcomG7Staging.switchRefusal(five, now, allowEarly = true, byAuto = true))
        assertNull(DexcomG7Staging.switchRefusal(settling, now, allowEarly = true, byAuto = true))
    }

    // ---- computeLifecycle ----

    @Test
    fun `a sensor that told its length ends then`() {
        val fifteenDays = 15L * 24L * hour + 12L * hour
        assertEquals(now + fifteenDays, DexcomG7Staging.expiresAtMs(now, fifteenDays))
    }

    @Test
    fun `a sensor that told nothing ends after 10 days and the grace period`() {
        assertEquals(now + DexcomG7Staging.SENSOR_LIFE_MS + DexcomG7Staging.SENSOR_GRACE_MS, DexcomG7Staging.expiresAtMs(now, null))
    }

    @Test
    fun `a 15-day sensor is not at its end after 10 days`() {
        val fifteenDays = 15L * 24L * hour + 12L * hour
        val lc = DexcomG7Staging.computeLifecycle(now - 10L * 24L * hour - 6L * hour, now, fifteenDays)!!
        assertFalse(lc.endOfLife)
    }

    @Test
    fun `lifecycle is null when session start unknown`() {
        assertNull(DexcomG7Staging.computeLifecycle(0L, now))
    }

    @Test
    fun `fresh sensor is not end of life`() {
        val lc = DexcomG7Staging.computeLifecycle(now - 1 * hour, now)!!
        assertFalse(lc.endOfLife)
        assertEquals(now - 1 * hour, lc.startedAtEpochMs)
    }

    @Test
    fun `sensor near expiry is end of life`() {
        // start so that remaining < END_OF_LIFE_MS (12 h): life+grace = 10 d + 12 h, leave 6 h.
        val start = now - (DexcomG7Staging.SENSOR_LIFE_MS + DexcomG7Staging.SENSOR_GRACE_MS - 6 * hour)
        val lc = DexcomG7Staging.computeLifecycle(start, now)!!
        assertTrue(lc.endOfLife)
    }

    // ---- computePhase ----

    @Test
    fun `staging warmup while warming`() {
        assertEquals(CgmSecondSensor.Phase.WARMUP, DexcomG7Staging.computePhase(warming = true, sessionStartMs = now, validEgvCount = 0, nowMs = now))
    }

    @Test
    fun `staging settling before minimum settle time`() {
        assertEquals(CgmSecondSensor.Phase.SETTLING, DexcomG7Staging.computePhase(warming = false, sessionStartMs = now - 1 * hour, validEgvCount = 10, nowMs = now))
    }

    @Test
    fun `staging ready after settle time with enough valid egv`() {
        assertEquals(CgmSecondSensor.Phase.READY, DexcomG7Staging.computePhase(warming = false, sessionStartMs = now - 13 * hour, validEgvCount = 6, nowMs = now))
    }

    @Test
    fun `staging still settling when settle time reached but not enough valid egv`() {
        assertEquals(CgmSecondSensor.Phase.SETTLING, DexcomG7Staging.computePhase(warming = false, sessionStartMs = now - 13 * hour, validEgvCount = 5, nowMs = now))
    }

    // ---- canPromoteEarly (explicit early promotion) ----

    @Test
    fun `early promotion is offered when the sensor reads enough and reads now`() {
        assertTrue(DexcomG7Staging.canPromoteEarly(
                validEgvCount = DexcomG7Staging.STAGING_MIN_VALID_EGV,
                lastValueAtEpochMs = now - 5 * 60_000L,
                nowMs = now,
            ),)
    }

    /** A G7 is made to be used after its warm-up. A sensor in use that fails with no word must not keep the user waiting for six readings (#5761). */
    @Test
    fun `early promotion is offered from the first reading after the warm-up`() {
        assertTrue(DexcomG7Staging.canPromoteEarly(validEgvCount = 1, lastValueAtEpochMs = now, nowMs = now))
    }

    @Test
    fun `early promotion is not offered before the first reading`() {
        assertFalse(DexcomG7Staging.canPromoteEarly(validEgvCount = 0, lastValueAtEpochMs = now, nowMs = now))
    }

    @Test
    fun `a sensor that went silent is never offered for early promotion`() {
        // The 12 h soak is what normally proves the sensor lives; without it, freshness must.
        assertFalse(DexcomG7Staging.canPromoteEarly(
                validEgvCount = 50,
                lastValueAtEpochMs = now - DexcomG7Staging.STAGING_MAX_EGV_AGE_MS - 1,
                nowMs = now,
            ),)
    }

    @Test
    fun `a reading exactly at the age limit still counts`() {
        assertTrue(DexcomG7Staging.canPromoteEarly(
                validEgvCount = 10,
                lastValueAtEpochMs = now - DexcomG7Staging.STAGING_MAX_EGV_AGE_MS,
                nowMs = now,
            ),)
    }

    @Test
    fun `no reading at all blocks early promotion`() {
        assertFalse(DexcomG7Staging.canPromoteEarly(validEgvCount = 10, lastValueAtEpochMs = null, nowMs = now))
        assertFalse(DexcomG7Staging.canPromoteEarly(validEgvCount = 10, lastValueAtEpochMs = 0L, nowMs = now))
    }

    @Test
    fun `a reading stamped in the future cannot unlock early promotion`() {
        assertFalse(DexcomG7Staging.canPromoteEarly(validEgvCount = 10, lastValueAtEpochMs = now + 60_000L, nowMs = now),)
    }

    // ---- applyWarmupPhase (warm-up latch) ----

    @Test
    fun `connecting during warm-up keeps the slot warming`() {
        val d = DexcomG7Staging.applyWarmupPhase(warmupDoneBefore = false, readyPhase = false)

        assertFalse(d.warmupDone)
        assertTrue(d.warming)
    }

    @Test
    fun `ready ends the warm-up`() {
        val d = DexcomG7Staging.applyWarmupPhase(warmupDoneBefore = false, readyPhase = true)

        assertTrue(d.warmupDone)
        assertFalse(d.warming)
    }

    @Test
    fun `a later reconnect cycle cannot send a settled slot back to warm-up`() {
        // This is the defect the latch fixes: a healthy sensor reconnects every radio cycle for life.
        val d = DexcomG7Staging.applyWarmupPhase(warmupDoneBefore = true, readyPhase = false)

        assertTrue(d.warmupDone)
        assertFalse(d.warming)
    }

    @Test
    fun `a sensor that failed before warm-up is never shown as settling`() {
        // A dead sensor must not display a 12 h stabilisation countdown it can never finish.
        val d = DexcomG7Staging.applyWarmupPhase(warmupDoneBefore = false, readyPhase = false)
        val state = DexcomG7Staging.computePhase(
            warming = d.warming,
            sessionStartMs = now - 13 * hour,
            validEgvCount = 0,
            nowMs = now,
        )

        assertEquals(CgmSecondSensor.Phase.WARMUP, state)
    }

    @Test
    fun `a settled slot still reaches ready after a reconnect cycle`() {
        val d = DexcomG7Staging.applyWarmupPhase(warmupDoneBefore = true, readyPhase = false)
        val state = DexcomG7Staging.computePhase(
            warming = d.warming,
            sessionStartMs = now - 13 * hour,
            validEgvCount = DexcomG7Staging.STAGING_MIN_VALID_EGV,
            nowMs = now,
        )

        assertEquals(CgmSecondSensor.Phase.READY, state)
    }

    // ---- isSameTransmitter: the cross-slot guard's rule ----

    @Test
    fun `same transmitter whatever the case the mac was stored in`() {
        assertTrue(DexcomG7Staging.isSameTransmitter("c8:4e:07:b2:31:1f", "C8:4E:07:B2:31:1F"))
        assertTrue(DexcomG7Staging.isSameTransmitter("C8:4E:07:B2:31:1F", "c8:4e:07:b2:31:1f"))
        assertTrue(DexcomG7Staging.isSameTransmitter(" C8:4E:07:B2:31:1F ", "C8:4E:07:B2:31:1F"))
    }

    @Test
    fun `different transmitters are not the same`() {
        assertFalse(DexcomG7Staging.isSameTransmitter("C8:4E:07:B2:31:1F", "D1:22:9C:4E:80:74"))
    }

    @Test
    fun `an empty slot never claims a transmitter`() {
        // A slot with nothing stored must not block a start: that would make the guard refuse the
        // first pairing of every sensor.
        assertFalse(DexcomG7Staging.isSameTransmitter(null, "C8:4E:07:B2:31:1F"))
        assertFalse(DexcomG7Staging.isSameTransmitter("", "C8:4E:07:B2:31:1F"))
        assertFalse(DexcomG7Staging.isSameTransmitter("   ", "C8:4E:07:B2:31:1F"))
    }

    @Test
    fun `a blank target never matches a stored sensor`() {
        assertFalse(DexcomG7Staging.isSameTransmitter("C8:4E:07:B2:31:1F", ""))
        assertFalse(DexcomG7Staging.isSameTransmitter("C8:4E:07:B2:31:1F", "  "))
    }

    // ---- settledAtMs ----

    /** The time the screens count down to is the one that decides: ready from that moment, not a moment earlier. */
    @Test
    fun `the sensor has settled 12 hours after its start and is ready from then on`() {
        val start = now - 3 * hour
        val settledAt = DexcomG7Staging.settledAtMs(start)!!

        assertEquals(now + 9 * hour, settledAt)
        assertEquals(CgmSecondSensor.Phase.SETTLING, DexcomG7Staging.computePhase(warming = false, sessionStartMs = start, validEgvCount = 6, nowMs = settledAt - 1))
        assertEquals(CgmSecondSensor.Phase.READY, DexcomG7Staging.computePhase(warming = false, sessionStartMs = start, validEgvCount = 6, nowMs = settledAt))
    }

    @Test
    fun `a sensor with an unknown start never settles`() {
        assertNull(DexcomG7Staging.settledAtMs(0L))
        assertEquals(CgmSecondSensor.Phase.SETTLING, DexcomG7Staging.computePhase(warming = false, sessionStartMs = 0L, validEgvCount = 100, nowMs = now))
    }
}
