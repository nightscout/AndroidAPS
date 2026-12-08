package app.aaps.ui.compose.overview

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The arithmetic of [chipsFitBesideBg] and [tempTargetFit]: the chips go beside BG, under IOB and COB side by
 * side, when both fit the width BG leaves; there they always take two lines in the same order, and a long temp
 * target first drops its time left, then is shortened, but never moves. Where the chips are measured against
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

    @Test
    fun usuallyTheTempTargetKeepsItsTimeBesideTheSensitivity() {
        assertEquals(TempTargetFit.WHOLE, tempTargetFit(width = 214, space = 4, whole = 110, withoutTime = 70, sensitivity = 100))
        // Exactly full
        assertEquals(TempTargetFit.WHOLE, tempTargetFit(width = 214, space = 4, whole = 110, withoutTime = 70, sensitivity = 100))
        assertEquals(TempTargetFit.WHOLE, tempTargetFit(width = 210, space = 4, whole = 110, withoutTime = 70, sensitivity = 96))
    }

    @Test
    fun withNoTempTargetThereIsNothingToFit() {
        assertEquals(TempTargetFit.WHOLE, tempTargetFit(width = 214, space = 4, whole = null, withoutTime = null, sensitivity = 140))
    }

    @Test
    fun aTightLineFirstTakesTheTimeLeftAway() {
        assertEquals(TempTargetFit.WITHOUT_TIME, tempTargetFit(width = 214, space = 4, whole = 110, withoutTime = 70, sensitivity = 140))
    }

    @Test
    fun whenEvenTheTargetAloneHasNoRoomItIsShortened() {
        assertEquals(TempTargetFit.SHORTENED, tempTargetFit(width = 214, space = 4, whole = 110, withoutTime = 90, sensitivity = 140))
    }

    @Test
    fun withoutTheSensitivityTheTempTargetHasTheWholeLine() {
        assertEquals(TempTargetFit.WHOLE, tempTargetFit(width = 214, space = 4, whole = 210, withoutTime = 90, sensitivity = null))
    }
}
