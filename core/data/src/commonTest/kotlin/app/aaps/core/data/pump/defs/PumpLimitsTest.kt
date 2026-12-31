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
    fun theLimitsSurviveJson() {
        val percent = GenericPump.limits
        val absolute = percent.copy(
            bolus = steps,
            tempBasal = TempBasalLimits.Absolute(step = 0.05, max = 35.0, durationStep = 30, maxDuration = 24 * 60, takes15Minutes = false, takes30Minutes = true),
            basal = percent.basal.copy(steps = steps, max = 5.0)
        )
        val without = percent.copy(extendedBolus = null, tempBasal = null)

        for (limits in listOf(percent, absolute, without)) {
            val text = Json.encodeToString(PumpLimits.serializer(), limits)
            assertEquals(limits, Json.decodeFromString(PumpLimits.serializer(), text))
        }
    }
}
