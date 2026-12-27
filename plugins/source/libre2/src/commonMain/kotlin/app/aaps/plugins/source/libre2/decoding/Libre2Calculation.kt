/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/processing/numeric_pipeline.hpp`, `decoded_inputs.hpp`, `nfc_processing.hpp` and `ble_processing.hpp` of Juggluco,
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

/**
 * The new state after a scan, with the result in it. Null when the memory is older than the last result, or when the sensor
 * ended too long ago. [now] is in seconds since 2010.
 */
internal fun calculateScan(memory: Libre2Memory, previous: Libre2State, now: Int): Libre2State? {
    val state = previous.copy()
    val s = state.settings
    s.putI32(Libre2State.NOW, now)
    s.putU16(Libre2State.SENSOR_AGE, memory.age)
    s.putU16(Libre2State.MINUTE, memory.minute)
    s.putU16(Libre2State.ADC_UPPER, memory.factory.adcUpper)
    s.putU16(Libre2State.ADC_LOWER, memory.factory.adcLower)
    val factory = factoryCoefficients(memory.factory.index, s.u16(Libre2State.STORAGE_DAYS), memory.factory.correctionCode)
    s.putFloat(Libre2State.FACTORY_OFFSET, factory.offset)
    s.putFloat(Libre2State.FACTORY_DIVISOR, factory.divisor)
    s[Libre2State.CORRECTION_CODE] = memory.factory.correctionCode.toByte()
    s[Libre2State.AVERAGE_DELTA] = memory.factory.averageDelta.toByte()
    s[Libre2State.PEAK_DELTA] = memory.factory.peakDelta.toByte()
    s.putRecords(Libre2State.TREND, memory.trendRecords())
    s.putRecords(Libre2State.HISTORY, memory.historyRecords())
    return state.takeIf { calculate(it, isScan = true, if (memory.finalReadings) FINAL_SCAN_GRACE_MINUTES else WEAR_GRACE_MINUTES) }
}

/** The new state after a frame, see [calculateScan]. [payload] is the plain frame without its first two bytes. */
internal fun calculateFrame(payload: ByteArray, previous: Libre2State, now: Int): Libre2State? {
    if (!payloadValid(payload)) return null
    val state = previous.copy()
    val s = state.settings
    addFrameRecords(s, payload)
    s.putI32(Libre2State.NOW, now)
    val minute = payload.u16(FRAME_MINUTE)
    s.putU16(Libre2State.SENSOR_AGE, minute)
    s.putU16(Libre2State.MINUTE, minute)
    s[Libre2State.FLAGS] = (s.u8(Libre2State.FLAGS) or FLAG_DELAYED_HISTORY).toByte()
    return state.takeIf { calculate(it, isScan = false, WEAR_GRACE_MINUTES) }
}

private const val FRAME_MINUTE = 40

/** How many minutes before the frame its first seven records are. */
private val FRAME_LAGS = intArrayOf(0, 2, 4, 6, 7, 12, 15)

/** A frame has 7 records of the trend and 3 of the history. The records in between come from the frames and scans before. */
private fun addFrameRecords(settings: ByteArray, payload: ByteArray) {
    val minute = payload.u16(FRAME_MINUTE)
    val oldMinute = settings.u16(Libre2State.MINUTE)
    val lastIndex = completedHistoryIndex(minute)
    val firstMinute = firstTrendMinute(minute)
    val firstIndex = firstHistoryIndex(lastIndex)
    val reuse = settings.u8(Libre2State.FLAGS) and FLAG_ONLY_NEW_RECORDS == 0
    val trend = movedRecords(settings, Libre2State.TREND, TREND_RECORDS, firstMinute - firstTrendMinute(oldMinute), reuse)
    val history = movedRecords(settings, Libre2State.HISTORY, HISTORY_RECORDS, firstIndex - firstHistoryIndex(completedHistoryIndex(oldMinute)), reuse)
    val reference = settings.u16(Libre2State.TEMPERATURE_REFERENCE_WORD)
    for (i in 0 until 10) {
        val record = readFrameRecord(payload.i32(4 * i), reference)
        if (i < FRAME_LAGS.size) {
            val place = minute - FRAME_LAGS[i] - firstMinute
            if (place in 0 until minOf(minute, TREND_RECORDS)) record.copyInto(trend, RECORD_WORDS * place)
        } else {
            val place = lastIndex - (i - FRAME_LAGS.size) - firstIndex
            if (place in 0 until minOf(lastIndex, HISTORY_RECORDS)) record.copyInto(history, RECORD_WORDS * place)
        }
    }
    settings.putRecords(Libre2State.TREND, trend)
    settings.putRecords(Libre2State.HISTORY, history)
}

private fun firstTrendMinute(minute: Int): Int = maxOf(1, minute - (TREND_RECORDS - 1))

private fun firstHistoryIndex(lastIndex: Int): Int = maxOf(1, lastIndex - (HISTORY_RECORDS - 1))

/** The records in the settings, moved [by] places to the front. The free places have no value. */
private fun movedRecords(settings: ByteArray, at: Int, count: Int, by: Int, reuse: Boolean): IntArray {
    val records = IntArray(count * RECORD_WORDS)
    for (i in 0 until count) {
        val from = i + by
        if (reuse && from in 0 until count) for (j in 0 until RECORD_WORDS) records[RECORD_WORDS * i + j] = settings.u16(at + 2 * (RECORD_WORDS * from + j))
        else records[RECORD_WORDS * i + STATUS] = NO_VALUE
    }
    return records
}

private fun ByteArray.putRecords(at: Int, records: IntArray) = records.forEachIndexed { i, word -> putU16(at + 2 * i, word) }

private fun ByteArray.records(at: Int, count: Int): IntArray = IntArray(count * RECORD_WORDS) { u16(at + 2 * it) }

/** Everything about the time and the places of the records in one call. */
private class Timing(settings: ByteArray, val elapsed: Int, graceMinutes: Int) {

    val age = settings.u16(Libre2State.MINUTE)
    val wearMinutes = minOf(settings.u16(Libre2State.WEAR_MINUTES) + graceMinutes, 0xffff)
    val lastIndex = completedHistoryIndex(age)

    /** The quarter hour of the first history record that is used. It moves on two minutes before the raw records do. */
    val firstIndex = maxOf(1, age / 15 - (REPORTED_POINTS))
    val trendAt = minOf(TREND_RECORDS - 1, maxOf(age - 1, 0))
    val historyAt = (age / 15 - firstIndex).coerceIn(0, HISTORY_RECORDS - 1)

    /** The place of the newest history record that is ready. It can be one before [historyAt]. */
    val latestHistory = maxOf(0, lastIndex - firstIndex)
}

/** The history records from the settings, so that the first one is that of [Timing.firstIndex]. */
private fun historyInput(settings: ByteArray, timing: Timing): IntArray {
    val moved = timing.firstIndex - firstHistoryIndex(timing.lastIndex)
    val records = movedRecords(settings, Libre2State.HISTORY, HISTORY_RECORDS, moved, reuse = true)
    if (timing.historyAt > timing.latestHistory) {
        records.fill(0, RECORD_WORDS * timing.historyAt, RECORD_WORDS * (timing.historyAt + 1))
        records[RECORD_WORDS * timing.historyAt + STATUS] = NO_VALUE
    }
    return records
}

/** The result of a calculation, before it goes into the state. */
private class Result(
    var glucose: Int = 0,
    var exactGlucose: Int = 0,
    var quality: Int = 0,
    var rateHundredths: Int = 0,
    var rateQuality: Int = 0,
    var filteredGlucose: Float = 0f,
    var filteredRate: Float = 0f,
    var arrow: Int = 0,
    var range: Int = 0,
    var temperatureTenths: Int = NO_TEMPERATURE,
    var rejected: Boolean = false,
    var historyCount: Int = 0,
    var history: List<ReportedPoint> = List(REPORTED_POINTS) { ReportedPoint(0, 0, 0, 0f) }
)

private const val NO_TEMPERATURE = 999
private const val QUALITY_HISTORY_JUMPS = 0x400

/** Calculates the result from the records in [state] and writes it there. False when the state must not be used. */
private fun calculate(state: Libre2State, isScan: Boolean, graceMinutes: Int): Boolean {
    val s = state.settings
    val timing = Timing(s, state.elapsedMinutes, graceMinutes)
    val previousMinute = s.u16(Libre2State.RESULT + Libre2State.RESULT_MINUTE)
    // In unsigned minutes: a phone clock before the start of the sensor gives a very high number.
    if (timing.age < previousMinute || timing.elapsed.toUInt() > timing.wearMinutes.toUInt()) return false

    val trendRecords = s.records(Libre2State.TREND, TREND_RECORDS)
    val historyRecords = historyInput(s, timing)
    applyWindow(isHistory = false, timing.trendAt, trendRecords, timing.age, timing.elapsed, timing.wearMinutes)
    applyWindow(isHistory = true, timing.latestHistory, historyRecords, timing.age, timing.elapsed, timing.wearMinutes)

    val settings = CalibrationSettings(
        adcUpper = s.u16(Libre2State.ADC_UPPER).signed16(),
        adcLower = s.u16(Libre2State.ADC_LOWER).signed16(),
        temperatureCoefficientMilli = s.u16(Libre2State.TEMPERATURE_COEFFICIENT),
        factory = FactoryCoefficients(s.float(Libre2State.FACTORY_DIVISOR), s.float(Libre2State.FACTORY_OFFSET)),
        averageDelta = s.u8(Libre2State.AVERAGE_DELTA),
        peakDelta = s.u8(Libre2State.PEAK_DELTA)
    )
    val calibratedTrend = calibrateRecords(trendRecords, settings)
    val calibratedHistory = calibrateRecords(historyRecords, settings)
    val history = Samples(calibratedHistory.glucose, calibratedHistory.status)

    val result = if (historyJumps(history, timing.latestHistory)) {
        Result(quality = QUALITY_HISTORY_JUMPS, rateQuality = NO_VALUE, rejected = true)
    } else {
        val firstNewIndex = maxOf(timing.firstIndex, completedHistoryIndex(previousMinute) + 1)
        val anchors = refreshAnchors(history, firstNewIndex, firstNewIndex - timing.firstIndex, FloatArray(3) { s.float(Libre2State.ANCHORS + 4 * it) })
        anchors.forEachIndexed { i, anchor -> s.putFloat(Libre2State.ANCHORS + 4 * i, anchor) }
        // The newest record keeps its own error, see currentValue().
        val newest = RECORD_WORDS * timing.trendAt
        val ownStatus = trendRecords[newest + STATUS] or if (trendRecords[newest + SIGNAL].signed16() > settings.adcLower) 0 else NO_VALUE
        currentValue(state, timing, isScan, calibratedTrend, history, referenceGlucose(anchors), previousMinute, ownStatus)
    }
    if (!result.rejected) state.addFactoryHistory(history, timing.firstIndex, timing.lastIndex)
    writeResult(s, timing.age, isScan, result)
    return true
}

private fun currentValue(
    state: Libre2State, timing: Timing, isScan: Boolean, trend: CalibratedRecords, history: Samples, reference: Float, previousMinute: Int, ownStatus: Int
): Result {
    val s = state.settings
    val options = s.u8(Libre2State.OPTIONS)
    val flags = s.u8(Libre2State.FLAGS)
    val early = options and OPTION_EARLY_CORRECTION != 0
    val late = options and OPTION_LATE_CORRECTION != 0
    val maximum = s.u16(Libre2State.MAXIMUM)
    val minimum = s.u16(Libre2State.MINIMUM)
    val warmupMinutes = s.u16(Libre2State.WARMUP_MINUTES)

    /** What is added to a value of the minute [age], in the order of the sensor code. */
    fun correction(age: Int, index: Int, place: Int): Float {
        val signal = if (early && history.status[place] == 0) earlySignalCorrection(index, reference, history.glucose[place]) else 0f
        return (if (late) lateAgeCorrection(age) else 0f) + ((if (early) ageCorrection(age) else 0f) + signal)
    }

    val corrections = FloatArray(HISTORY_RECORDS) {
        val index = timing.firstIndex + it
        if (index <= timing.lastIndex) correction((15 * index).low16(), index, it) else 0f
    }
    val filtered = filterHistory(history)
    for (i in timing.historyAt + 1 until HISTORY_RECORDS) {
        filtered.glucose[i] = 0f
        filtered.status[i] = NO_VALUE
    }
    val trendSamples = Samples(trend.glucose, trend.status)
    val before = state.previousValue()
    val estimates = currentEstimates(
        trendSamples, filtered, timing.age, timing.trendAt, timing.historyAt,
        previous = if (flags and FLAG_NO_SMOOTHING == 0) before else PreviousValue(0f, before.rate, before.rateQuality),
        gap = if (previousMinute != 0) timing.age - previousMinute else MISSING,
        correction = correction(timing.age, timing.lastIndex, timing.latestHistory)
    )
    val needsHistory = inputWindow(true, timing.historyAt, timing.age, timing.elapsed, timing.wearMinutes).hasMore
    val quality = currentQuality(trendSamples, filtered, timing.age, timing.trendAt, timing.historyAt, needsHistory)

    val result = Result(historyCount = (timing.lastIndex - 1).coerceIn(0, REPORTED_POINTS))
    // From JugglucoNG #937 (942e26c632, 1fe8392e5d): the smoothing fills a bad record from its neighbours. A minute without
    // a usable measurement of its own is no reading, so the newest record keeps its own error.
    result.quality = quality.glucoseStatus or (if (estimates.filteredGlucose > 0f) 0 else NO_VALUE) or trend.status[timing.trendAt] or ownStatus
    val shown = scanCurve(estimates.filteredGlucose)
    // From JugglucoNG #937 (1fe8392e5d): the curve can make a small value negative. That is no reading, not a low value.
    if (result.quality == 0 && !(shown > 0f)) result.quality = NO_VALUE
    val good = result.quality == 0

    // A status of exactly NO_VALUE says that a rate could not be made, and is no error. Other bits are one.
    val rateStatus = (0 until 3).map { quality.rateStatus[it] }.filter { it != NO_VALUE }.fold(quality.rateDisagreement) { all, one -> all or one }
    result.rateQuality = if (good) rateStatus or (if (needsHistory) quality.rateStatus[3] else 0) else NO_VALUE
    if (good) {
        result.filteredGlucose = estimates.filteredGlucose
        result.glucose = roundReported(shown, maximum, minimum)
        result.exactGlucose = roundGlucose(shown)
        val temperature = trend.temperature[timing.trendAt]
        if (temperature > 0f && temperature < 50f) result.temperatureTenths = roundHalfAway(temperature * 10f).toInt()
    }
    var rate = 0f
    val inRange = result.glucose in minimum..maximum
    if (inRange && result.rateQuality == 0) {
        rate = estimates.reportedRate
        result.filteredRate = estimates.filteredRate
    }
    if (!inRange) result.rateQuality = result.rateQuality or NO_VALUE
    if (inRange) result.arrow = trendArrow(rate)
    if (good) result.range = rangeCategory(shown, rate, result.glucose, quality.rateDisagreement, s.u16(Libre2State.LOW), s.u16(Libre2State.HIGH))
    result.rateHundredths = roundHalfAway(rate * 100f).toInt()
    if (timing.elapsed < warmupMinutes) {
        result.quality = result.quality or NO_VALUE
        result.rateQuality = NO_VALUE
        result.glucose = 0
        result.exactGlucose = 0
        result.rateHundredths = 0
        result.arrow = 0
        result.range = 0
        result.temperatureTenths = NO_TEMPERATURE
        result.filteredGlucose = 0f
        result.filteredRate = 0f
    }

    // Old states give the history out at the quarter hour itself, without the delay of two minutes.
    val reportedIndex = if (flags and FLAG_DELAYED_HISTORY != 0) timing.lastIndex else timing.age / 15
    val firstReported = maxOf(1, reportedIndex - REPORTED_POINTS)
    if (result.historyCount != 0) result.history = reportHistory(
        state.reportedHistory(), filtered, corrections,
        HistoryReport(
            firstRawIndex = timing.firstIndex, firstIndex = firstReported, count = result.historyCount, maximum = maximum, minimum = minimum, isScan = isScan,
            firstElapsedMinute = timing.elapsed - timing.age + 15 * firstReported, warmupMinutes = warmupMinutes, wearMinutes = timing.wearMinutes
        )
    )
    return result
}

private fun writeResult(settings: ByteArray, minute: Int, isScan: Boolean, result: Result) {
    val at = Libre2State.RESULT
    settings.fill(0, at, at + Libre2State.RESULT_SIZE)
    settings.putU16(at + Libre2State.RESULT_MINUTE, minute)
    settings.putU16(at + Libre2State.RESULT_GLUCOSE, result.glucose)
    settings.putU16(at + Libre2State.RESULT_QUALITY, result.quality)
    settings.putU16(at + Libre2State.RESULT_EXACT_GLUCOSE, result.exactGlucose)
    settings.putU16(at + Libre2State.RESULT_RATE, result.rateHundredths)
    settings.putU16(at + Libre2State.RESULT_HISTORY_COUNT, result.historyCount)
    val lastAge = settings.u16(Libre2State.LAST_AGE)
    val sensorAge = settings.u16(Libre2State.SENSOR_AGE)
    if (isScan && lastAge != 0 && sensorAge > lastAge) settings.putU16(at + Libre2State.RESULT_MINUTES_AFTER_END, sensorAge - lastAge)
    settings.putU16(at + Libre2State.RESULT_RATE_QUALITY, result.rateQuality)
    settings.putFloat(at + Libre2State.RESULT_FILTERED_GLUCOSE, result.filteredGlucose)
    settings.putFloat(at + Libre2State.RESULT_FILTERED_RATE, result.filteredRate)
    settings.putI32(at + Libre2State.RESULT_REJECTED, if (result.rejected) 1 else 0)
    settings.putI32(at + Libre2State.RESULT_ARROW, result.arrow)
    settings.putI32(at + Libre2State.RESULT_RANGE, result.range)
    settings.putI32(at + Libre2State.RESULT_PRESENT, 1)
    settings.putU16(at + Libre2State.RESULT_TEMPERATURE, result.temperatureTenths)
    result.history.forEachIndexed { i, point ->
        val place = at + Libre2State.RESULT_HISTORY + 10 * i
        settings.putU16(place, point.glucose)
        settings.putU16(place + 2, point.quality)
        settings.putU16(place + 4, point.minute)
        settings.putFloat(place + 6, point.filteredGlucose)
    }
}
