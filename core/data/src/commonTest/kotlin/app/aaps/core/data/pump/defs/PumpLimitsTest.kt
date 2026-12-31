package app.aaps.core.data.pump.defs

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PumpLimitsTest {

    private val steps = DoseSteps(0.5, listOf(DoseStep(0.0, 1.0, 0.01), DoseStep(1.0, 10.0, 0.05), DoseStep(10.0, null, 0.1)))

    @Test
    fun theStepChangesAtTheBorderOfItsRange() {
        assertEquals(0.01, steps.stepAt(0.0))
        assertEquals(0.01, steps.stepAt(0.99))
        assertEquals(0.05, steps.stepAt(1.0))
        assertEquals(0.1, steps.stepAt(10.0))
        assertEquals(0.1, steps.stepAt(500.0))
    }

    @Test
    fun anAmountOutsideAllRangesTakesTheLastStep() {
        val upTo40 = DoseSteps(0.01, listOf(DoseStep(0.0, 15.0, 0.1), DoseStep(15.0, 40.0, 0.5)))

        assertEquals(0.5, upTo40.stepAt(40.0))
        assertEquals(0.5, upTo40.stepAt(-1.0))
    }

    @Test
    fun aPumpWithOneStepHasNoStepByAmount() {
        assertNull(DoseSteps(0.05).stepByAmount(3.0))
        assertEquals(0.05, DoseSteps(0.05).stepAt(3.0))
    }

    /** A master sends the limits to its clients. */
    @Test
    fun theLimitsOfEveryPumpSurviveJson() {
        for (type in PumpType.entries) {
            val text = Json.encodeToString(PumpLimits.serializer(), type.limits)
            assertEquals(type.limits, Json.decodeFromString(PumpLimits.serializer(), text), type.name)
        }
    }
}
