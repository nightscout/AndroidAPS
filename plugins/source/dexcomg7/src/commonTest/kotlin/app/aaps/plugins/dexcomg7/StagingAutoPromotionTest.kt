package app.aaps.plugins.dexcomg7

import app.aaps.plugins.dexcomg7.StagingAutoPromotion.Decision
import kotlin.test.Test
import kotlin.test.assertEquals

class StagingAutoPromotionTest {

    private val minute = 60L * 1000L
    private val hour = 60L * minute
    private val now = 1_000L * hour
    private val start = now - 11L * hour

    /** One reading every 5 min over the last 30 min, the newest one 1 min ago. */
    private fun everyFiveMinutes(mgdl: Double = 120.0) =
        (0 until 6).map { i -> (now - minute - i * 5L * minute) to mgdl }

    private fun decide(
        enabled: Boolean = true,
        delayHours: Int = 10,
        startMs: Long = start,
        readings: List<Pair<Long, Double>> = everyFiveMinutes(),
        minRecent: Int = 4,
    ) = StagingAutoPromotion.decide(enabled, delayHours, startMs, readings, minRecent, now)

    @Test
    fun `promotes when every check passes`() {
        assertEquals(Decision.PROMOTE, decide())
    }

    @Test
    fun `does nothing when the setting is off`() {
        assertEquals(Decision.DISABLED, decide(enabled = false))
    }

    @Test
    fun `does nothing without a start time`() {
        assertEquals(Decision.NO_START, decide(startMs = 0L))
    }

    @Test
    fun `waits until the set hours have passed`() {
        assertEquals(Decision.TOO_EARLY, decide(delayHours = 12))
        assertEquals(Decision.PROMOTE, decide(startMs = now - 10L * hour))
        assertEquals(Decision.TOO_EARLY, decide(startMs = now - 10L * hour + 1))
    }

    @Test
    fun `needs enough recent readings`() {
        assertEquals(Decision.TOO_FEW_RECENT, decide(readings = everyFiveMinutes().take(3)))
        assertEquals(Decision.TOO_FEW_RECENT, decide(readings = emptyList()))
    }

    @Test
    fun `old readings do not count as recent`() {
        val old = (0 until 10).map { i -> (now - 40L * minute - i * minute) to 120.0 }
        assertEquals(Decision.TOO_FEW_RECENT, decide(readings = old))
    }

    @Test
    fun `refuses when the newest reading is too old`() {
        val readings = (0 until 4).map { i -> (now - 16L * minute - i * minute) to 120.0 }
        assertEquals(Decision.STALE, decide(readings = readings))
    }

    @Test
    fun `refuses when a recent reading is at the sensor limit`() {
        assertEquals(Decision.RAILED, decide(readings = everyFiveMinutes() + ((now - 2L * minute) to 39.0)))
        assertEquals(Decision.RAILED, decide(readings = everyFiveMinutes() + ((now - 2L * minute) to 400.0)))
    }

    @Test
    fun `a reading in the future is ignored`() {
        val readings = everyFiveMinutes().take(3) + ((now + 5L * minute) to 120.0)
        assertEquals(Decision.TOO_FEW_RECENT, decide(readings = readings))
    }
}
