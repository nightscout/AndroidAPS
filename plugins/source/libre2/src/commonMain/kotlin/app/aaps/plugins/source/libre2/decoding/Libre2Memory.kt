/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/processing/nfc_payload.hpp` of Juggluco,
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

/*
 * A record is one measurement of the sensor, five words: the signal, the temperature, error bits that belong to the
 * record, the reference of the temperature, and the status. A status of 0 is a good record.
 */
internal const val RECORD_WORDS = 5
internal const val SIGNAL = 0
internal const val TEMPERATURE = 1
internal const val TEMPERATURE_REFERENCE = 3
internal const val STATUS = 4

/** One record for each of the last 16 minutes. */
internal const val TREND_RECORDS = 16

/** One record for each of the last 32 quarter hours. */
internal const val HISTORY_RECORDS = 32

/** The status of a record that does not exist. */
internal const val NO_VALUE = 0x8000

/** The plain memory of a sensor, as a scan reads it. The records are in the order of time. */
internal class Libre2Memory(
    val trend: IntArray,
    val history: IntArray,
    val factory: FactoryData,
    /** The minute of the sensor's own clock. It goes on after the end of the sensor. */
    val age: Int,
    /** The minute after which the sensor makes no more records, 0 when it is not known. */
    val lastAge: Int,
    val phase: Int,
    val trendPointer: Int,
    val historyPointer: Int,
    /** False when a checksum is wrong, or when a pointer does not fit the age. */
    val valid: Boolean
) {

    val readable: Boolean get() = phase in 2..4

    /** True when these are the last records that the sensor makes. */
    val finalReadings: Boolean get() = lastAge != 0 && age >= lastAge

    val readingAge: Int get() = if (finalReadings) lastAge else age

    /**
     * The minute of the newest record. The clock can be a minute ahead of the pointer, when the sensor writes while it is
     * read.
     */
    val minute: Int get() = (readingAge - ((readingAge - trendPointer) and 15)).low16()

    /** The records of a young sensor stand at the start, and what is behind them is 0. */
    fun trendRecords(): IntArray {
        val first = if (minute < TREND_RECORDS) (TREND_RECORDS - trendPointer) % TREND_RECORDS else 0
        return copyRecords(trend, first, minOf(minute, TREND_RECORDS), TREND_RECORDS)
    }

    /** See [trendRecords]. */
    fun historyRecords(): IntArray {
        val first = if (minute < 482) (HISTORY_RECORDS - historyPointer) % HISTORY_RECORDS else 0
        return copyRecords(history, first, minOf(completedHistoryIndex(minute), HISTORY_RECORDS), HISTORY_RECORDS)
    }

    private fun copyRecords(from: IntArray, first: Int, count: Int, size: Int): IntArray {
        val records = IntArray(from.size)
        for (i in 0 until count) {
            val at = RECORD_WORDS * ((first + i) % size)
            from.copyInto(records, RECORD_WORDS * i, at, at + RECORD_WORDS)
        }
        return records
    }
}

/** The number of the newest quarter hour that is ready in a minute: the sensor needs two minutes for it. */
internal fun completedHistoryIndex(minute: Int): Int = if (minute < 2) 0 else (minute - 2) / 15

/** Reads the plain memory. [libre1]: a Libre 1 has the error bits of a record in another place. */
internal fun readMemory(fram: ByteArray, libre1: Boolean = false): Libre2Memory {
    val factory = factoryData(fram)
    val age = fram.u16(316)
    val lastAge = fram.u16(0x146)
    val trendPointer = fram.u8(26)
    val historyPointer = fram.u8(27)
    val readingAge = if (lastAge != 0 && age >= lastAge) lastAge else age
    val lag = (readingAge - trendPointer) and 15
    val pointersValid = trendPointer < TREND_RECORDS && historyPointer < HISTORY_RECORDS && lag <= minOf(readingAge, 5)
    val checksumsValid = checksumValid(fram, 0, 24) && checksumValid(fram, 24, 320) && checksumValid(fram, 320, FRAM_SIZE)

    fun records(start: Int, count: Int, pointer: Int): IntArray {
        val records = IntArray(count * RECORD_WORDS)
        // The pointer is the place of the next record, so the oldest record stands there.
        if (pointersValid) for (i in 0 until count) {
            readRecord(fram, start + 6 * ((pointer + i) % count), factory.temperatureReference, libre1).copyInto(records, RECORD_WORDS * i)
        }
        return records
    }
    return Libre2Memory(
        trend = records(28, TREND_RECORDS, trendPointer),
        history = records(124, HISTORY_RECORDS, historyPointer),
        factory = factory,
        age = age,
        lastAge = lastAge,
        phase = fram.u8(4),
        trendPointer = trendPointer,
        historyPointer = historyPointer,
        valid = checksumsValid && pointersValid
    )
}

private fun checksumValid(fram: ByteArray, from: Int, to: Int): Boolean = crc16(fram, from + 2, to) == fram.u16(from)

private fun readRecord(fram: ByteArray, at: Int, temperatureReference: Int, libre1: Boolean): IntArray {
    var bits = 0L
    for (i in 0 until 6) bits = bits or (fram.u8(at + i).toLong() shl (8 * i))
    val delta = (bits shr 38).toInt() and 0x1ff
    val reference = temperatureReference + if (bits shr 47 != 0L) -delta else delta
    val high = (bits shr 14).toInt() and 0xc00
    val low = (bits shr 14).toInt() and 0x3ff
    return intArrayOf(
        bits.toInt() and 0x3fff,
        (bits shr 26).toInt() and 0xfff,
        if (libre1 && high == 0) low else high,
        reference.low16(),
        if (!libre1) low else if (high != 0) low and 0x1ff else 0
    )
}

/** One of the ten records of a Bluetooth frame, 4 bytes. It has no error bits: an error stands in place of the values. */
internal fun readFrameRecord(bits: Int, temperatureReference: Int): IntArray {
    val signal = bits and 0x3fff
    val temperature = bits ushr 14 and 0xfff
    if (signal == 0) return intArrayOf(0, 0, 0, 0, if (temperature != 0) temperature else NO_VALUE)
    val delta = bits ushr 26 and 31
    return intArrayOf(signal, temperature, 0, (temperatureReference + if (bits < 0) -delta else delta).low16(), 0)
}
