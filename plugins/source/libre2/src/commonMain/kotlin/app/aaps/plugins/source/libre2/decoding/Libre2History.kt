/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/processing/temporal_components.hpp`, `temporal_history.hpp` and `reference_cache.hpp` of Juggluco,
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

/** Glucose values in the order of time, with a status for each: 0 is good. */
internal class Samples(val glucose: FloatArray, val status: IntArray) {

    /** With empty places in front and behind, for calculations that look at neighbours. */
    fun padded(before: Int, size: Int): Samples {
        val wide = Samples(FloatArray(size), IntArray(size) { NO_VALUE })
        glucose.copyInto(wide.glucose, before)
        status.copyInto(wide.status, before)
        return wide
    }
}

/** Marks an anchor that has no value yet. */
internal const val NO_ANCHOR = 4294967296f

private class Fit(val slope: Float, val intercept: Float, val weight: Float, val valid: Boolean)

/** A line through three quarter hours: [mode] 0 looks back, 1 to both sides, 2 ahead. */
private fun fitLine(samples: Samples, index: Int, mode: Int): Fit {
    var sumX = 0f
    var sumXX = 0f
    var sumY = 0f
    var sumXY = 0f
    var count = 0
    var coordinate = 15 * (mode - 2)
    for (j in index + mode - 2..index + mode) {
        if (samples.status[j] == 0) {
            val x = coordinate.toFloat()
            sumX += x
            sumXX += (coordinate * coordinate).toFloat()
            sumY += samples.glucose[j]
            sumXY += x * samples.glucose[j]
            count++
        }
        coordinate += 15
    }
    var inverse = count.toFloat() * sumXX - sumX * sumX
    if (inverse != 0f) inverse = 1f / inverse
    val slope = (count.toFloat() * sumXY - sumX * sumY) * inverse
    val intercept = (sumY * sumXX - sumXY * sumX) * inverse
    val weight = when {
        slope > 5.5f || slope < -5f -> 0f
        count < 2                   -> 0f
        mode == 1                   -> if (count == 2) 3f else 4f
        else                        -> if (count == 2) 0.5f else 1f
    }
    return Fit(slope, intercept, weight, valid = count >= 2)
}

/** Smooths the calibrated history: each point is the mean of the lines around it. */
internal fun filterHistory(history: Samples): Samples {
    val padded = history.padded(before = 2, size = HISTORY_RECORDS + 4)
    for (i in 0 until HISTORY_RECORDS) if (!(history.glucose[i] > 0f)) padded.status[i + 2] = padded.status[i + 2] or NO_VALUE
    val result = Samples(FloatArray(HISTORY_RECORDS), IntArray(HISTORY_RECORDS))
    for (i in 0 until HISTORY_RECORDS) {
        val back = fitLine(padded, i + 2, 0)
        val middle = fitLine(padded, i + 2, 1)
        val ahead = fitLine(padded, i + 2, 2)
        val bridgeWeight = if (back.valid && ahead.valid && (back.weight > 0f || ahead.weight > 0f)) 4f else 0f
        val bridge = (back.intercept + ahead.intercept) * 0.5f
        val weight = back.weight + middle.weight + ahead.weight + bridgeWeight
        val sum = back.intercept * back.weight + middle.intercept * middle.weight + ahead.intercept * ahead.weight + bridge * bridgeWeight
        // The bridge counts here too: one of its two lines can be too steep to count by itself.
        val slopes = listOf(back, middle, ahead).filter { it.weight > 0f }.map { it.slope } +
            (if (bridgeWeight > 0f) listOf((back.slope + ahead.slope) * 0.5f) else emptyList())
        val glucose = if (weight > 0f) sum / weight else 0f
        val steady = slopes.isEmpty() || slopes.max() - slopes.min() <= 5f
        if (glucose > 0f && steady) result.glucose[i] = glucose else result.status[i] = history.status[i] or NO_VALUE
    }
    return result
}

/**
 * True when the history jumps so much that nothing can be trusted: a mean change over 10 mg/dL each minute, over the last
 * four steps. The check starts seven places after the first good value.
 */
internal fun historyJumps(history: Samples, last: Int): Boolean {
    val steps = FloatArray(4) { NO_ANCHOR }
    var first = -1
    var previous = -1
    var count = 0
    for (i in 0..minOf(last, HISTORY_RECORDS - 1)) {
        if (history.status[i] != 0) continue
        if (first < 0) first = i
        if (previous >= 0 && i - previous <= 4) {
            steps[count % 4] = abs(history.glucose[i] - history.glucose[previous]) / (15 * (i - previous)).toFloat()
            count++
        }
        previous = i
        if (i < first + 7) continue
        var sum = 0f
        var known = 0
        for (step in steps) if (step != NO_ANCHOR) {
            sum += step
            known++
        }
        if (known != 0 && sum / known.toFloat() > 10f) return true
    }
    return false
}

/** What [projectSamples] gives: the value now, from a value and two older or newer ones. */
internal fun projectSamples(samples: Samples, at: Int, place1: Int, place2: Int, lag1: Int, lag2: Int, factor1: Float, factor2: Float): Checked {
    val status = samples.status[at] or samples.status[place1] or samples.status[place2]
    if (status != 0) return Checked(0f, status)
    val current = samples.glucose[at]
    var correction = 0f
    if (current >= 18f && current < 500f) {
        val delta = (current - samples.glucose[place2]) * (factor2 / lag2.toFloat()) + (current - samples.glucose[place1]) * (factor1 / lag1.toFloat())
        val limit = when {
            current < 55f  -> (current - 18f) * 40f / 37f
            current < 160f -> 40f
            else           -> (500f - current) * 40f / 340f
        }
        val size = abs(delta)
        correction = if (size < limit) size else limit
        if (delta < 0f) correction = -correction
    }
    return Checked(correction + current, 0)
}

private class HistoryProjection(val lag1: Int, val lag2: Int, val factor1: Float, val factor2: Float, val weight: Float)

/** A lag below 0 looks at a newer quarter hour. */
private val HISTORY_PROJECTIONS = listOf(
    HistoryProjection(-15, 15, 0.53f, 14.33f, 94f),
    HistoryProjection(-15, -30, 15.89f, -1.21f, 94f),
    HistoryProjection(15, 30, 14.77f, -3.24f, 92f)
)

/** The number of history points that a result holds. */
internal const val REPORTED_POINTS = 31

/** The glucose in mg/dL of each history point. [corrections] are added before the last curve. */
internal fun projectHistory(history: Samples, corrections: FloatArray): Samples {
    val padded = history.padded(before = 2, size = HISTORY_RECORDS + 4)
    val result = Samples(FloatArray(REPORTED_POINTS), IntArray(REPORTED_POINTS))
    for (i in 0 until REPORTED_POINTS) {
        var sum = 0f
        var weight = 0f
        for (p in HISTORY_PROJECTIONS) {
            val projected = projectSamples(padded, i + 2, i + 2 - p.lag1 / 15, i + 2 - p.lag2 / 15, p.lag1, p.lag2, p.factor1, p.factor2)
            if (projected.status == 0) {
                sum += projected.value * p.weight
                weight += p.weight
            }
        }
        if (history.status[i] == 0) {
            sum += history.glucose[i] * 75f
            weight += 75f
        }
        if (weight > 0f) result.glucose[i] = maxOf(scanCurve(sum / weight + corrections[i]), 0f)
        else result.status[i] = history.status[i] or NO_VALUE
    }
    return result
}

/** A point of the history as it is given out and kept in the state. */
internal class ReportedPoint(val glucose: Int, val quality: Int, val minute: Int, val filteredGlucose: Float)

/** The quality of a point that the sensor did not send yet. */
internal const val MISSING = 0xffff

/** What decides which history points are given out. */
internal class HistoryReport(
    /** The quarter hour of the first raw record. */
    val firstRawIndex: Int,
    /** The quarter hour of the first point that is given out. */
    val firstIndex: Int,
    val count: Int,
    val maximum: Int,
    val minimum: Int,
    /** A scan has the whole history and may fill every point. A frame may fill only the newest one. */
    val isScan: Boolean,
    /** The minute of the first point on the clock of the phone. */
    val firstElapsedMinute: Int,
    val warmupMinutes: Int,
    val wearMinutes: Int
)

/** Adds the new points to the [previous] ones. A point that was given out once stays as it is. */
internal fun reportHistory(previous: List<ReportedPoint>, history: Samples, corrections: FloatArray, report: HistoryReport): List<ReportedPoint> {
    val projected = projectHistory(history, corrections)
    return List(REPORTED_POINTS) { i ->
        val index = report.firstIndex + i
        val minute = (15 * index).low16()
        val missing = ReportedPoint(0, MISSING, minute, 0f)
        if (i >= report.count) return@List missing
        val mayFill = report.isScan || i + 1 >= report.count
        previous.firstOrNull { it.minute == minute && (it.quality != MISSING || !mayFill) }?.let { return@List it }
        // From JugglucoNG #937 (b5373b86cf): a point takes the sample of its own minute, not of its place. In the first two
        // minutes of a quarter hour the raw records have moved on and the points have not, so the oldest point has left
        // the raw records and stays missing.
        val at = index - report.firstRawIndex
        if (!mayFill || at !in 0 until REPORTED_POINTS) return@List missing
        val glucose = projected.glucose[at]
        val status = projected.status[at]
        when {
            report.firstElapsedMinute + 15 * i !in report.warmupMinutes..report.wearMinutes -> ReportedPoint(0, status or NO_VALUE, minute, 0f)
            // From JugglucoNG #937 (1fe8392e5d): a negative result was raised to 0. It is no reading, not a low value.
            status == 0 && !(glucose > 0f)                                                 -> ReportedPoint(0, NO_VALUE, minute, 0f)
            status != 0                                                                    -> ReportedPoint(0, status, minute, glucose)
            else                                                                           -> ReportedPoint(roundReported(glucose, report.maximum, report.minimum), 0, minute, glucose)
        }
    }
}

/** 0 for a negative value. Only the lowest 16 bits are kept, as the sensor code does. */
internal fun roundGlucose(value: Float): Int {
    val rounded = roundHalfAway(value)
    return if (rounded < 0) 0 else rounded.toFloat().toLong().toInt().low16()
}

/** A value outside of the limits is given as one above or one below them. */
internal fun roundReported(value: Float, maximum: Int, minimum: Int): Int {
    val rounded = roundGlucose(value)
    return if (rounded < minimum) (minimum - 1).low16() else if (rounded > maximum) (maximum + 1).low16() else rounded
}

/** The three anchors are the values of 45, 60 and 75 minutes after the start. They stay when the records are gone. */
internal fun refreshAnchors(history: Samples, firstNewIndex: Int, firstNewPlace: Int, saved: FloatArray): FloatArray {
    val anchors = saved.copyOf()
    for (index in maxOf(firstNewIndex, 3) until 6) {
        val place = firstNewPlace + index - firstNewIndex
        if (place < HISTORY_RECORDS) anchors[index - 3] = if (history.status[place] != 0) NO_ANCHOR else history.glucose[place]
    }
    return anchors
}

/** The level at the start of the sensor, between 97 and 125 mg/dL. 0 when it is not known. */
internal fun referenceGlucose(anchors: FloatArray): Float {
    var sum = 0f
    var weights = 0
    for (i in anchors.indices) if (anchors[i] != NO_ANCHOR) {
        sum += ANCHOR_WEIGHTS[i].toFloat() * anchors[i]
        weights += ANCHOR_WEIGHTS[i]
    }
    return if (weights == 0) 0f else (sum / weights.toFloat()).coerceIn(97f, 125f)
}

private val ANCHOR_WEIGHTS = intArrayOf(11, 6, 1)
