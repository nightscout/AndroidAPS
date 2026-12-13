package app.aaps.core.data.format

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The rounding of [roundHalfUpAsText] on every target. `RoundHalfUpAsTextTest` compares it with
 * `String.format`, but only on the JVM. These fixed answers, taken from that original, also run on
 * iOS, where a double is turned into text by Kotlin/Native and not by the JVM.
 */
class RoundHalfUpAsTextCommonTest {

    @Test
    fun roundingTheShortestText() {
        assertEquals(1.01, roundHalfUpAsText(1.005, 2))
        assertEquals(0.2, roundHalfUpAsText(0.15, 1))
        assertEquals(2.68, roundHalfUpAsText(2.675, 2))
        assertEquals(10.0, roundHalfUpAsText(9.995, 2))
        assertEquals(0.001, roundHalfUpAsText(0.0005, 3))
        assertEquals(0.0, roundHalfUpAsText(0.00049, 3))
        assertEquals(1.0, roundHalfUpAsText(0.6, 0))
        assertEquals(16.951, roundHalfUpAsText(16.951, 3))
        // An odd multiple of 0.0125 is stored a little below its text: 0.0375 shows as 0.038
        assertEquals(0.038, roundHalfUpAsText(0.0375, 3))
    }
}
