package app.aaps.core.data.model

import app.aaps.core.data.configuration.Constants
import kotlin.test.Test
import kotlin.test.assertEquals

class GlucoseRangeTest {

    private val delta = 0.001

    @Test
    fun `zero is off in both units`() {
        assertEquals(0.0, GlucoseRange.toMgdl(0.0))
        assertEquals(0.0, GlucoseRange.toUnits(0.0, GlucoseUnit.MGDL))
        assertEquals(0.0, GlucoseRange.toUnits(0.0, GlucoseUnit.MMOL))
        assertEquals(0.0, GlucoseRange.fromUnits(0.0, GlucoseUnit.MGDL))
        assertEquals(0.0, GlucoseRange.fromUnits(0.0, GlucoseUnit.MMOL))
        // A range cannot be negative: it is stored as off.
        assertEquals(0.0, GlucoseRange.fromUnits(-1.0, GlucoseUnit.MGDL))
        assertEquals(0.0, GlucoseRange.fromUnits(-1.0, GlucoseUnit.MMOL))
    }

    @Test
    fun `a stored value below 10 is mmol and from 10 up is mgdl`() {
        // The rule every released AAPS and determine-basal.js use, so it must not change.
        assertEquals(3.0 * Constants.MMOLL_TO_MGDL, GlucoseRange.toMgdl(3.0), delta)
        assertEquals(9.9 * Constants.MMOLL_TO_MGDL, GlucoseRange.toMgdl(9.9), delta)
        assertEquals(10.0, GlucoseRange.toMgdl(10.0), delta)
        assertEquals(45.0, GlucoseRange.toMgdl(45.0), delta)
    }

    @Test
    fun `a range below 36 mgdl is not taken for mmol`() {
        // The detection for glucose values would read 30 as mmol/L, 540 mg/dL.
        assertEquals(30.0, GlucoseRange.toMgdl(30.0), delta)
        assertEquals(30.0, GlucoseRange.toUnits(30.0, GlucoseUnit.MGDL), delta)
    }

    @Test
    fun `a stored value is shown in the unit of the profile`() {
        assertEquals(54.047, GlucoseRange.toUnits(3.0, GlucoseUnit.MGDL), delta)
        assertEquals(3.0, GlucoseRange.toUnits(3.0, GlucoseUnit.MMOL), delta)
        assertEquals(45.0, GlucoseRange.toUnits(45.0, GlucoseUnit.MGDL), delta)
        assertEquals(2.498, GlucoseRange.toUnits(45.0, GlucoseUnit.MMOL), delta)
    }

    @Test
    fun `mmol below 10 and mgdl from 10 up are stored as they are`() {
        assertEquals(3.0, GlucoseRange.fromUnits(3.0, GlucoseUnit.MMOL))
        assertEquals(5.5, GlucoseRange.fromUnits(5.5, GlucoseUnit.MMOL))
        assertEquals(10.0, GlucoseRange.fromUnits(10.0, GlucoseUnit.MGDL))
        assertEquals(100.0, GlucoseRange.fromUnits(100.0, GlucoseUnit.MGDL))
    }

    @Test
    fun `a value whose size would say the other unit is stored in that unit`() {
        // 12 mmol/L stored as 12 would be read as 12 mg/dL.
        assertEquals(12.0 * Constants.MMOLL_TO_MGDL, GlucoseRange.fromUnits(12.0, GlucoseUnit.MMOL), delta)
        // 5 mg/dL stored as 5 would be read as 5 mmol/L.
        assertEquals(5.0 * Constants.MGDL_TO_MMOLL, GlucoseRange.fromUnits(5.0, GlucoseUnit.MGDL), delta)
    }

    @Test
    fun `what is stored reads back as what the user chose`() {
        for (units in GlucoseUnit.entries) {
            val values = if (units == GlucoseUnit.MGDL) listOf(1.0, 5.0, 9.0, 10.0, 30.0, 54.0, 100.0, 180.0) else listOf(0.1, 1.5, 3.0, 5.5, 9.9, 10.0, 12.0)
            for (value in values) {
                val stored = GlucoseRange.fromUnits(value, units)
                assertEquals(value, GlucoseRange.toUnits(stored, units), delta, "$value in $units")
            }
        }
    }
}
