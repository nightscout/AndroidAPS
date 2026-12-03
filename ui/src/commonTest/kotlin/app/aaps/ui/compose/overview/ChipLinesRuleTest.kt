package app.aaps.ui.compose.overview

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The arithmetic of [chipsFitBesideBg] and [chipLinesArrangement]: the chips go beside BG, under IOB and
 * COB side by side, when both fit the width BG leaves; there they always take two lines, and a long temp
 * target moves the temp basal down or is shortened, but never makes a third line. Where the chips are
 * measured against the real ones is pinned by ChipLinesTest.
 */
class ChipLinesRuleTest {

    @Test
    fun theChipsGoBesideBgWhenTheValuesAndTheChipsBothFit() {
        // A 360 dp phone leaves 199 dp beside BG
        assertTrue(chipsFitBesideBg(beside = 199.dp, valuesSideBySide = 160.dp, chipLines = 199.dp))
        assertTrue(chipsFitBesideBg(beside = 199.dp, valuesSideBySide = 199.dp, chipLines = 180.dp))
    }

    @Test
    fun notWhenEitherIsTooWide() {
        assertFalse(chipsFitBesideBg(beside = 199.dp, valuesSideBySide = 160.dp, chipLines = 200.dp))
        assertFalse(chipsFitBesideBg(beside = 199.dp, valuesSideBySide = 200.dp, chipLines = 180.dp))
    }

    @Test
    fun usuallyTheTempTargetAndTheTempBasalShareTheFirstLine() {
        assertEquals(ChipLinesArrangement.TOGETHER, chipLinesArrangement(width = 200, space = 4, first = 110, second = 80, third = 100))
        // Exactly full
        assertEquals(ChipLinesArrangement.TOGETHER, chipLinesArrangement(width = 194, space = 4, first = 110, second = 80, third = 100))
    }

    @Test
    fun withNoTempTargetTheTempBasalStaysInTheFirstLine() {
        assertEquals(ChipLinesArrangement.TOGETHER, chipLinesArrangement(width = 200, space = 4, first = null, second = 80, third = 100))
    }

    @Test
    fun aLongTempTargetSendsTheTempBasalDownBesideTheSensitivity() {
        assertEquals(ChipLinesArrangement.SECOND_DOWN, chipLinesArrangement(width = 200, space = 4, first = 150, second = 80, third = 100))
        // No sensitivity: the second line has the whole width
        assertEquals(ChipLinesArrangement.SECOND_DOWN, chipLinesArrangement(width = 200, space = 4, first = 150, second = 80, third = null))
    }

    @Test
    fun whenTheSecondLineIsFullTooTheTempTargetIsShortened() {
        assertEquals(ChipLinesArrangement.FIRST_SHORTENED, chipLinesArrangement(width = 200, space = 4, first = 150, second = 80, third = 140))
    }
}
