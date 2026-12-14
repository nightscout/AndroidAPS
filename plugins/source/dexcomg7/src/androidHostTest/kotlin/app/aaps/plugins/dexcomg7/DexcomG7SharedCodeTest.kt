package app.aaps.plugins.dexcomg7

import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.source.CgmWarmupStatus
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Dexcom ONE+ ingest gate and warm-up mapping, written with kotlin.test only.
 *
 * The ingest gate is guarded by `AapsLock` rather than `synchronized`, so this code does not
 * depend on the JVM. Test names stay free of commas, so the class can move to a shared test source
 * set unchanged when the driver gets more targets.
 */
class DexcomG7SharedCodeTest {

    @BeforeTest
    fun clearDedup() = DexcomG7Ingest.reset()

    @AfterTest
    fun clearDedupAfter() = DexcomG7Ingest.reset()

    // ---- ingest dedup, which now runs under AapsLock rather than synchronized ----

    @Test
    fun `a first reading is accepted and the same one again is not`() {
        val sample = G7GlucoseSample(mgdl = 120.0, timestampMs = 1_000_000L, sequence = 7L)
        assertTrue(DexcomG7Ingest.shouldAccept(sample))
        assertFalse(DexcomG7Ingest.shouldAccept(sample))
    }

    @Test
    fun `a reading inside the dedup window is dropped and one outside it is taken`() {
        val first = G7GlucoseSample(mgdl = 120.0, timestampMs = 1_000_000L, sequence = 1L)
        assertTrue(DexcomG7Ingest.shouldAccept(first))
        val tooClose = first.copy(timestampMs = first.timestampMs + DexcomG7Ingest.DEDUP_WINDOW_MS - 1, sequence = 2L)
        assertFalse(DexcomG7Ingest.shouldAccept(tooClose))
        val farEnough = first.copy(timestampMs = first.timestampMs + DexcomG7Ingest.DEDUP_WINDOW_MS, sequence = 3L)
        assertTrue(DexcomG7Ingest.shouldAccept(farEnough))
    }

    @Test
    fun `a sequence at or below the seeded high water mark is refused`() {
        DexcomG7Ingest.seed(lastSequence = 10L, recentTimestampsMs = emptyList())
        assertFalse(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 100.0, timestampMs = 5_000_000L, sequence = 10L)))
        assertTrue(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 100.0, timestampMs = 5_000_000L, sequence = 11L)))
    }

    @Test
    fun `reset clears the floor so a new sensor low sequence is taken again`() {
        DexcomG7Ingest.seed(lastSequence = 500L, recentTimestampsMs = emptyList())
        val fresh = G7GlucoseSample(mgdl = 100.0, timestampMs = 9_000_000L, sequence = 3L)
        assertFalse(DexcomG7Ingest.shouldAccept(fresh))
        DexcomG7Ingest.reset()
        assertTrue(DexcomG7Ingest.shouldAccept(fresh))
    }

    @Test
    fun `ingest is blocked only while the sensor is warming`() {
        assertTrue(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.WARMING))
        assertFalse(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.PAIRING))
        assertFalse(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.IDLE))
        assertFalse(DexcomG7Ingest.isWarmupBlockingIngest(G7WarmupState.Phase.READY))
    }

    // ---- the slope to arrow mapping ----

    @Test
    fun `a missing slope stays NONE rather than becoming flat`() {
        assertEquals(TrendArrow.NONE, DexcomG7Ingest.trendArrowFor(null))
    }

    @Test
    fun `each slope step maps to its arrow`() {
        assertEquals(TrendArrow.DOUBLE_UP, DexcomG7Ingest.trendArrowFor(3.0))
        assertEquals(TrendArrow.SINGLE_UP, DexcomG7Ingest.trendArrowFor(2.0))
        assertEquals(TrendArrow.FORTY_FIVE_UP, DexcomG7Ingest.trendArrowFor(1.0))
        assertEquals(TrendArrow.FLAT, DexcomG7Ingest.trendArrowFor(0.0))
        assertEquals(TrendArrow.FORTY_FIVE_DOWN, DexcomG7Ingest.trendArrowFor(-1.5))
        assertEquals(TrendArrow.SINGLE_DOWN, DexcomG7Ingest.trendArrowFor(-2.5))
        assertEquals(TrendArrow.DOUBLE_DOWN, DexcomG7Ingest.trendArrowFor(-3.0))
    }

    @Test
    fun `a mapped reading carries the native source sensor`() {
        val gv = DexcomG7Ingest.mapToGv(
            G7GlucoseSample(mgdl = 142.0, timestampMs = 1_700_000_000_000L, trendSlopeMgdlPerMin = 1.2, sequence = 4L)
        )
        assertEquals(SourceSensor.DEXCOM_ONEPLUS_NATIVE, gv.sourceSensor)
        assertEquals(142.0, gv.value)
        assertEquals(1_700_000_000_000L, gv.timestamp)
        assertEquals(TrendArrow.FORTY_FIVE_UP, gv.trendArrow)
    }

    // ---- warm-up mapping ----

    @Test
    fun `a terminal warm-up phase shows nothing`() {
        assertNull(DexcomG7WarmupMapper.toCgmWarmupStatus(G7WarmupState(G7WarmupState.Phase.READY)))
        assertNull(DexcomG7WarmupMapper.toCgmWarmupStatus(G7WarmupState(G7WarmupState.Phase.IDLE)))
        assertNull(DexcomG7WarmupMapper.toCgmWarmupStatus(G7WarmupState(G7WarmupState.Phase.FAILED)))
    }

    @Test
    fun `warming carries the countdown and a total so the ring can fill`() {
        val status = DexcomG7WarmupMapper.toCgmWarmupStatus(
            G7WarmupState(G7WarmupState.Phase.WARMING, remainingMs = 600_000L)
        )
        assertTrue(status != null && status.active)
        assertEquals(CgmWarmupStatus.Phase.WARMING, status.phase)
        assertEquals(600_000L, status.remainingMs)
        assertTrue((status.totalMs ?: 0L) > 0L)
    }

    @Test
    fun `a reconnect without a deadline has no countdown total`() {
        val status = DexcomG7WarmupMapper.toCgmWarmupStatus(
            G7WarmupState(G7WarmupState.Phase.RECONNECTING)
        )
        assertEquals(CgmWarmupStatus.Phase.RECONNECTING, status?.phase)
        assertNull(status?.totalMs)
    }
}
