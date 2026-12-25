/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/processing/persistent_state.hpp`, `activation.hpp` and `reference_cache.hpp` of Juggluco,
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

import kotlin.math.floor

/*
 * The state that the decoding keeps from one call to the next. The app stores it in a file for each sensor, so its layout
 * must not change: a sensor that is worn during an update goes on with its old state.
 *
 * It has a header of 12 bytes, then the settings with their checksum. The rest is only carried along.
 */
internal const val STATE_SIZE = 13664
internal const val SETTINGS_SIZE = 0x4e0
private const val HEADER_SIZE = 12
private const val CHECKSUM = SETTINGS_SIZE - 2
private val HEADER = byteArrayOf(0x38, 0x78, 0x22, 0x14, 1, 0, 12, 0, 1, 0, 0x20, 5)

/** The option bits at [Libre2State.OPTIONS]. */
internal const val OPTION_EARLY_CORRECTION = 4
internal const val OPTION_LATE_CORRECTION = 8

/** The flag bits at [Libre2State.FLAGS]. */
internal const val FLAG_NO_SMOOTHING = 1
internal const val FLAG_ONLY_NEW_RECORDS = 2
internal const val FLAG_DELAYED_HISTORY = 4

/** The settings part of a state, and the places in it. Times are seconds since 2010, without a sign. */
internal class Libre2State private constructor(private val whole: ByteArray, val settings: ByteArray) {

    val start: Int get() = settings.i32(START)
    val nominalWearMinutes: Int get() = settings.u16(WEAR_MINUTES)

    /** The minutes between the start and the last call, on the clock of the phone. */
    val elapsedMinutes: Int get() = ((settings.i32(NOW) - settings.i32(START)).toUInt() / 60u).toInt()

    fun copy(): Libre2State = Libre2State(whole, settings.copyOf())

    /** The bytes to store, with a new checksum. */
    fun toBytes(): ByteArray {
        settings.putU16(CHECKSUM, crc16(settings, 0, CHECKSUM))
        return whole.copyOf().also { settings.copyInto(it, HEADER_SIZE) }
    }

    fun previousValue(): PreviousValue = PreviousValue(
        glucose = settings.float(RESULT + RESULT_FILTERED_GLUCOSE),
        rate = settings.float(RESULT + RESULT_FILTERED_RATE),
        rateQuality = settings.u16(RESULT + RESULT_RATE_QUALITY)
    )

    /** The history points that were given out, all [REPORTED_POINTS] places. */
    fun reportedHistory(): List<ReportedPoint> = List(REPORTED_POINTS) {
        val at = RESULT + RESULT_HISTORY + 10 * it
        ReportedPoint(settings.u16(at), settings.u16(at + 2), settings.u16(at + 4), settings.float(at + 6))
    }

    /**
     * Keeps the calibrated history of the whole life, one byte for each quarter hour, 0xff for a gap. Only new quarter hours
     * are added. [first] is the quarter hour of the first value.
     */
    fun addFactoryHistory(history: Samples, first: Int, last: Int) {
        val known = settings.u16(FACTORY_HISTORY_LAST)
        for (i in 0 until HISTORY_RECORDS) {
            val index = first + i
            if (index > last || index <= known) continue
            for (gap in settings.u16(FACTORY_HISTORY_LAST) + 1 until index) settings[factoryHistoryPlace(gap)] = 0xff.toByte()
            settings.putU16(FACTORY_HISTORY_LAST, index)
            val value = (roundHalfAway(history.glucose[i]).toInt() + 128).signed16().coerceIn(0, 254)
            settings[factoryHistoryPlace(index)] = (if (history.status[i] != 0) 0xff else value).toByte()
        }
    }

    private fun factoryHistoryPlace(index: Int): Int = FACTORY_HISTORY + (index - 1) % FACTORY_HISTORY_POINTS

    companion object {

        const val START = 0
        const val NOW = 4

        /** The day the sensor was made, and after its start the days it was stored. */
        const val STORAGE_DAYS = 12
        const val SENSOR_AGE = 0xe
        const val MINUTE = 0x10
        const val WARMUP_MINUTES = 0x12
        const val WEAR_MINUTES = 0x14
        const val LOW = 0x16
        const val HIGH = 0x18
        const val TEMPERATURE_COEFFICIENT = 0x1a
        const val MAXIMUM = 0x1c
        const val MINIMUM = 0x1e
        const val OPTIONS = 0x30
        const val FACTORY_HISTORY_LAST = 0x32
        const val ANCHORS = 0x34
        const val FACTORY_HISTORY = 0x40
        const val FACTORY_HISTORY_POINTS = 320
        const val ADC_UPPER = 0x180
        const val ADC_LOWER = 0x182
        const val LAST_AGE = 0x184
        const val TEMPERATURE_REFERENCE_WORD = 0x186

        /** The factory index, and after the start the two factory coefficients. */
        const val FACTORY_OFFSET = 0x188
        const val FACTORY_DIVISOR = 0x18c
        const val CORRECTION_CODE = 0x190
        const val AVERAGE_DELTA = 0x191
        const val PEAK_DELTA = 0x192
        const val FLAGS = 0x193
        const val TREND = 0x194
        const val HISTORY = 0x234

        /** The last result. The places in it follow. */
        const val RESULT = 0x374
        const val RESULT_SIZE = 0x168
        const val RESULT_MINUTE = 0
        const val RESULT_GLUCOSE = 2
        const val RESULT_QUALITY = 4
        const val RESULT_EXACT_GLUCOSE = 6
        const val RESULT_RATE = 8
        const val RESULT_HISTORY_COUNT = 10
        const val RESULT_MINUTES_AFTER_END = 12
        const val RESULT_RATE_QUALITY = 14
        const val RESULT_FILTERED_GLUCOSE = 16
        const val RESULT_FILTERED_RATE = 20
        const val RESULT_REJECTED = 24
        const val RESULT_ARROW = 32
        const val RESULT_RANGE = 36
        const val RESULT_PRESENT = 40
        const val RESULT_TEMPERATURE = 46
        const val RESULT_HISTORY = 48

        /** Reads a stored state. Null when it is not a state, or when its checksum is wrong. */
        fun read(bytes: ByteArray): Libre2State? {
            if (bytes.size != STATE_SIZE || HEADER.indices.any { bytes[it] != HEADER[it] }) return null
            val settings = bytes.copyOfRange(HEADER_SIZE, HEADER_SIZE + SETTINGS_SIZE)
            return if (crc16(settings, 0, CHECKSUM) == settings.u16(CHECKSUM)) Libre2State(bytes, settings) else null
        }

        /** The first state of a sensor, from its memory. It has no start yet, see [started]. */
        fun initial(memory: Libre2Memory, warmupMinutes: Int, wearMinutes: Int): Libre2State {
            val s = ByteArray(SETTINGS_SIZE)
            s.putI32(8, 10368)
            s.putU16(STORAGE_DAYS, memory.factory.factoryDay)
            s.putU16(WARMUP_MINUTES, warmupMinutes)
            s.putU16(WEAR_MINUTES, wearMinutes)
            s.putU16(LOW, 70)
            s.putU16(HIGH, 240)
            s.putU16(TEMPERATURE_COEFFICIENT, 1045)
            s.putU16(MAXIMUM, 500)
            s.putU16(MINIMUM, 40)
            // Four limits that this decoding does not use.
            s.putU16(0x26, 500)
            s.putU16(0x28, 70)
            s.putU16(0x2a, 20)
            s.putU16(0x2c, -20)
            s[OPTIONS] = (2 or OPTION_EARLY_CORRECTION or OPTION_LATE_CORRECTION).toByte()
            for (i in 0 until 3) s.putFloat(ANCHORS + 4 * i, NO_ANCHOR)
            s.fill(0xff.toByte(), FACTORY_HISTORY, FACTORY_HISTORY + FACTORY_HISTORY_POINTS)
            s.putU16(ADC_UPPER, memory.factory.adcUpper)
            s.putU16(ADC_LOWER, memory.factory.adcLower)
            s.putU16(LAST_AGE, memory.lastAge)
            s.putU16(TEMPERATURE_REFERENCE_WORD, memory.factory.temperatureReference)
            s.putU16(FACTORY_OFFSET, memory.factory.index)
            s[CORRECTION_CODE] = memory.factory.correctionCode.toByte()
            s[AVERAGE_DELTA] = memory.factory.averageDelta.toByte()
            s[PEAK_DELTA] = memory.factory.peakDelta.toByte()
            s[FLAGS] = FLAG_DELAYED_HISTORY.toByte()
            for (i in 0 until TREND_RECORDS + HISTORY_RECORDS) s.putU16(TREND + 10 * i + 8, NO_VALUE)
            for (i in 0 until REPORTED_POINTS) {
                s.putU16(RESULT + RESULT_HISTORY + 10 * i + 2, MISSING)
                s.putU16(RESULT + RESULT_HISTORY + 10 * i + 4, 15 * (i + 1))
            }
            return Libre2State(ByteArray(STATE_SIZE).also { HEADER.copyInto(it) }, s)
        }

        /** An [initial] state after the start of the sensor: the factory values are fixed for its life. */
        fun started(initial: Libre2State, start: Int): Libre2State {
            val state = initial.copy()
            val s = state.settings
            // Days since 2013. A start before that is not real.
            val day = if (start.toUInt() > SECONDS_2010_TO_2013) (start.toUInt() - SECONDS_2010_TO_2013) / 86400u else 0u
            if (day != 0u) {
                val storageDays = storageDays(s.u16(STORAGE_DAYS), day * 86400u + UNIX_SECONDS_2013)
                val factory = factoryCoefficients(s.u16(FACTORY_OFFSET), storageDays, s.u8(CORRECTION_CODE))
                s.putI32(START, start)
                s.putU16(STORAGE_DAYS, storageDays)
                s.putFloat(FACTORY_OFFSET, factory.offset)
                s.putFloat(FACTORY_DIVISOR, factory.divisor)
            }
            return state
        }

        private const val SECONDS_2010_TO_2013 = 94694400u
        private const val UNIX_SECONDS_2013 = 1356998400u
    }
}

/** The seconds that a sensor runs, from its own clock. Its clock is not exact, and each type has its own correction. */
internal fun sensorElapsedSeconds(minute: Int, lastAge: Int, wearMinutes: Int): Int {
    if (lastAge == 0) return 0
    val clockDays = when (wearMinutes) {
        10 * MINUTES_PER_DAY    -> 10.36
        LIBRE_PLUS_WEAR_MINUTES -> 15.54
        21 * MINUTES_PER_DAY    -> 21.75
        30 * MINUTES_PER_DAY    -> 31.07
        else                    -> 14.5
    }
    val scale = clockDays * 24.0 * 60.0 / lastAge.toDouble()
    return floor(minute.toDouble() * scale * 1.0075 * 60.0 + 0.5).toLong().toInt()
}
