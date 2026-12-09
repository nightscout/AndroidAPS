package app.aaps.ui.compose.overview

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The arithmetic of [isCompactHeader] and [gapPositions]: BG and the IOB and COB values share the row
 * with the three gaps that are seen - window edge to arrow, circle to values, values to edge. The two
 * around the values are equal, the one left of BG is half of them, and the values go under BG when the
 * gaps around them would be less than [HEADER_MIN_GAP]. Where the switch lands against the real values at
 * every font is pinned by CompactHeaderFitTest.
 */
class CompactHeaderRuleTest {

    /** BG of the normal 126 dp circle with its ring */
    private val bg = runningModeRingSize(126.dp).width

    /** Where nothing is drawn in that width: left of the arrow and right of the circle */
    private val insets = runningModeRingVisibleStart(126.dp) + runningModeRingVisibleEnd(126.dp)

    @Test
    fun bgIs142DpWideOf126AreSeen() {
        // 8 dp on each side for the trend's point: the running-mode arrow is in the BG ring, SMB inside the square
        assertEquals(142f, bg.value, 0.01f)
        // The circle starts 8 dp in and ends 8 dp before the right
        assertEquals(8f, runningModeRingVisibleStart(126.dp).value, 0.01f)
        assertEquals(8f, runningModeRingVisibleEnd(126.dp).value, 0.01f)
    }

    @Test
    fun theValuesGetWhatIsLeftAfterBgAndTheGaps() {
        // 360 - 142 + 16 - (4 + 8 + 8) = 214 dp for the values
        assertFalse(isCompactHeader(360.dp, bg, insets, valuesWidth = 214.dp))
        assertTrue(isCompactHeader(360.dp, bg, insets, valuesWidth = 215.dp))
    }

    @Test
    fun aWiderHeaderIsNeverCompactWhenANarrowerOneIsNot() {
        for (valuesWidth in listOf(100.dp, 150.dp, 250.dp)) {
            var wasCompact = true
            for (width in 300..900 step 10) {
                val compact = isCompactHeader(width.dp, bg, insets, valuesWidth)
                assertTrue(wasCompact || !compact, "$width dp for $valuesWidth")
                wasCompact = compact
            }
        }
    }

    @Test
    fun aBiggerCircleLeavesTheValuesLess() {
        // A tablet circle is 1.5 times bigger
        assertFalse(isCompactHeader(500.dp, bg, insets, valuesWidth = 300.dp))
        assertTrue(isCompactHeader(500.dp, bg * 1.5f, insets * 1.5f, valuesWidth = 300.dp))
    }

    @Test
    fun theGapsAroundTheValuesAreEqualAndTheOneLeftOfBgIsHalf() {
        // A 360 px row, BG 153 px of which the arrow starts 4 in and the circle ends 8 before its right, values 119 px:
        // 360 - 153 + 12 - 119 = 100 px seen as free, 2.5 gaps of 40
        val (bgX, valuesX) = gapPositions(total = 360, bgWidth = 153, valuesWidth = 119, bgStart = 4, bgEnd = 8)
        val edgeToArrow = bgX + 4
        val circleToValues = valuesX - (bgX + 153 - 8)
        val valuesToEdge = 360 - (valuesX + 119)
        assertEquals(20, edgeToArrow)
        assertEquals(40, circleToValues)
        assertEquals(40, valuesToEdge)
    }

    @Test
    fun atTheSwitchTheGapsAreAtTheirLeast() {
        // 153 - 12 + (4 + 8 + 8) + 199 = 360: exactly the width where the values still stay beside BG
        val (bgX, valuesX) = gapPositions(total = 360, bgWidth = 153, valuesWidth = 199, bgStart = 4, bgEnd = 8)
        // The arrow 4 px from the edge, the values 8 px from the circle and 8 px from the other edge
        assertEquals(0, bgX)
        assertEquals(153 - 8 + 8, valuesX)
        assertEquals(8, 360 - (valuesX + 199))
    }
}
