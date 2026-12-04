package app.aaps.ui.compose.overview

import app.aaps.core.data.model.TrendArrow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where the trend sits on the BG ring and when it is fast, see [toArcIndicator]. */
class ArcIndicatorTest {

    @Test
    fun doubleAndTripleAreFastAtThePlaceOfSingle() {
        for ((single, fast) in listOf(
            TrendArrow.SINGLE_UP to TrendArrow.DOUBLE_UP,
            TrendArrow.SINGLE_UP to TrendArrow.TRIPLE_UP,
            TrendArrow.SINGLE_DOWN to TrendArrow.DOUBLE_DOWN,
            TrendArrow.SINGLE_DOWN to TrendArrow.TRIPLE_DOWN
        )) {
            assertEquals(single.toArcIndicator()!!.centerAngle, fast.toArcIndicator()!!.centerAngle, "$fast")
            assertFalse(single.toArcIndicator()!!.fast, "$single")
            assertTrue(fast.toArcIndicator()!!.fast, "$fast")
        }
    }

    @Test
    fun theOtherTrendsAreNotFast() {
        for (trend in listOf(TrendArrow.FORTY_FIVE_UP, TrendArrow.FLAT, TrendArrow.FORTY_FIVE_DOWN)) {
            assertFalse(trend.toArcIndicator()!!.fast, "$trend")
        }
    }

    @Test
    fun noTrendIsNotDrawn() {
        assertNull(TrendArrow.NONE.toArcIndicator())
    }
}
