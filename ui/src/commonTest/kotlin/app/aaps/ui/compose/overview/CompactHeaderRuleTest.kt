package app.aaps.ui.compose.overview

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The arithmetic of [isCompactHeader]: the chips beside BG get the header width less the circle and the
 * paddings, and the header goes compact when that is less than the IOB and COB chips need. Where the
 * switch lands against the real chips at every font is pinned by CompactHeaderFitTest.
 */
class CompactHeaderRuleTest {

    private val bg = 126.dp

    @Test
    fun theChipsGetTheWidthLessTheCircleAndThePaddings() {
        // 360 - 126 - 24 = 210 dp for the chips
        assertFalse(isCompactHeader(360.dp, bg, chipsWidth = 210.dp))
        assertTrue(isCompactHeader(360.dp, bg, chipsWidth = 211.dp))
    }

    @Test
    fun aWindowLikeTheWsaOneIsCompactWhenTheChipsNeedMoreThanItLeaves() {
        // 316 dp leaves the chips 166 dp
        assertTrue(isCompactHeader(316.dp, bg, chipsWidth = 180.dp))
    }

    @Test
    fun aWiderHeaderIsNeverCompactWhenANarrowerOneIsNot() {
        for (chipsWidth in listOf(150.dp, 200.dp, 280.dp)) {
            var wasCompact = true
            for (width in 300..900 step 10) {
                val compact = isCompactHeader(width.dp, bg, chipsWidth)
                assertTrue(wasCompact || !compact, "$width dp for $chipsWidth")
                wasCompact = compact
            }
        }
    }

    @Test
    fun aBiggerCircleLeavesTheChipsLess() {
        // A tablet circle is 1.5 times bigger
        assertFalse(isCompactHeader(500.dp, bg, chipsWidth = 300.dp))
        assertTrue(isCompactHeader(500.dp, bg * 1.5f, chipsWidth = 300.dp))
    }
}
