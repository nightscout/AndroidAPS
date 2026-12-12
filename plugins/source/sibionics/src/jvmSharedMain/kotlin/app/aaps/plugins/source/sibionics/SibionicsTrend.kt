package app.aaps.plugins.source.sibionics

import app.aaps.core.data.model.TrendArrow

/**
 * Trend arrows for the emitted readings.
 *
 * AAPS 4.0 recalculates the overview arrow from bucketed data, but every exporter (Nightscout,
 * xDrip, Garmin, Tizen, the watch protocol) ships `GV.trendArrow`, so a source has to fill it.
 * The rate thresholds are the ones `TrendCalculatorImpl` uses, which keeps the stored arrow
 * identical to the one the UI derives from the same series.
 */
internal object SibionicsTrend {

    /** A rate across a longer silence is not a trend; let the next pair of readings establish one. */
    const val MAX_RATE_GAP_MS = 5L * 60_000L

    /** Rate in mg/dL per minute, or NaN when the pair is unusable or too far apart. */
    fun rateMgdlPerMin(
        previousTimeMs: Long,
        previousMgdl: Float,
        timeMs: Long,
        mgdl: Float,
        maxGapMs: Long = MAX_RATE_GAP_MS,
    ): Float {
        if (previousTimeMs <= 0L || timeMs <= previousTimeMs) return Float.NaN
        if (!previousMgdl.isFinite() || !mgdl.isFinite()) return Float.NaN
        if (timeMs - previousTimeMs > maxGapMs) return Float.NaN
        return (mgdl - previousMgdl) / ((timeMs - previousTimeMs) / 60_000f)
    }

    /** Arrow from the measured rate of change, in mg/dL per minute. */
    fun arrowForRate(rateMgdlPerMin: Float): TrendArrow = when {
        !rateMgdlPerMin.isFinite() -> TrendArrow.NONE
        rateMgdlPerMin <= -3.5f -> TrendArrow.DOUBLE_DOWN
        rateMgdlPerMin <= -2f -> TrendArrow.SINGLE_DOWN
        rateMgdlPerMin <= -1f -> TrendArrow.FORTY_FIVE_DOWN
        rateMgdlPerMin <= 1f -> TrendArrow.FLAT
        rateMgdlPerMin <= 2f -> TrendArrow.FORTY_FIVE_UP
        rateMgdlPerMin <= 3.5f -> TrendArrow.SINGLE_UP
        rateMgdlPerMin <= 40f -> TrendArrow.DOUBLE_UP
        else -> TrendArrow.NONE
    }

    /**
     * Arrow the transmitter puts in the V120 trend flags. Used only when the rate cannot be
     * computed yet (first sample of a link); the reference never trusts it over the measured rate.
     */
    fun arrowForDeviceTrend(trend: SibionicsProtocol.Trend): TrendArrow = when (trend) {
        SibionicsProtocol.Trend.NOT_DETERMINED -> TrendArrow.NONE
        SibionicsProtocol.Trend.RISING_RAPIDLY -> TrendArrow.DOUBLE_UP
        SibionicsProtocol.Trend.RISING -> TrendArrow.SINGLE_UP
        SibionicsProtocol.Trend.RISING_SLOWLY -> TrendArrow.FORTY_FIVE_UP
        SibionicsProtocol.Trend.STABLE -> TrendArrow.FLAT
        SibionicsProtocol.Trend.FALLING_SLOWLY -> TrendArrow.FORTY_FIVE_DOWN
        SibionicsProtocol.Trend.FALLING -> TrendArrow.SINGLE_DOWN
        SibionicsProtocol.Trend.FALLING_RAPIDLY -> TrendArrow.DOUBLE_DOWN
    }
}
