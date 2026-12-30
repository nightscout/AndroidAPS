package app.aaps.pump.omnipod.common.bledriver.pod.util

import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test
import kotlin.random.Random

/** [roundHalfUp] against Java's `Math.round`, which the bolus command used before the move to shared code. */
class RoundHalfUpParityTest {

    private fun check(value: Double) =
        assertWithMessage("value $value").that(roundHalfUp(value)).isEqualTo(Math.round(value))

    @Test
    fun theSameAsMathRound() {
        // every bolus and every tenth of a pulse of the bolus command up to 30 U
        for (hundredths in 0..3000) {
            val units = hundredths / 100.0
            check(units * 20)
            check(units * 200)
        }
        // the doubles next to each half up to 100
        for (n in -100..100) {
            val half = n + 0.5
            check(half)
            check(Math.nextUp(half))
            check(Math.nextDown(half))
        }
        val random = Random(5784)
        repeat(100_000) { check((random.nextDouble() - 0.5) * 2.0e6) }
        listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1.0e19, -1.0e19, 0.49999999999999994, -0.0)
            .forEach { check(it) }
    }
}
