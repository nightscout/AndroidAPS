package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SibionicsNoiseTest {

    private val base = 1_700_000_000_000L
    private val minute = 60_000L

    @Test
    fun aFlatSignalStaysAtTheCleanLevel() {
        val estimator = SibionicsNoiseEstimator()
        var estimate: SibionicsNoiseEstimator.Estimate? = null
        repeat(10) { i -> estimate = estimator.observe(base + i * minute, 180f) }

        assertEquals(1, estimate!!.level)
        assertTrue(estimate!!.sigmaMgdl <= 0.5f)
    }

    @Test
    fun aNoisySignalRaisesTheLevel() {
        val estimator = SibionicsNoiseEstimator()
        // Deterministic pseudo-noise around a constant signal; white noise of this amplitude maps
        // to the "light" band.
        val noise = intArrayOf(10, -8, -10, 6, 10, -4, 8, -10, 4, 9, -9, 2)
        var estimate: SibionicsNoiseEstimator.Estimate? = null
        repeat(noise.size) { i -> estimate = estimator.observe(base + i * minute, 186f + noise[i]) }

        assertTrue("sigma=${estimate!!.sigmaMgdl}", estimate!!.sigmaMgdl > 3f)
        assertTrue("level=${estimate!!.level}", estimate!!.level >= 2)
    }

    @Test
    fun theWindowNeedsEightContiguousSamples() {
        val estimator = SibionicsNoiseEstimator()
        repeat(7) { i -> assertNull(estimator.observe(base + i * minute, 180f)) }
        assertTrue(estimator.observe(base + 7 * minute, 180f) != null)
    }

    @Test
    fun aGapRestartsTheWindow() {
        val estimator = SibionicsNoiseEstimator()
        repeat(8) { i -> estimator.observe(base + i * minute, 180f) }

        assertNull(estimator.observe(base + 8 * minute + 5 * minute, 180f))
    }

    @Test
    fun aBacklogPageRestartsTheWindow() {
        val estimator = SibionicsNoiseEstimator()
        repeat(8) { i -> estimator.observe(base + i * minute, 180f) }

        assertNull(estimator.observe(base - minute, 180f))
    }

    @Test
    fun levelBandsMatchTheDexcomStyleCodes() {
        assertEquals(1, SibionicsNoiseEstimator.levelForSigma(4.9f))
        assertEquals(2, SibionicsNoiseEstimator.levelForSigma(5f))
        assertEquals(2, SibionicsNoiseEstimator.levelForSigma(9.9f))
        assertEquals(3, SibionicsNoiseEstimator.levelForSigma(10f))
        assertEquals(3, SibionicsNoiseEstimator.levelForSigma(19.9f))
        assertEquals(4, SibionicsNoiseEstimator.levelForSigma(20f))
    }
}
