/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/processing/persistent_state.hpp` of Juggluco,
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
 * Numbers in the bytes of a sensor, lowest byte first. The words of a sensor have 16 bits without a sign, so they are
 * kept in an Int from 0 to 65535.
 */

internal fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xff

internal fun ByteArray.u16(at: Int): Int = u8(at) or (u8(at + 1) shl 8)

internal fun ByteArray.i32(at: Int): Int = u16(at) or (u16(at + 2) shl 16)

internal fun ByteArray.float(at: Int): Float = Float.fromBits(i32(at))

internal fun ByteArray.putU16(at: Int, value: Int) {
    this[at] = value.toByte()
    this[at + 1] = (value shr 8).toByte()
}

internal fun ByteArray.putI32(at: Int, value: Int) {
    putU16(at, value)
    putU16(at + 2, value shr 16)
}

internal fun ByteArray.putFloat(at: Int, value: Float) = putI32(at, value.toRawBits())

/** The lowest 16 bits, as a number without a sign. */
internal fun Int.low16(): Int = this and 0xffff

/** The lowest 16 bits, as a number with a sign. */
internal fun Int.signed16(): Int = toShort().toInt()

/** The checksum of the sensor over the bytes from [from] to before [to]: CRC-16 0x8408, starts at 0xffff, bits reversed. */
internal fun crc16(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): Int {
    var crc = 0xffff
    for (i in from until to) crc = crcStep(crc, bytes.u8(i))
    return reversedBits(crc)
}

internal fun crcStep(crc: Int, byte: Int): Int {
    var next = crc xor byte
    repeat(8) { next = (next shr 1) xor (if (next and 1 != 0) 0x8408 else 0) }
    return next
}

internal fun reversedBits(word: Int): Int {
    var result = 0
    for (bit in 0 until 16) if (word shr bit and 1 != 0) result = result or (0x8000 shr bit)
    return result
}

/** Rounds as `lround` in C: a half goes away from zero. `roundToInt()` takes a half up, so -2.5 would give -2. */
internal fun roundHalfAway(value: Float): Long {
    val wide = value.toDouble()
    return if (wide < 0) -floor(-wide + 0.5).toLong() else floor(wide + 0.5).toLong()
}
