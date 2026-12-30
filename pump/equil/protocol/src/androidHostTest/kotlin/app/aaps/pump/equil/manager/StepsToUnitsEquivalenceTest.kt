package app.aaps.pump.equil.manager

import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * [Utils.stepsToUnits] against the code it replaced in `CmdBasalGet` and `CmdBasalSet.deliveredRate`:
 * `BigDecimal("0.00625").multiply(BigDecimal(steps)).toDouble()`.
 */
class StepsToUnitsEquivalenceTest {

    private val step = BigDecimal("0.00625")

    /** The basal table gives two 16-bit half hours per hour, so an hour has at most 2 * 65535 steps. */
    @Test
    fun `every step count of an hour gives what BigDecimal gave`() {
        for (steps in 0..2 * 65535) {
            val expected = step.multiply(BigDecimal(steps)).toDouble()
            assertWithMessage("$steps steps").that(Utils.stepsToUnits(steps)).isEqualTo(expected)
        }
    }

    @Test
    fun `large and negative counts give what BigDecimal gave`() {
        for (steps in listOf(-1, -160, Int.MIN_VALUE, Int.MAX_VALUE, 16_777_216, 1_000_000_007)) {
            val expected = step.multiply(BigDecimal(steps)).toDouble()
            assertWithMessage("$steps steps").that(Utils.stepsToUnits(steps)).isEqualTo(expected)
        }
    }
}
