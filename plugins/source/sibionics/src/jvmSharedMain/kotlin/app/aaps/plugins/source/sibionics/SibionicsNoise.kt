package app.aaps.plugins.source.sibionics

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Noise estimate for a source that does not report one.
 *
 * xDrip fills `GV.noise` from the transmitter's own noise code; the driver carries the raw sigma
 * sigma; a native driver has neither. This estimates sigma from the raw sensor signal with the
 * robust third difference: the third difference cancels a locally quadratic trace, so what is left
 * is measurement noise rather than the glucose excursion (the same method the noise-adaptive
 * smoothing candidate uses). Level bands are the Dexcom-style 1..4 the automation trigger and the
 * NS clients already understand.
 */
internal class SibionicsNoiseEstimator {

    data class Estimate(val sigmaMgdl: Float, val level: Int)

    private val times = ArrayDeque<Long>(WINDOW_SAMPLES)
    private val values = ArrayDeque<Float>(WINDOW_SAMPLES)

    fun reset() {
        times.clear()
        values.clear()
    }

    /**
     * Feeds one raw sample in mg/dL and returns the current estimate, or null until the window
     * holds enough contiguous points. A gap, an out-of-order page or a non-finite value restarts
     * the window: noise estimated across a session break or a backlog jump is not noise.
     */
    fun observe(eventMs: Long, rawMgdl: Float): Estimate? {
        if (!rawMgdl.isFinite() || rawMgdl <= 0f) {
            reset()
            return null
        }
        if (times.isNotEmpty() && (eventMs <= times.last() || eventMs - times.last() > GAP_MS)) reset()
        times.addLast(eventMs)
        values.addLast(rawMgdl)
        while (values.size > WINDOW_SAMPLES) {
            times.removeFirst()
            values.removeFirst()
        }
        if (values.size < MIN_SAMPLES) return null
        val window = values.toList()
        val d3 = DoubleArray(window.size - 3) { i ->
            (window[i] - 3.0 * window[i + 1] + 3.0 * window[i + 2] - window[i + 3]).toDouble()
        }
        val center = median(d3.toList())
        val mad = median(d3.map { abs(it - center) })
        val sigma = (1.4826 * mad / sqrt(20.0)).coerceIn(MIN_SIGMA.toDouble(), MAX_SIGMA.toDouble()).toFloat()
        return Estimate(sigmaMgdl = sigma, level = levelForSigma(sigma))
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return Double.NaN
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    companion object {
        const val WINDOW_SAMPLES = 16
        const val MIN_SAMPLES = 8
        const val GAP_MS = 2L * 60_000L
        const val MIN_SIGMA = 0.3f
        const val MAX_SIGMA = 30f

        /** Dexcom-style bands: 1 clean, 2 light, 3 medium, 4 heavy. */
        fun levelForSigma(sigmaMgdl: Float): Int = when {
            sigmaMgdl < 5f -> 1
            sigmaMgdl < 10f -> 2
            sigmaMgdl < 20f -> 3
            else -> 4
        }
    }
}
