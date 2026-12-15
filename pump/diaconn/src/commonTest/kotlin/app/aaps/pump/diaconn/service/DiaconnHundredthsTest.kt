package app.aaps.pump.diaconn.service

import kotlin.test.Test
import kotlin.test.assertEquals

/** The amounts sent to the pump, in hundredths of a unit. */
class DiaconnHundredthsTest {

    // 0.29 * 100 is 28.99999...: a cut sent a bolus of 0.29 U as 0.28 U, and a rate of 1.15 U/h as 1.14 U/h.
    @Test
    fun anAmountIsRoundedNotCut() {
        assertEquals(29, DiaconnG8Service.hundredths(0.29))
        assertEquals(115, DiaconnG8Service.hundredths(1.15))
        assertEquals(57, DiaconnG8Service.hundredths(0.57))
    }

    @Test
    fun aWholeAmountStaysTheSame() {
        assertEquals(0, DiaconnG8Service.hundredths(0.0))
        assertEquals(500, DiaconnG8Service.hundredths(5.0))
    }
}
