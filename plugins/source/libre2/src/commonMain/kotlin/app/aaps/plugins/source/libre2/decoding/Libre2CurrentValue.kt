/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/processing/temporal_current.hpp` of Juggluco,
 * https://github.com/j-kaltes/Juggluco, commit 81f5968. See SOURCE.md in the module for what is changed.
 *
 * Copyright (C) 2021 Jaap Korthals Altes <jaapkorthalsaltes@gmail.com>
 *
 * Juggluco is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 *
 * Juggluco is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with Juggluco. If not, see
 * <https://www.gnu.org/licenses/>.
 */
package app.aaps.plugins.source.libre2.decoding

import kotlin.math.abs

/** How a value is made from the trend: two older minutes and their weights. */
private class TrendLags(val lag1: Int, val lag2: Int, val rate1: Float, val rate2: Float, val rateWeight: Float, val glucose1: Float, val glucose2: Float)

private val TREND_LAGS = listOf(
    TrendLags(15, 6, 0.217f, 1.02f, 91f, 14f, 6f),
    TrendLags(7, 2, 1.054f, 0.169f, 90f, 12f, 4f),
    TrendLags(12, 4, 0.634f, 0.585f, 91f, 13f, 7f)
)

private const val TREND_GLUCOSE_WEIGHT = 91f

// These depend on the minutes since the last quarter hour, 0 to 14.
private val GLUCOSE_FAR = floatArrayOf(-3.24f, -3.37f, -4.01f, -5.83f, -6.44f, -6.08f, -7.38f, -7.47f, -7.64f, -6.9f, -6.52f, -5.67f, -3.82f, -4.63f, -5.73f)
private val GLUCOSE_NEAR = floatArrayOf(16.77f, 17.46f, 18.67f, 20.93f, 22.33f, 22.74f, 24.39f, 25.08f, 25.57f, 25.34f, 25.99f, 25.34f, 24.11f, 25.51f, 27.06f)
private val RATE_FAR = floatArrayOf(-0.324f, -0.337f, -0.401f, -0.583f, -0.644f, -0.608f, -0.738f, -0.747f, -0.764f, -0.69f, -0.652f, -0.567f, -0.382f, -0.463f, -0.573f)
private val RATE_NEAR = floatArrayOf(1.477f, 1.546f, 1.667f, 1.893f, 2.033f, 2.074f, 2.239f, 2.308f, 2.357f, 2.334f, 2.399f, 2.334f, 2.211f, 2.351f, 2.506f)
private val HISTORY_GLUCOSE_WEIGHT = floatArrayOf(92f, 91f, 91f, 90f, 89f, 88f, 88f, 87f, 86f, 85f, 85f, 84f, 83f, 82f, 82f)
private val HISTORY_RATE_WEIGHT = floatArrayOf(92f, 91f, 91f, 90f, 89f, 88f, 88f, 87f, 86f, 86f, 85f, 83f, 83f, 82f, 82f)

private fun possibleRate(rate: Float): Boolean = rate >= -5f && rate <= 5.5f

private fun trendRate(trend: Samples, at: Int, lags: TrendLags): Float =
    (trend.glucose[at] - trend.glucose[at - lags.lag2]) * (lags.rate2 / lags.lag2.toFloat()) +
        (trend.glucose[at] - trend.glucose[at - lags.lag1]) * (lags.rate1 / lags.lag1.toFloat())

private fun historyRate(history: Samples, at: Int, phase: Int): Float =
    (history.glucose[at] - history.glucose[at - 1]) * (RATE_NEAR[phase] / 15f) +
        (history.glucose[at] - history.glucose[at - 2]) * (RATE_FAR[phase] / 30f)

/** Four rates of change, three from the trend and one from the history, and whether they agree. */
internal class CurrentQuality(
    val rate: FloatArray,
    val rateStatus: IntArray,
    val glucoseStatus: Int,
    /** Not 0 when the rates are too far from each other. */
    val rateDisagreement: Int
)

/** [trendAt] and [historyAt] are the places of the newest records. */
internal fun currentQuality(trend: Samples, history: Samples, age: Int, trendAt: Int, historyAt: Int, needsHistory: Boolean): CurrentQuality {
    val rate = FloatArray(4)
    val status = IntArray(4)
    TREND_LAGS.forEachIndexed { m, lags ->
        if (trendAt < lags.lag1) status[m] = NO_VALUE
        else {
            status[m] = trend.status[trendAt] or trend.status[trendAt - lags.lag1] or trend.status[trendAt - lags.lag2]
            if (status[m] == 0) {
                rate[m] = trendRate(trend, trendAt, lags)
                if (!possibleRate(rate[m])) status[m] = NO_VALUE
            }
        }
    }
    if (historyAt < 2 || history.status[historyAt] or history.status[historyAt - 1] or history.status[historyAt - 2] != 0) status[3] = NO_VALUE
    else {
        rate[3] = historyRate(history, historyAt, age % 15)
        if (!possibleRate(rate[3])) status[3] = NO_VALUE
    }
    val good = rate.filterIndexed { i, _ -> status[i] == 0 }
    val spread = if (good.isEmpty()) 0f else good.max() - good.min()
    return CurrentQuality(
        rate = rate,
        rateStatus = status,
        glucoseStatus = (if (good.isEmpty() || spread > 6f) NO_VALUE else 0) or (if (needsHistory) status[3] else 0),
        rateDisagreement = if (spread > 3f) NO_VALUE else 0
    )
}

/** What was given out before, for the smoothing over time. */
internal class PreviousValue(val glucose: Float, val rate: Float, val rateQuality: Int)

internal class CurrentEstimates(
    val projectedGlucose: Float,
    val projectedRate: Float,
    val filteredGlucose: Float,
    val filteredRate: Float,
    val reportedRate: Float
)

/**
 * The value now: a mean of the projections of the trend and the history, smoothed with the [previous] value. [gap] is the
 * number of minutes since that one, and [correction] is added before the smoothing.
 */
internal fun currentEstimates(
    trend: Samples, history: Samples, age: Int, trendAt: Int, historyAt: Int, previous: PreviousValue, gap: Int, correction: Float
): CurrentEstimates {
    val paddedTrend = trend.padded(before = 15, size = TREND_RECORDS + 15)
    val paddedHistory = history.padded(before = 2, size = HISTORY_RECORDS + 2)
    val t = trendAt + 15
    val h = historyAt + 2
    val phase = age % 15
    val quality = currentQuality(trend, history, age, trendAt, historyAt, needsHistory = true)
    var sum = 0f
    var weight = 0f
    var rateSum = 0f
    var rateWeight = 0f

    val fromHistory = projectSamples(paddedHistory, h, h - 2, h - 1, 30, 15, GLUCOSE_FAR[phase], GLUCOSE_NEAR[phase])
    if (fromHistory.status == 0) {
        sum = fromHistory.value * HISTORY_GLUCOSE_WEIGHT[phase]
        weight = HISTORY_GLUCOSE_WEIGHT[phase]
        val rate = historyRate(paddedHistory, h, phase)
        if (possibleRate(rate)) {
            rateSum = rate * HISTORY_RATE_WEIGHT[phase]
            rateWeight = HISTORY_RATE_WEIGHT[phase]
        }
    }
    TREND_LAGS.forEachIndexed { m, lags ->
        val projected = projectSamples(paddedTrend, t, t - lags.lag1, t - lags.lag2, lags.lag1, lags.lag2, lags.glucose1, lags.glucose2)
        if (projected.status == 0) {
            if (quality.rateStatus[m] == 0) {
                sum += projected.value * TREND_GLUCOSE_WEIGHT
                weight += TREND_GLUCOSE_WEIGHT
            }
            val rate = trendRate(paddedTrend, t, lags)
            if (possibleRate(rate)) {
                rateSum += rate * lags.rateWeight
                rateWeight += lags.rateWeight
            }
        }
    }
    if (paddedTrend.status[t] == 0) {
        sum += paddedTrend.glucose[t] * 10f
        weight += 10f
    }

    val glucose = if (weight > 0f) sum / weight + correction else 0f
    val rate = if (rateWeight > 0f) rateSum / rateWeight else 0f
    val filter = filterWeights(gap)
    val smooth = previous.glucose > 0f
    val filteredRate = if (smooth && previous.rateQuality == 0) filter.previous * previous.rate + filter.current * rate else rate
    return CurrentEstimates(
        projectedGlucose = glucose,
        projectedRate = rate,
        filteredGlucose = if (smooth) filter.previous * previous.glucose + filter.current * glucose else glucose,
        filteredRate = filteredRate,
        reportedRate = compressRate(filteredRate)
    )
}

internal class FilterWeights(val current: Float, val previous: Float)

/** The longer the [gap] in minutes, the less the previous value counts. From 16 minutes on it does not count. */
internal fun filterWeights(gap: Int): FilterWeights {
    if (gap == 0) return FilterWeights(0f, 1f)
    if (gap >= 16) return FilterWeights(1f, 0f)
    val previous = ((15 - gap) * (16 - gap) / 2).toFloat()
    val sum = previous + 120f
    return FilterWeights(120f / sum, previous / sum)
}

/** Makes small rates a little smaller. */
internal fun compressRate(rate: Float): Float {
    val size = abs(rate)
    if (size <= 1.25f) return 0.8f * rate
    if (size >= 2f) return rate
    val result = ((size.toDouble() - 1.25) * 1.3333333730697632 + 1.0).toFloat()
    return if (rate < 0f) -result else result
}

/** 1 = falling fast, 2 = falling, 3 = flat, 4 = rising, 5 = rising fast. */
internal fun trendArrow(rate: Float): Int = when {
    rate < -2f -> 1
    rate < -1f -> 2
    rate <= 1f -> 3
    rate <= 2f -> 4
    else       -> 5
}

/** 1 = low, 2 = low in 15 minutes, 3 = in range, 4 = high in 15 minutes, 5 = high. 0 = now in range, but the rate is not known. */
internal fun rangeCategory(glucose: Float, rate: Float, shownGlucose: Int, rateDisagreement: Int, low: Int, high: Int): Int {
    if (shownGlucose < low) return 1
    if (shownGlucose > high) return 5
    if (rateDisagreement != 0) return 0
    val later = roundHalfAway(rate * 15f + glucose).toInt().signed16()
    return if (later < low) 2 else if (later > high) 4 else 3
}
