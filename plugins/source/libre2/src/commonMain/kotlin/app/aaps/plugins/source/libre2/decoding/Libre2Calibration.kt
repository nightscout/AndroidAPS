/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/processing/recovered_components.hpp` of Juggluco,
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
import kotlin.math.ln
import kotlin.math.pow

/*
 * From the raw records to a glucose value for each record, and the corrections that are added later.
 *
 * All numbers are Float where the sensor code uses Float, and the order of the operations is the one of the sensor code:
 * another order rounds in another way.
 */

internal class CalibrationSettings(
    val adcUpper: Int,
    val adcLower: Int,
    val temperatureCoefficientMilli: Int,
    val factory: FactoryCoefficients,
    val averageDelta: Int,
    val peakDelta: Int
)

/** A value with its status: 0 is good. */
internal class Checked(val value: Float, val status: Int)

/** Glucose and status of each record. The other values are what it was made from. */
internal class CalibratedRecords(
    val glucose: FloatArray,
    val status: IntArray,
    val signal: FloatArray,
    val temperature: FloatArray,
    val smoothTemperature: FloatArray
)

/** [records] are the 16 records of the trend or the 32 of the history. Only the trend is smoothed over 5 minutes. */
internal fun calibrateRecords(records: IntArray, settings: CalibrationSettings): CalibratedRecords {
    val count = records.size / RECORD_WORDS
    val isTrend = count == TREND_RECORDS
    val status = IntArray(count) { records[RECORD_WORDS * it + STATUS] }
    val signal =
        if (isTrend) smoothSignals(records, status, settings)
        else FloatArray(count) { records[RECORD_WORDS * it + SIGNAL].signed16().toFloat() }
    val temperature = FloatArray(count)
    val smoothTemperature = FloatArray(count)
    for (i in 0 until count) {
        val normal = normalizeSignal(signal[i], settings.adcUpper, settings.adcLower, status[i])
        signal[i] = normal.value
        val converted = convertTemperature(records[RECORD_WORDS * i + TEMPERATURE], records[RECORD_WORDS * i + TEMPERATURE_REFERENCE], normal.status)
        temperature[i] = converted.value
        val checked = checkTemperature(converted.value, converted.status)
        smoothTemperature[i] = checked.value
        status[i] = checked.status
    }
    smoothTemperatures(smoothTemperature, status, radius = if (isTrend) 3 else 1)
    val glucose = FloatArray(count)
    for (i in 0 until count) {
        signal[i] = if (status[i] == 0) compensateTemperature(signal[i], smoothTemperature[i], settings.temperatureCoefficientMilli) else 0f
        val result = applyFactoryCalibration(signal[i], settings.factory, status[i])
        glucose[i] = result.value
        status[i] = result.status
    }
    return CalibratedRecords(glucose, status, signal, temperature, smoothTemperature)
}

/** The mean of up to 5 good neighbours. Sets the status bits 8 and 16 when the signal jumps too much. */
private fun smoothSignals(records: IntArray, status: IntArray, settings: CalibrationSettings): FloatArray {
    val samples = IntArray(TREND_RECORDS + 4)
    val flags = IntArray(TREND_RECORDS + 4) { NO_VALUE }
    for (i in 0 until TREND_RECORDS) {
        samples[i + 2] = records[RECORD_WORDS * i + SIGNAL].signed16()
        flags[i + 2] = status[i]
    }
    val peakLimit = (settings.peakDelta * 16).toFloat()
    val averageLimit = (settings.averageDelta * 16).toFloat()
    return FloatArray(TREND_RECORDS) { i ->
        var count = 0
        var last = 0
        var pairs = 0
        var sum = 0f
        var deltaSum = 0f
        var result = 0
        for (j in i until i + 5) {
            result = result or flags[j]
            if (flags[j] != 0) continue
            sum += samples[j].toFloat()
            if (count != 0 && last + 1 == j) {
                val delta = abs((samples[j] - samples[last]).toFloat())
                if (delta > peakLimit) result = result or 8
                deltaSum += delta
                pairs++
            }
            last = j
            count++
        }
        val mean = if (count != 0) sum / count.toFloat() else 0f
        if (pairs != 0 && deltaSum / pairs.toFloat() > averageLimit) result = result or 16
        if (result and 24 == 0 && mean != 0f) result = 0
        status[i] = result
        if (result != 0) 0f else mean
    }
}

internal fun normalizeSignal(sample: Float, upper: Int, lower: Int, status: Int): Checked {
    if (status != 0) return Checked(0f, status)
    if (upper == lower) return Checked(0f, NO_VALUE)
    val baseline = lower.toFloat()
    val aboveBaseline = sample > baseline
    val value = if (aboveBaseline) (sample - baseline) * 65f * 1000f else 0f
    return Checked(value / (upper - lower).toFloat(), if (aboveBaseline) 0 else NO_VALUE)
}

/** The skin temperature in °C from the two words of a record. */
internal fun convertTemperature(numeratorWord: Int, denominatorWord: Int, status: Int): Checked {
    if (status != 0) return Checked(0f, status)
    val numerator = numeratorWord.signed16()
    val denominator = denominatorWord.signed16()
    if (numerator <= 0) return Checked(0f, 0x1000)
    if (denominator == 0) return Checked(0f, 0x0800)
    val ratio = 72500f * numerator.toFloat() / denominator.toFloat()
    val resistance = ratio.toDouble() - 1000.0
    if (!(resistance > 0)) return Checked(0f, 0x0800)
    val x = ln(resistance)
    val linear = 0.0001964561 * x + 0.0009180023
    val quadratic = 7.061775e-7 * x * x + linear
    val cubic = 5.283566e-8 * x * x * x + quadratic
    val temperature = (1.0 / cubic - 273.15).toFloat()
    return Checked(temperature, if (temperature < 0f || temperature > 50f) 0x0800 else 0)
}

/** The skin must have 20 to 40 °C. */
internal fun checkTemperature(temperature: Float, status: Int): Checked = when {
    status != 0       -> Checked(0f, status)
    temperature > 40f -> Checked(temperature, 0x2000)
    temperature < 20f -> Checked(temperature, 0x4000)
    else              -> Checked(temperature, 0)
}

/** The mean of the good temperatures up to [radius] records away. A record without one gets it from its neighbours. */
private fun smoothTemperatures(temperatures: FloatArray, status: IntArray, radius: Int) {
    val before = temperatures.copyOf()
    val good = BooleanArray(status.size) { status[it] == 0 }
    for (i in temperatures.indices) {
        var sum = 0f
        var count = 0
        for (j in maxOf(0, i - radius)..minOf(temperatures.lastIndex, i + radius)) if (good[j]) {
            sum += before[j]
            count++
        }
        temperatures[i] = if (count != 0) sum / count.toFloat() else 0f
        status[i] = if (temperatures[i] > 0f) status[i] and 0x87ff else status[i] and 0x6fff or NO_VALUE
    }
}

internal fun compensateTemperature(signal: Float, temperature: Float, coefficientMilli: Int): Float =
    (signal.toDouble() * (coefficientMilli.toDouble() / 1000.0).pow(32.5 - temperature.toDouble())).toFloat()

private fun applyFactoryCalibration(signal: Float, factory: FactoryCoefficients, status: Int): Checked = when {
    factory.divisor == 0f -> Checked(0f, status or NO_VALUE)
    status != 0           -> Checked(0f, status)
    else                  -> Checked(signal / factory.divisor + factory.offset, 0)
}

/** A new sensor reads low in its first days. */
internal fun ageCorrection(age: Int): Float {
    if (age < 60 || age > 5760) return 0f
    val exponent = (-age).toDouble()
    return minOf((80.0 * (FAST_DECAY.pow(exponent) - SLOW_DECAY.pow(exponent))).toFloat(), 8f)
}

private const val FAST_DECAY = 1.0 + 0x005b06 / 16777216.0
private const val SLOW_DECAY = 1.0 + 0x00a80a / 16777216.0

/** From day 8 on the values are raised a little. */
internal fun lateAgeCorrection(age: Int): Float = if (age < 11520) 0f else (minOf(age, 24480) - 11520).toFloat() * 15f / 12960f

/** On the first day a value under the [reference] is raised. [historyIndex] is the number of the quarter hour. */
internal fun earlySignalCorrection(historyIndex: Int, reference: Float, glucose: Float): Float {
    if (!(reference > 0f) || !(reference > glucose)) return 0f
    val factor = if (historyIndex in 4..96) (historyIndex.toFloat() / -96f + 1f) * 0.3f else 0f
    val correction = (reference - glucose) * factor
    return if (correction < 36f) correction else 36f
}

/** The last step to mg/dL: low values go down and high values go up a little. */
internal fun scanCurve(input: Float): Float {
    val x = input / 37.5f
    val sixth = x.toDouble().pow(6.0).toFloat()
    val fraction = (1f - sixth) / (sixth + 1f)
    val slope = (fraction + 1f) * 0.49f + 1.02f
    return slope * input + -4f
}
