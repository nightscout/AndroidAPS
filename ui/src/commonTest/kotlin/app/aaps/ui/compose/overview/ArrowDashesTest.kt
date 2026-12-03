package app.aaps.ui.compose.overview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The dashes of the running-mode arrow, see [arrowDashes]: on the left side, growing toward the head. */
class ArrowDashesTest {

    private val dashes = arrowDashes()

    @Test
    fun theArrowRunsUpTheLeftSideFromBelow8OClockToAbove9OClock() {
        assertEquals(125f, dashes.first().startAngle)
        val last = dashes.last()
        assertEquals(195f, last.startAngle + last.sweepAngle, 0.001f)
        // Never at the top (270°), the right (0°) or the bottom (90°), where the trend arrow sits
        assertTrue(dashes.all { it.startAngle > 90f && it.startAngle + it.sweepAngle < 270f })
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
}
