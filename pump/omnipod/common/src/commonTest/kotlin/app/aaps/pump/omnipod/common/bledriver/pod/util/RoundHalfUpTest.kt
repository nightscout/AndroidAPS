package app.aaps.pump.omnipod.common.bledriver.pod.util

import kotlin.test.Test
import kotlin.test.assertEquals

class RoundHalfUpTest {

    @Test
    fun aHalfGoesUp() {
        assertEquals(1L, roundHalfUp(0.5))
        assertEquals(3L, roundHalfUp(2.5))
        assertEquals(-2L, roundHalfUp(-2.5))
        assertEquals(-3L, roundHalfUp(-2.500000000000001))
        assertEquals(20L, roundHalfUp(1.0 * 20))
        assertEquals(1L, roundHalfUp(0.05 * 20))
    }

    @Test
    fun theLargestDoubleBelowAHalfGoesDown() {
        // floor(x + 0.5), as roundToLong on iOS, gives 1 here
        assertEquals(0L, roundHalfUp(0.49999999999999994))
        assertEquals(0L, roundHalfUp(-0.5))
    }

    @Test
    fun noNumberGivesZeroAndTheEndsOfLong() {
        assertEquals(0L, roundHalfUp(Double.NaN))
        assertEquals(Long.MAX_VALUE, roundHalfUp(Double.POSITIVE_INFINITY))
        assertEquals(Long.MIN_VALUE, roundHalfUp(Double.NEGATIVE_INFINITY))
        assertEquals(Long.MAX_VALUE, roundHalfUp(1.0e19))
        assertEquals(Long.MIN_VALUE, roundHalfUp(-1.0e19))
        assertEquals(4_503_599_627_370_497L, roundHalfUp(4_503_599_627_370_497.0))
    }
}
