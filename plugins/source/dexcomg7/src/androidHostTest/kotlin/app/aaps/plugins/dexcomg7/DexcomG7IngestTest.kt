package app.aaps.plugins.dexcomg7

import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.plugins.dexcomg7.driver.G7DisplaySlot
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class DexcomG7IngestTest {

    @BeforeEach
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

        assertThat(gv.timestamp).isEqualTo(1_700_000_000_000L)
        assertThat(gv.value).isEqualTo(118.0)
        assertThat(gv.raw).isNull()
        assertThat(gv.noise).isNull()
        assertThat(gv.trendArrow).isEqualTo(TrendArrow.FORTY_FIVE_UP)
        assertThat(gv.sourceSensor).isEqualTo(SourceSensor.DEXCOM_G7)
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
        assertThat(DexcomG7Ingest.mayFeedLoop(watch)).isFalse()
        assertThat(DexcomG7Ingest.shouldAccept(watch)).isFalse()
        // It did not move the dedup state either: the phone's copy of the same reading still goes in.
        assertThat(DexcomG7Ingest.shouldAccept(watch.copy(displaySlot = G7DisplaySlot.PHONE))).isTrue()
    }

    @Test
    fun `mapToGv keeps NONE when the sensor sent no usable trend`() {
        val gv = DexcomG7Ingest.mapToGv(
            G7GlucoseSample(mgdl = 90.0, timestampMs = 1L, trendSlopeMgdlPerMin = null)
        )
        assertThat(gv.trendArrow).isEqualTo(TrendArrow.NONE)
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
            assertThat(gv.trendArrow).isNotEqualTo(TrendArrow.NONE)
        }
    }

    @Test
    fun `trendArrowFor maps slope to arrow at every boundary`() {
        assertThat(DexcomG7Ingest.trendArrowFor(null)).isEqualTo(TrendArrow.NONE)
        assertThat(DexcomG7Ingest.trendArrowFor(4.0)).isEqualTo(TrendArrow.DOUBLE_UP)
        assertThat(DexcomG7Ingest.trendArrowFor(3.0)).isEqualTo(TrendArrow.DOUBLE_UP)
        assertThat(DexcomG7Ingest.trendArrowFor(2.9)).isEqualTo(TrendArrow.SINGLE_UP)
        assertThat(DexcomG7Ingest.trendArrowFor(2.0)).isEqualTo(TrendArrow.SINGLE_UP)
        assertThat(DexcomG7Ingest.trendArrowFor(1.9)).isEqualTo(TrendArrow.FORTY_FIVE_UP)
        assertThat(DexcomG7Ingest.trendArrowFor(1.0)).isEqualTo(TrendArrow.FORTY_FIVE_UP)
        assertThat(DexcomG7Ingest.trendArrowFor(0.9)).isEqualTo(TrendArrow.FLAT)
        assertThat(DexcomG7Ingest.trendArrowFor(0.0)).isEqualTo(TrendArrow.FLAT)
        assertThat(DexcomG7Ingest.trendArrowFor(-0.9)).isEqualTo(TrendArrow.FLAT)
        assertThat(DexcomG7Ingest.trendArrowFor(-1.0)).isEqualTo(TrendArrow.FORTY_FIVE_DOWN)
        assertThat(DexcomG7Ingest.trendArrowFor(-1.9)).isEqualTo(TrendArrow.FORTY_FIVE_DOWN)
        assertThat(DexcomG7Ingest.trendArrowFor(-2.0)).isEqualTo(TrendArrow.SINGLE_DOWN)
        assertThat(DexcomG7Ingest.trendArrowFor(-2.9)).isEqualTo(TrendArrow.SINGLE_DOWN)
        assertThat(DexcomG7Ingest.trendArrowFor(-3.0)).isEqualTo(TrendArrow.DOUBLE_DOWN)
        assertThat(DexcomG7Ingest.trendArrowFor(-5.0)).isEqualTo(TrendArrow.DOUBLE_DOWN)
    }

    @Test
    fun `warmup WARMING blocks ingest`() {
        assertThat(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.WARMING)).isTrue()
        assertThat(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.READY)).isFalse()
        assertThat(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.IDLE)).isFalse()
        assertThat(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.PAIRING)).isFalse()
        assertThat(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.FAILED)).isFalse()
    }

    @Test
    fun `shouldAccept drops near-duplicate timestamps`() {
        val a = G7GlucoseSample(mgdl = 100.0, timestampMs = 1_000_000L)
        val near = G7GlucoseSample(mgdl = 101.0, timestampMs = 1_000_000L + 60_000L)
        val far = G7GlucoseSample(mgdl = 102.0, timestampMs = 1_000_000L + DexcomG7Ingest.DEDUP_WINDOW_MS)
        assertThat(DexcomG7Ingest.shouldAccept(a)).isTrue()
        assertThat(DexcomG7Ingest.shouldAccept(near)).isFalse()
        assertThat(DexcomG7Ingest.shouldAccept(far)).isTrue()
    }

    @Test
    fun `shouldAccept drops duplicate sequence`() {
        val a = G7GlucoseSample(mgdl = 110.0, timestampMs = 10L, sequence = 7L)
        val b = G7GlucoseSample(mgdl = 111.0, timestampMs = 10L + DexcomG7Ingest.DEDUP_WINDOW_MS, sequence = 7L)
        assertThat(DexcomG7Ingest.shouldAccept(a)).isTrue()
        assertThat(DexcomG7Ingest.shouldAccept(b)).isFalse()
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
            assertThat(DexcomG7Ingest.shouldAccept(old)).isTrue()
        }

        DexcomG7Ingest.onSensorChanged()

        // The backfill of the new sensor: no sequence, each reading 7 s beside the slot of the old one.
        val accepted = (0..4).filter { slot ->
            DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 125.0, timestampMs = start + slot * fiveMin - 7_000L))
        }
        // Only the hole of the old sensor is filled.
        assertThat(accepted).containsExactly(3)
    }

    @Test
    fun `after a sensor change the low sequence numbers of the new sensor are accepted`() {
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = 10_000_000L, sequence = 500L))).isTrue()

        DexcomG7Ingest.onSensorChanged()

        // Five minutes later, counted from the start of the new sensor.
        val first = G7GlucoseSample(mgdl = 125.0, timestampMs = 10_000_000L + 5 * 60_000L, sequence = 12L)
        assertThat(DexcomG7Ingest.shouldAccept(first)).isTrue()
    }

    @Test
    fun `after a sensor change a reading right after the last one of the old sensor is dropped`() {
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = 10_000_000L, sequence = 500L))).isTrue()

        DexcomG7Ingest.onSensorChanged()

        // Two readings two minutes apart would be read as doubled values. The next one, five minutes later, is taken.
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 125.0, timestampMs = 10_000_000L + 2 * 60_000L, sequence = 12L))).isFalse()
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 126.0, timestampMs = 10_000_000L + 7 * 60_000L, sequence = 13L))).isTrue()
    }

    @Test
    fun `a sensor paired on the start screen gets its readings although the old sensor counted higher`() {
        // The app started with the old sensor: its floor is 53.
        DexcomG7Ingest.seed(lastSequence = 53L, recentTimestampsMs = emptyList(), serial = "OLD")
        DexcomG7Ingest.useSensor("NEW")

        // The new sensor counts from a low number. Seen on a test phone on 2026-12-14: every live reading was refused.
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = 10_000_000L, sequence = 24L))).isTrue()
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 113.0, timestampMs = 10_000_000L + 5 * 60_000L, sequence = 25L))).isTrue()
    }

    @Test
    fun `the same sensor keeps its floor`() {
        DexcomG7Ingest.seed(lastSequence = 53L, recentTimestampsMs = emptyList(), serial = "SAME")
        DexcomG7Ingest.useSensor("SAME")

        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = 10_000_000L, sequence = 53L))).isFalse()
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = 10_000_000L, sequence = 54L))).isTrue()
    }

    @Test
    fun `a new sensor does not fill in readings beside those of the old sensor`() {
        // The old sensor has a stored reading. The new sensor sends its history for the same time.
        DexcomG7Ingest.seed(lastSequence = 53L, recentTimestampsMs = listOf(10_000_000L), serial = "OLD")
        DexcomG7Ingest.useSensor("NEW")

        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 155.0, timestampMs = 10_000_000L + 30_000L))).isFalse()
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 150.0, timestampMs = 10_000_000L + 5 * 60_000L, sequence = 2L))).isTrue()
    }

    @Test
    fun `no stored sensor changes nothing`() {
        DexcomG7Ingest.seed(lastSequence = 53L, recentTimestampsMs = emptyList(), serial = "OLD")
        DexcomG7Ingest.useSensor(null)

        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = 10_000_000L, sequence = 24L))).isFalse()
    }

    @Test
    fun `a promotion is not undone by the serial of the promoted sensor`() {
        DexcomG7Ingest.seed(lastSequence = 53L, recentTimestampsMs = emptyList(), serial = "OLD")
        DexcomG7Ingest.onSensorChanged()
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = 10_000_000L, sequence = 30L))).isTrue()

        // The first reading after the promotion names the promoted sensor; its own floor stays.
        DexcomG7Ingest.useSensor("PROMOTED")
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 121.0, timestampMs = 10_000_000L + 5 * 60_000L, sequence = 30L))).isFalse()
    }

    @Test
    fun `seed sequence floor rejects re-reads after a restart`() {
        // Simulate rehydration after an app update: last accepted sequence was 100.
        DexcomG7Ingest.seed(lastSequence = 100L, recentTimestampsMs = emptyList())
        // A backfilled/re-read reading at or below the floor is rejected even with a fresh timestamp.
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 100.0, timestampMs = 5_000_000L, sequence = 100L))).isFalse()
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 100.0, timestampMs = 5_000_000L, sequence = 99L))).isFalse()
        // A genuinely new reading above the floor is accepted.
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 100.0, timestampMs = 6_000_000L, sequence = 101L))).isTrue()
    }

    @Test
    fun `seed timestamps reject recomputed re-reads within window`() {
        // The parser recomputes ts = now - age on each read, so a re-read after restart lands at a
        // slightly different timestamp that DB dedup (exact match) misses. Seeding recent stored
        // timestamps re-arms the near-duplicate window so the re-read is still dropped.
        DexcomG7Ingest.seed(lastSequence = -1L, recentTimestampsMs = listOf(2_000_000L))
        val reRead = G7GlucoseSample(mgdl = 120.0, timestampMs = 2_000_000L + 30_000L) // 30 s off, no sequence
        assertThat(DexcomG7Ingest.shouldAccept(reRead)).isFalse()
    }

    private val now = 1_700_000_000_000L
    private val sensor = "AA:BB:CC:DD:EE:01"

    private fun fromWatch(enabled: Boolean = true, address: String? = sensor, phoneAddress: String? = sensor, mgdl: Double = 120.0, timestampMs: Long = now) =
        DexcomG7Ingest.mayFeedLoopFromWatch(enabled, address, phoneAddress, mgdl, timestampMs, now)

    private fun watchSample(timestampMs: Long, sequence: Long? = null) =
        G7GlucoseSample(mgdl = 120.0, timestampMs = timestampMs, sequence = sequence, displaySlot = G7DisplaySlot.WATCH)

    @Test
    fun `a watch reading of the same sensor may feed the loop when the setting is on`() {
        assertThat(fromWatch()).isTrue()
        assertThat(fromWatch(timestampMs = now - DexcomG7Ingest.WATCH_MAX_AGE_MS)).isTrue()
    }

    @Test
    fun `a watch reading older than the sensor backfill is refused`() {
        assertThat(fromWatch(timestampMs = now - DexcomG7Ingest.WATCH_MAX_AGE_MS - 1)).isFalse()
        assertThat(fromWatch(timestampMs = now - 24 * 3_600_000L)).isFalse()
    }

    @Test
    fun `watch readings are refused when the watch clock does not agree with the phone clock`() {
        assertThat(DexcomG7Ingest.watchClockAgrees(now, now)).isTrue()
        assertThat(DexcomG7Ingest.watchClockAgrees(now - DexcomG7Ingest.WATCH_MAX_CLOCK_SKEW_MS, now)).isTrue()
        assertThat(DexcomG7Ingest.watchClockAgrees(now + DexcomG7Ingest.WATCH_MAX_CLOCK_SKEW_MS, now)).isTrue()
        // A watch clock behind: its readings would look older or newer than they are.
        assertThat(DexcomG7Ingest.watchClockAgrees(now - DexcomG7Ingest.WATCH_MAX_CLOCK_SKEW_MS - 1, now)).isFalse()
        assertThat(DexcomG7Ingest.watchClockAgrees(now + DexcomG7Ingest.WATCH_MAX_CLOCK_SKEW_MS + 1, now)).isFalse()
        // A watch app that does not send its clock.
        assertThat(DexcomG7Ingest.watchClockAgrees(null, now)).isFalse()
    }

    @Test
    fun `a watch reading is refused when the setting is off`() {
        assertThat(fromWatch(enabled = false)).isFalse()
    }

    @Test
    fun `a watch reading of another sensor, or with no sensor on the phone, is refused`() {
        assertThat(fromWatch(address = "AA:BB:CC:DD:EE:02")).isFalse()
        assertThat(fromWatch(address = null)).isFalse()
        assertThat(fromWatch(phoneAddress = null)).isFalse()
        assertThat(fromWatch(address = "", phoneAddress = "")).isFalse()
    }

    @Test
    fun `a watch reading out of the sensor's range is refused`() {
        assertThat(fromWatch(mgdl = 39.0)).isFalse()
        assertThat(fromWatch(mgdl = 401.0)).isFalse()
        assertThat(fromWatch(mgdl = 40.0)).isTrue()
        assertThat(fromWatch(mgdl = 400.0)).isTrue()
    }

    @Test
    fun `a watch reading in the future is refused`() {
        assertThat(fromWatch(timestampMs = now + DexcomG7Ingest.WATCH_MAX_AHEAD_MS)).isTrue()
        assertThat(fromWatch(timestampMs = now + DexcomG7Ingest.WATCH_MAX_AHEAD_MS + 1)).isFalse()
        assertThat(fromWatch(timestampMs = 0L)).isFalse()
    }

    @Test
    fun `a watch reading fills a hole behind a newer phone reading`() {
        DexcomG7Ingest.seed(lastSequence = 100L, recentTimestampsMs = emptyList())
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 100.0, timestampMs = now, sequence = 101L))).isTrue()
        // 20 minutes older than the phone's newest reading: the sequence floor does not apply to it.
        assertThat(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now - 20 * 60_000L))).isTrue()
    }

    @Test
    fun `the watch copy and the phone copy of the same reading go in once`() {
        // The watch first, then the phone's backfill of the same reading, a few seconds apart.
        assertThat(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now))).isTrue()
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = now + 5_000L, sequence = 200L))).isFalse()
        // The phone first, then the watch.
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = now + 300_000L, sequence = 201L))).isTrue()
        assertThat(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now + 303_000L))).isFalse()
        // The same watch reading sent again.
        assertThat(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now))).isFalse()
    }

    @Test
    fun `only a watch slot reading with no sequence takes the watch path`() {
        assertThat(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now).copy(displaySlot = G7DisplaySlot.PHONE))).isFalse()
        assertThat(DexcomG7Ingest.shouldAcceptFromWatch(watchSample(now, sequence = 5L))).isFalse()
    }
}
