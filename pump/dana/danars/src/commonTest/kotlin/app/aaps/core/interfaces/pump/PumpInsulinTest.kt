package app.aaps.core.interfaces.pump

import kotlin.test.Test
import kotlin.test.assertEquals

class PumpInsulinTest {

    @Test
    fun testConversion() {
        assertEquals(5.0, PumpInsulin(1.0).iU(5.0))
        assertEquals(0.5, PumpInsulin(1.0).iU(0.5))
    }
}