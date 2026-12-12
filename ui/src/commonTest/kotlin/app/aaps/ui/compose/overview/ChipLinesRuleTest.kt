package app.aaps.ui.compose.overview

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The arithmetic of [chipsFitBesideBg]: the chips go beside BG, under IOB and COB side by side, when both fit the
 * width BG leaves; else they go in a row under BG, with their whole text. Where the chips are measured against
 * the real ones is pinned by ChipLinesTest.
 */
class ChipLinesRuleTest {

    @Test
    fun theChipsGoBesideBgWhenTheValuesAndTheChipsBothFit() {
        // A 360 dp phone leaves 214 dp beside BG
        assertTrue(chipsFitBesideBg(beside = 214.dp, valuesSideBySide = 160.dp, chipLines = 214.dp))
        assertTrue(chipsFitBesideBg(beside = 214.dp, valuesSideBySide = 214.dp, chipLines = 180.dp))
    }

    @Test
    fun notWhenEitherIsTooWide() {
        assertFalse(chipsFitBesideBg(beside = 214.dp, valuesSideBySide = 160.dp, chipLines = 215.dp))
        assertFalse(chipsFitBesideBg(beside = 214.dp, valuesSideBySide = 215.dp, chipLines = 180.dp))
    }
}
