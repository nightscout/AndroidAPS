package app.aaps.plugins.source.sibionics

import app.aaps.core.data.model.TrendArrow
import org.junit.Assert.assertEquals
import org.junit.Test

class SibionicsTrendTest {

    @Test
    fun rateThresholdsMatchTheAapsTrendCalculator() {
        assertEquals(TrendArrow.DOUBLE_DOWN, SibionicsTrend.arrowForRate(-3.6f))
        assertEquals(TrendArrow.SINGLE_DOWN, SibionicsTrend.arrowForRate(-2.5f))
        assertEquals(TrendArrow.FORTY_FIVE_DOWN, SibionicsTrend.arrowForRate(-1.5f))
        assertEquals(TrendArrow.FLAT, SibionicsTrend.arrowForRate(0f))
        assertEquals(TrendArrow.FORTY_FIVE_UP, SibionicsTrend.arrowForRate(1.5f))
        assertEquals(TrendArrow.SINGLE_UP, SibionicsTrend.arrowForRate(2.5f))
        assertEquals(TrendArrow.DOUBLE_UP, SibionicsTrend.arrowForRate(3.6f))
        assertEquals(TrendArrow.NONE, SibionicsTrend.arrowForRate(41f))
        assertEquals(TrendArrow.NONE, SibionicsTrend.arrowForRate(Float.NaN))
    }

    @Test
    fun deviceTrendMapsToTheSameArrows() {
        assertEquals(TrendArrow.NONE, SibionicsTrend.arrowForDeviceTrend(SibionicsProtocol.Trend.NOT_DETERMINED))
        assertEquals(TrendArrow.DOUBLE_UP, SibionicsTrend.arrowForDeviceTrend(SibionicsProtocol.Trend.RISING_RAPIDLY))
        assertEquals(TrendArrow.SINGLE_UP, SibionicsTrend.arrowForDeviceTrend(SibionicsProtocol.Trend.RISING))
        assertEquals(TrendArrow.FORTY_FIVE_UP, SibionicsTrend.arrowForDeviceTrend(SibionicsProtocol.Trend.RISING_SLOWLY))
        assertEquals(TrendArrow.FLAT, SibionicsTrend.arrowForDeviceTrend(SibionicsProtocol.Trend.STABLE))
        assertEquals(TrendArrow.FORTY_FIVE_DOWN, SibionicsTrend.arrowForDeviceTrend(SibionicsProtocol.Trend.FALLING_SLOWLY))
        assertEquals(TrendArrow.SINGLE_DOWN, SibionicsTrend.arrowForDeviceTrend(SibionicsProtocol.Trend.FALLING))
        assertEquals(TrendArrow.DOUBLE_DOWN, SibionicsTrend.arrowForDeviceTrend(SibionicsProtocol.Trend.FALLING_RAPIDLY))
    }
}
