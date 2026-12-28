package app.aaps.plugins.dexcomg7

import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.plugins.dexcomg7.driver.G7DisplaySlot
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DexcomG7IngestTest {

    @BeforeTest
    fun clearDedup() {
        DexcomG7Ingest.clearDedupForTests()
    }

    @Test
    fun `mapToGv uses native source sensor and trend`() {
        val sample = G7GlucoseSample(
            mgdl = 118.0,
            timestampMs = 1_700_000_000_000L,
            trendSlopeMgdlPerMin = 1.2,
            sequence = 42L,
        )

        val gv = DexcomG7Ingest.mapToGv(sample)

        assertEquals(1_700_000_000_000L, gv.timestamp)
        assertEquals(118.0, gv.value)
        assertNull(gv.raw)
        assertNull(gv.noise)
        assertEquals(TrendArrow.FORTY_FIVE_UP, gv.trendArrow)
        assertEquals(SourceSensor.DEXCOM_G7, gv.sourceSensor)
    }

    /**
     * Direct-to-watch: a reading the watch took in the sensor's watch slot must never reach
     * insertCgmSourceData, even when it is new and has a fresh sequence number.
     */
    @Test
    fun `a watch slot reading never reaches the loop`() {
        val watch = G7GlucoseSample(
            mgdl = 64.0,
            timestampMs = 1_700_000_000_000L,
            sequence = 7L,
            displaySlot = G7DisplaySlot.WATCH,
        )
        assertFalse(DexcomG7Ingest.mayFeedLoop(watch))
        assertFalse(DexcomG7Ingest.shouldAccept(watch))
        // It did not move the dedup state either: the phone's copy of the same reading still goes in.
        assertTrue(DexcomG7Ingest.shouldAccept(watch.copy(displaySlot = G7DisplaySlot.PHONE)))
    }

    @Test
    fun `mapToGv keeps NONE when the sensor sent no usable trend`() {
        val gv = DexcomG7Ingest.mapToGv(
            G7GlucoseSample(mgdl = 90.0, timestampMs = 1L, trendSlopeMgdlPerMin = null)
        )
        assertEquals(TrendArrow.NONE, gv.trendArrow)
    }

    /**
     * The regression this covers: the parser reports a slope in mg/dL per minute, and that used to
     * be matched against arrow *names*. Nothing matched, so every reading arrived as NONE and the
     * glucose history showed the invalid-arrow icon for the whole ONE+ list.
     */
    @Test
    fun `a slope the parser really produces never degrades to NONE`() {
        listOf(-5.0, -2.5, -1.4, -0.5, 0.0, 0.9, 1.2, 2.4, 4.0).forEach { slope ->
            val gv = DexcomG7Ingest.mapToGv(
                G7GlucoseSample(mgdl = 118.0, timestampMs = 1L, trendSlopeMgdlPerMin = slope)
            )
            assertNotEquals(TrendArrow.NONE, gv.trendArrow)
        }
    }

    @Test
    fun `trendArrowFor maps slope to arrow at every boundary`() {
        assertEquals(TrendArrow.NONE, DexcomG7Ingest.trendArrowFor(null))
        assertEquals(TrendArrow.DOUBLE_UP, DexcomG7Ingest.trendArrowFor(4.0))
        assertEquals(TrendArrow.DOUBLE_UP, DexcomG7Ingest.trendArrowFor(3.0))
        assertEquals(TrendArrow.SINGLE_UP, DexcomG7Ingest.trendArrowFor(2.9))
        assertEquals(TrendArrow.SINGLE_UP, DexcomG7Ingest.trendArrowFor(2.0))
        assertEquals(TrendArrow.FORTY_FIVE_UP, DexcomG7Ingest.trendArrowFor(1.9))
        assertEquals(TrendArrow.FORTY_FIVE_UP, DexcomG7Ingest.trendArrowFor(1.0))
        assertEquals(TrendArrow.FLAT, DexcomG7Ingest.trendArrowFor(0.9))
        assertEquals(TrendArrow.FLAT, DexcomG7Ingest.trendArrowFor(0.0))
        assertEquals(TrendArrow.FLAT, DexcomG7Ingest.trendArrowFor(-0.9))
        assertEquals(TrendArrow.FORTY_FIVE_DOWN, DexcomG7Ingest.trendArrowFor(-1.0))
        assertEquals(TrendArrow.FORTY_FIVE_DOWN, DexcomG7Ingest.trendArrowFor(-1.9))
        assertEquals(TrendArrow.SINGLE_DOWN, DexcomG7Ingest.trendArrowFor(-2.0))
        assertEquals(TrendArrow.SINGLE_DOWN, DexcomG7Ingest.trendArrowFor(-2.9))
        assertEquals(TrendArrow.DOUBLE_DOWN, DexcomG7Ingest.trendArrowFor(-3.0))
        assertEquals(TrendArrow.DOUBLE_DOWN, DexcomG7Ingest.trendArrowFor(-5.0))
    }

    @Test
    fun `warmup WARMING blocks ingest`() {
        assertTrue(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.WARMING))
        assertFalse(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.READY))
        assertFalse(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.IDLE))
        assertFalse(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.PAIRING))
        assertFalse(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.FAILED))
    }

    @Test
    fun `shouldAccept drops near-duplicate timestamps`() {
        val a = G7GlucoseSample(mgdl = 100.0, timestampMs = 1_000_000L)
        val near = G7GlucoseSample(mgdl = 101.0, timestampMs = 1_000_000L + 60_000L)
        val far = G7GlucoseSample(mgdl = 102.0, timestampMs = 1_000_000L + DexcomG7Ingest.DEDUP_WINDOW_MS)
        assertTrue(DexcomG7Ingest.shouldAccept(a))
        assertFalse(DexcomG7Ingest.shouldAccept(near))
        assertTrue(DexcomG7Ingest.shouldAccept(far))
    }

    @Test
    fun `shouldAccept drops duplicate sequence`() {
        val a = G7GlucoseSample(mgdl = 110.0, timestampMs = 10L, sequence = 7L)
        val b = G7GlucoseSample(mgdl = 111.0, timestampMs = 10L + DexcomG7Ingest.DEDUP_WINDOW_MS, sequence = 7L)
        assertTrue(DexcomG7Ingest.shouldAccept(a))
        assertFalse(DexcomG7Ingest.shouldAccept(b))
    }

    /**
     * A pre-soak sensor takes over and sends its last hours. The old sensor has readings for that
     * time, a few seconds beside each of them. They must not be stored twice.
     */
    @Test
    fun `after a sensor change the backfill of the new sensor is dropped where the old one has a reading`() {
        val fiveMin = 5 * 60_000L
        val start = 10_000_000L
        // The old sensor: three readings, then one hole, then one more.
        listOf(0, 1, 2, 4).forEachIndexed { i, slot ->
            val old = G7GlucoseSample(mgdl = 120.0, timestampMs = start + slot * fiveMin, sequence = 500L + i)
            assertTrue(DexcomG7Ingest.shouldAccept(old))
        }

        DexcomG7Ingest.onSensorChanged()

        // The backfill of the new sensor: no sequence, each reading 7 s beside the slot of the old one.
        val accepted = (0..4).filter { slot ->
            DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 125.0, timestampMs = start + slot * fiveMin - 7_000L))
        }
        // Only the hole of the old sensor is filled.
        assertEquals(listOf(3), accepted)
    }

    @Test
    fun `after a sensor change the low sequence numbers of the new sensor are accepted`() {
        assertTrue(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = 10_000_000L, sequence = 500L)))

        DexcomG7Ingest.onSensorChanged()

        // Five minutes later, counted from the start of the new sensor.
        val first = G7GlucoseSample(mgdl = 125.0, timestampMs = 10_000_000L + 5 * 60_000L, sequence = 12L)
        assertTrue(DexcomG7Ingest.shouldAccept(first))
    }

    @Test
    fun `after a sensor change a reading right after the last one of the old sensor is dropped`() {
        assertTrue(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = 10_000_000L, sequence = 500L)))

        DexcomG7Ingest.onSensorChanged()

        // Two readings two minutes apart would be read as doubled values. The next one, five minutes later, is taken.
        assertFalse(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 125.0, timestampMs = 10_000_000L + 2 * 60_000L, sequence = 12L)))
        assertTrue(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 126.0, timestampMs = 10_000_000L + 7 * 60_000L, sequence = 13L)))
    }

    @Test
    fun `seed sequence floor rejects re-reads after a restart`() {
        // Simulate rehydration after an app update: last accepted sequence was 100.
        DexcomG7Ingest.seed(lastSequence = 100L, recentTimestampsMs = emptyList())
        // A backfilled/re-read reading at or below the floor is rejected even with a fresh timestamp.
        assertFalse(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 100.0, timestampMs = 5_000_000L, sequence = 100L)))
        assertFalse(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 100.0, timestampMs = 5_000_000L, sequence = 99L)))
        // A genuinely new reading above the floor is accepted.
        assertTrue(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 100.0, timestampMs = 6_000_000L, sequence = 101L)))
    }

    @Test
    fun `seed timestamps reject recomputed re-reads within window`() {
        // The parser recomputes ts = now - age on each read, so a re-read after restart lands at a
        // slightly different timestamp that DB dedup (exact match) misses. Seeding recent stored
        // timestamps re-arms the near-duplicate window so the re-read is still dropped.
        DexcomG7Ingest.seed(lastSequence = -1L, recentTimestampsMs = listOf(2_000_000L))
        val reRead = G7GlucoseSample(mgdl = 120.0, timestampMs = 2_000_000L + 30_000L) // 30 s off, no sequence
        assertFalse(DexcomG7Ingest.shouldAccept(reRead))
    }

    private val now = 1_700_000_000_000L
    private val sensor = "AA:BB:CC:DD:EE:01"

    private fun fromWatch(enabled: Boolean = true, address: String? = sensor, phoneAddress: String? = sensor, mgdl: Double = 120.0, timestampMs: Long = now) =
        DexcomG7Ingest.mayFeedLoopFromWatch(enabled, address, phoneAddress, mgdl, timestampMs, now)

    private fun watchSample(timestampMs: Long, sequence: Long? = null) =
        G7GlucoseSample(mgdl = 120.0, timestampMs = timestampMs, sequence = sequence, displaySlot = G7DisplaySlot.WATCH)

    @Test
    fun `a watch reading of the same sensor may feed the loop when the setting is on`() {
        assertTrue(fromWatch())
        assertTrue(fromWatch(timestampMs = now - DexcomG7Ingest.WATCH_MAX_AGE_MS))
    }

    @Test
    fun `a watch reading older than the sensor backfill is refused`() {
        assertFalse(fromWatch(timestampMs = now - DexcomG7Ingest.WATCH_MAX_AGE_MS - 1))
        assertFalse(fromWatch(timestampMs = now - 24 * 3_600_000L))
    }

    @Test
    fun `watch readings are refused when the watch clock does not agree with the phone clock`() {
        assertTrue(DexcomG7Ingest.watchClockAgrees(now, now))
        assertTrue(DexcomG7Ingest.watchClockAgrees(now - DexcomG7Ingest.WATCH_MAX_CLOCK_SKEW_MS, now))
        assertTrue(DexcomG7Ingest.watchClockAgrees(now + DexcomG7Ingest.WATCH_MAX_CLOCK_SKEW_MS, now))
        // A watch clock behind: its readings would look older or newer than they are.
        assertFalse(DexcomG7Ingest.watchClockAgrees(now - DexcomG7Ingest.WATCH_MAX_CLOCK_SKEW_MS - 1, now))
        assertFalse(DexcomG7Ingest.watchClockAgrees(now + DexcomG7Ingest.WATCH_MAX_CLOCK_SKEW_MS + 1, now))
        // A watch app that does not send its clock.
        assertFalse(DexcomG7Ingest.watchClockAgrees(null, now))
    }

    @Test
    fun `a watch reading is refused when the setting is off`() {
        assertFalse(fromWatch(enabled = false))
    }

    @Test
    fun `a watch reading of another sensor or with no sensor on the phone is refused`() {
        assertFalse(fromWatch(address = "AA:BB:CC:DD:EE:02"))
        assertFalse(fromWatch(address = null))
        assertFalse(fromWatch(phoneAddress = null))
        assertFalse(fromWatch(address = "", phoneAddress = ""))
    }

    @Test
    fun `a watch reading out of the sensor's range is refused`() {
        assertFalse(fromWatch(mgdl = 39.0))
        assertFalse(fromWatch(mgdl = 401.0))
        assertTrue(fromWatch(mgdl = 40.0))
        assertTrue(fromWatch(mgdl = 400.0))
    }

    @Test
    fun `a watch reading in the future is refused`() {
        assertTrue(fromWatch(timestampMs = now + DexcomG7Ingest.WATCH_MAX_AHEAD_MS))
        assertFalse(fromWatch(timestampMs = now + DexcomG7Ingest.WATCH_MAX_AHEAD_MS + 1))
        assertFalse(fromWatch(timestampMs = 0L))
    }

    @Test
    fun `a watch reading fills a hole behind a newer phone reading`() {
        DexcomG7Ingest.seed(lastSequence = 100L, recentTimestampsMs = emptyList())
        assertTrue(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 100.0, timestampMs = now, sequence = 101L)))
        // 20 minutes older than the phone's newest reading: the sequence floor does not apply to it.
        assertTrue(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now - 20 * 60_000L)))
    }

    @Test
    fun `the watch copy and the phone copy of the same reading go in once`() {
        // The watch first, then the phone's backfill of the same reading, a few seconds apart.
        assertTrue(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now)))
        assertFalse(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = now + 5_000L, sequence = 200L)))
        // The phone first, then the watch.
        assertTrue(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = now + 300_000L, sequence = 201L)))
        assertFalse(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now + 303_000L)))
        // The same watch reading sent again.
        assertFalse(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now)))
    }

    @Test
    fun `only a watch slot reading with no sequence takes the watch path`() {
        assertFalse(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now).copy(displaySlot = G7DisplaySlot.PHONE)))
        assertFalse(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now, sequence = 5L)))
    }
}
