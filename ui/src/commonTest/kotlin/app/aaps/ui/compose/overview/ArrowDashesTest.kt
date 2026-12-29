package app.aaps.ui.compose.overview

import app.aaps.core.data.model.RM
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The dashes of the running-mode arrow in the BG ring, see [arrowDashes]: on the left side, growing toward the head. */
class ArrowDashesTest {

    private val dashes = arrowDashes()

    @Test
    fun theArrowRunsUpTheLeftSideFromAbout8OClockTo10() {
        assertEquals(140f, dashes.first().startAngle)
        val last = dashes.last()
        assertEquals(208f, last.startAngle + last.sweepAngle, 0.001f)
        // Never at the top (270°), the right (0°) or the bottom (90°), where the trend sits; and inside the gap the
        // BG ring leaves for it, from 128° to 229° (its round ends reach about 4° further)
        assertTrue(dashes.all { it.startAngle > 132f && it.startAngle + it.sweepAngle < 225f })
    }

    @Test
    fun aStoppedLoopsDashesEndEarlierToLeaveRoomForThePauseSign() {
        val stopped = arrowDashes(end = 200f)
        assertEquals(140f, stopped.first().startAngle)
        val last = stopped.last()
        assertEquals(200f, last.startAngle + last.sweepAngle, 0.001f)
    }

    @Test
    fun theTailIsFaintSoItFadesInOutOfTheGap() {
        assertTrue(dashes.first().alpha < 0.5f, "${dashes.first()}")
        assertEquals(1f, dashes.last().alpha, 0.1f)
    }

    @Test
    fun theLightIsWhereTheCalculationHasGotAndFadesAroundIt() {
        assertEquals(1f, lightOn(at = 0.4f, progress = 0.4f), 0.001f)
        assertTrue(lightOn(at = 0.45f, progress = 0.4f) in 0.01f..0.99f)
        assertEquals(0f, lightOn(at = 0.9f, progress = 0.4f))
    }

    @Test
    fun noLightWhenNoCalculationRuns() {
        // 0 when none runs; a finished one is not shown either
        assertEquals(0f, lightOn(at = 0f, progress = 0f))
        assertEquals(0f, lightOn(at = 1f, progress = 1f))
    }

    @Test
    fun eachDashIsLongerThickerAndStrongerThanTheOneBefore() {
        // The last may be cut short by the head
        dashes.dropLast(1).zipWithNext().forEach { (before, after) ->
            assertTrue(after.sweepAngle > before.sweepAngle, "length $before -> $after")
        }
        dashes.zipWithNext().forEach { (before, after) ->
            assertTrue(after.width > before.width, "width $before -> $after")
            assertTrue(after.alpha > before.alpha, "strength $before -> $after")
        }
    }

    @Test
    fun theDashesDoNotTouch() {
        dashes.zipWithNext().forEach { (before, after) ->
            assertTrue(after.startAngle > before.startAngle + before.sweepAngle, "$before touches $after")
        }
    }

    @Test
    fun thereAreEnoughDashesToReadAsAnArrow() {
        assertTrue(dashes.size >= 6, "${dashes.size} dashes")
    }

    @Test
    fun theBgRingLeavesTheArrowsPlaceFreeWhenThereIsAMode() {
        val arc = bgRingArc(RM.Mode.CLOSED_LOOP)
        assertEquals(229f, arc.startAngle)
        // From 229° round to 128°
        assertEquals(128f, (arc.startAngle + arc.sweepAngle) % 360f, 0.001f)
    }

    @Test
    fun anUnknownModeHasTheWholeRing() {
        assertEquals(BgRingArc.FULL, bgRingArc(null))
    }
}
