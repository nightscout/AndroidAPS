/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/processing/input_window.hpp` of Juggluco,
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

/** The driver decodes frames for 12 hours after the end of the sensor, as Juggluco does. */
internal const val WEAR_GRACE_MINUTES = 12 * 60

/** The last scan of an ended sensor may be up to a day late. */
internal const val FINAL_SCAN_GRACE_MINUTES = 24 * 60

/** The calibration of the sensor starts at this minute. The warm-up that the user sees is another one. */
private const val FIRST_MINUTE = 45

/** The places of the records from [first] to [last] can be used. */
internal class InputWindow(val first: Int, val last: Int) {

    operator fun contains(place: Int): Boolean = place in first..last

    /** True with two or more places. */
    val hasMore: Boolean get() = last > first
}

/**
 * [latest] is the place of the newest record and [sensorMinute] its minute. [elapsedMinute] is the same minute on the clock
 * of the phone. A quarter hour is ready two minutes after its end.
 */
internal fun inputWindow(isHistory: Boolean, latest: Int, sensorMinute: Int, elapsedMinute: Int, wearMinutes: Int): InputWindow {
    val first: Int
    val last: Int
    if (isHistory) {
        val aligned = elapsedMinute - (sensorMinute + 13) % 15
        first = maxOf(0, latest - (aligned - FIRST_MINUTE).floorDiv(15))
        last = latest - maxOf(0, (aligned - wearMinutes + 14).floorDiv(15))
    } else {
        first = maxOf(0, latest + FIRST_MINUTE - elapsedMinute)
        last = minOf(latest, latest + wearMinutes - elapsedMinute)
    }
    return if (first > latest || last < 0 || first > last) InputWindow(latest + 1, 0) else InputWindow(first, last)
}

/** The bits of the trend that make every record of it unusable. */
private const val TREND_ERROR_BITS = 0x45

/** Sets the status of the records outside of the window. */
internal fun applyWindow(isHistory: Boolean, latest: Int, records: IntArray, sensorMinute: Int, elapsedMinute: Int, wearMinutes: Int) {
    val window = inputWindow(isHistory, latest, sensorMinute, elapsedMinute, wearMinutes)
    val allBad = !isHistory && (0..latest).any { records[RECORD_WORDS * it + STATUS] and TREND_ERROR_BITS != 0 }
    for (i in 0 until records.size / RECORD_WORDS) {
        val at = RECORD_WORDS * i + STATUS
        if (i > latest || i !in window) records[at] = NO_VALUE
        else if (allBad) records[at] = records[at] or NO_VALUE
    }
}
