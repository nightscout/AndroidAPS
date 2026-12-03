package app.aaps.ui.compose.overview.graphs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The stretches of COB failover that the treatment belt draws as dots, see [cobFailoverStretches],
 * and where the dots of a stretch go, see [cobFailoverDotXs].
 *
 * Failover comes as one point per 5 minute step. These pin how the points join into stretches, and
 * that every stretch shows as dots at any zoom.
 */
class CobFailoverStretchesTest {

    private val minTimestamp = 1_000_000_000L

    private fun minutes(count: Long) = minTimestamp + count * 60_000L

    @Test fun `no points give no stretch`() {
        assertTrue(cobFailoverStretches(emptyList(), minTimestamp).isEmpty())
    }

    @Test fun `one point covers half a step on each side`() {
        assertEquals(listOf(7.5..12.5), cobFailoverStretches(listOf(minutes(10)), minTimestamp))
    }

    @Test fun `points one step apart join into one stretch`() {
        assertEquals(listOf(7.5..22.5), cobFailoverStretches(listOf(minutes(10), minutes(15), minutes(20)), minTimestamp))
    }

    @Test fun `a point that comes a little late does not split a stretch`() {
        assertEquals(listOf(7.5..19.5), cobFailoverStretches(listOf(minutes(10), minutes(17)), minTimestamp))
    }

    @Test fun `a real pause splits it`() {
        assertEquals(
            listOf(7.5..12.5, 37.5..42.5),
            cobFailoverStretches(listOf(minutes(40), minutes(10)), minTimestamp)
        )
    }

    @Test fun `the dots are one pitch apart and centred in the stretch`() {
        // 50 long, pitch 20: three dots take 40, so 5 is left on each side
        assertEquals(listOf(105f, 125f, 145f), cobFailoverDotXs(100f, 150f, 20f, 0f, 1000f))
    }

    @Test fun `a stretch shorter than the pitch still gets one dot in its middle`() {
        // Zoomed out, one guessed step is narrower than a dot, and must not disappear
        assertEquals(listOf(102f), cobFailoverDotXs(100f, 104f, 20f, 0f, 1000f))
    }

    @Test fun `the dots move with the stretch when the graph scrolls`() {
        assertEquals(listOf(85f, 105f, 125f), cobFailoverDotXs(80f, 130f, 20f, 0f, 1000f))
    }

    @Test fun `scrolling the stretch half off the screen does not move the dots left on it`() {
        assertEquals(listOf(125f, 145f), cobFailoverDotXs(100f, 150f, 20f, 110f, 1000f))
        assertEquals(listOf(105f, 125f), cobFailoverDotXs(100f, 150f, 20f, 0f, 130f))
    }

    @Test fun `a stretch off the screen has no dots`() {
        assertTrue(cobFailoverDotXs(100f, 150f, 20f, 200f, 1000f).isEmpty())
        assertTrue(cobFailoverDotXs(100f, 104f, 20f, 0f, 50f).isEmpty())
    }
}
