package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.session.G7CalibrationGate.Refusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class G7CalibrationGateTest {

    private val now = 1_700_000_000_000L

    private fun reading(ageMs: Long = 60_000L, rate: Double? = 0.5) =
        G7GlucoseSample(mgdl = 120.0, timestampMs = now - ageMs, trendSlopeMgdlPerMin = rate)

    private fun check(
        glucose: Int = 120,
        bloodAgoMs: Long = 60_000L,
        phase: G7WarmupState.Phase = G7WarmupState.Phase.READY,
        last: G7GlucoseSample? = reading(),
    ) = G7CalibrationGate.check(glucose, now - bloodAgoMs, now, phase, last)

    @Test
    fun `a stable sensor with a fresh reading takes the value`() {
        assertNull(check())
    }

    @Test
    fun `the gap between two radio windows is not a reason to refuse`() {
        assertNull(check(phase = G7WarmupState.Phase.RECONNECTING))
        assertNull(check(phase = G7WarmupState.Phase.CONNECTING))
    }

    @Test
    fun `values outside 40 to 400 are refused`() {
        assertEquals(Refusal.OUT_OF_RANGE, check(glucose = 39))
        assertEquals(Refusal.OUT_OF_RANGE, check(glucose = 401))
        assertNull(check(glucose = 40))
        assertNull(check(glucose = 400))
    }

    @Test
    fun `blood older than one hour or in the future is refused`() {
        assertEquals(Refusal.TOO_OLD, check(bloodAgoMs = 61L * 60_000L))
        assertEquals(Refusal.TOO_OLD, check(bloodAgoMs = -60_000L))
    }

    @Test
    fun `a warming or failed sensor is refused`() {
        assertEquals(Refusal.NOT_READY, check(phase = G7WarmupState.Phase.WARMING))
        assertEquals(Refusal.NOT_READY, check(phase = G7WarmupState.Phase.FAILED))
    }

    @Test
    fun `no recent reading is refused`() {
        assertEquals(Refusal.NO_RECENT_READING, check(last = null))
        assertEquals(Refusal.NO_RECENT_READING, check(last = reading(ageMs = G7CalibrationGate.RECENT_READING_MS + 1)))
    }

    @Test
    fun `glucose changing faster than 2 per minute is refused in both directions`() {
        assertEquals(Refusal.CHANGING_TOO_FAST, check(last = reading(rate = 2.1)))
        assertEquals(Refusal.CHANGING_TOO_FAST, check(last = reading(rate = -2.1)))
        assertNull(check(last = reading(rate = 2.0)))
    }

    @Test
    fun `a reading without a trend is refused`() {
        assertEquals(Refusal.RATE_UNKNOWN, check(last = reading(rate = null)))
    }
}
