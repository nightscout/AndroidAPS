/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/processing/eu_crypto.hpp` of Juggluco,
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
 * The cipher of the memory and the frames of a Gen 1 sensor, and the commands that are signed with it. A key is made of
 * four words of 16 bits. Known before Juggluco from LibreTools (ivalkou) and DiaBLE (gui-dos).
 */

internal const val UID_SIZE = 8
internal const val FRAM_SIZE = 344
internal const val FRAME_SIZE = 46

/** The plain bytes of a frame: all but the first two, which are the nonce. */
internal const val PAYLOAD_SIZE = 44

private fun shift(word: Int): Int = (word shr 2) xor (if (word and 1 != 0) 0x6860 else 0) xor (if (word and 2 != 0) 0xa0c5 else 0)

internal fun cryptoRound(words: IntArray): IntArray {
    val r = IntArray(8)
    for (i in 0 until 4) r[i] = shift(if (i == 0) words[0] else r[i - 1]) xor words[3 - i]
    r[4] = shift(r[3])
    for (i in 5 until 8) r[i] = shift(r[i - 1] xor r[i - 5])
    return intArrayOf(r[3] xor r[7], r[2] xor r[6], r[1] xor r[5], r[0] xor r[4])
}

private fun seed(uid: ByteArray, x: Int, y: Int): IntArray =
    intArrayOf((uid.u16(4) + x + y).low16(), uid.u16(2), (uid.u16(0) + 2 * x).low16(), 0x241a xor 0x14c6)

private fun seed(uid: ByteArray, words: IntArray): IntArray =
    intArrayOf((uid.u16(4) + words[0]).low16(), (uid.u16(2) + words[1]).low16(), (uid.u16(0) + words[2]).low16(), (words[3] + 0x14c6).low16())

private fun bytesOf(words: IntArray): ByteArray = ByteArray(2 * words.size).also { out -> words.forEachIndexed { i, word -> out.putU16(2 * i, word) } }

/** The four bytes that prove to the sensor that a command is allowed. */
private fun commandSignature(uid: ByteArray, command: Int, argument: Int): ByteArray {
    val words = cryptoRound(seed(uid, command, argument))
    return bytesOf(intArrayOf(words[0] xor 0x4163, words[1] xor 0x4344))
}

/**
 * Encrypts or decrypts the memory of a sensor: both are the same. The US sensor that can only be scanned ([us14Day]) has
 * a fixed key for its first and last blocks, and uses the word of the patch info as it is.
 */
internal fun cryptFram(uid: ByteArray, info: ByteArray, input: ByteArray, us14Day: Boolean = false): ByteArray {
    val patchWord = info.u16(4)
    val out = ByteArray(FRAM_SIZE)
    for (block in 0 until 43) {
        val argument = when {
            !us14Day                 -> patchWord xor 0x44
            block < 3 || block >= 40 -> 0xcadc
            else                     -> patchWord
        }
        val key = bytesOf(cryptoRound(seed(uid, block, argument)))
        for (j in 0 until 8) out[8 * block + j] = (input.u8(8 * block + j) xor key.u8(j)).toByte()
    }
    return out
}

internal fun signedActivationPayload(uid: ByteArray): ByteArray = byteArrayOf(0x1b) + commandSignature(uid, 0x1b, 0x1b6a)

private fun enableSignature(uid: ByteArray, info: ByteArray, unlockCode: Int): ByteArray =
    commandSignature(uid, 0x1e, unlockCode.low16() xor info.u16(4))

internal fun enableStreamingCommand(uid: ByteArray, info: ByteArray, unlockCode: Int): ByteArray {
    val out = ByteArray(5)
    out[0] = 0x1e
    out.putI32(1, unlockCode)
    return out + enableSignature(uid, info, unlockCode)
}

/** The bytes that open a Bluetooth link. The sensor uses only the lowest 16 bits of [unlockCount]. */
internal fun streamingUnlockCommand(uid: ByteArray, info: ByteArray, unlockCode: Int, unlockCount: Int): ByteArray {
    val activation = commandSignature(uid, 0x1b, 0x1b6a)
    val enable = enableSignature(uid, info, unlockCode)
    val time = unlockCode + unlockCount.low16()
    val timeBytes = ByteArray(4).also { it.putI32(0, time) }
    val middle = bytesOf(
        cryptoRound(
            seed(
                uid,
                intArrayOf(enable.u16(0) xor timeBytes.u16(2), activation.u16(0), enable.u16(2) xor timeBytes.u16(0), activation.u16(2))
            )
        )
    )
    val checksums = intArrayOf(
        crc16(UNLOCK_START + middle.copyOfRange(0, 2)),
        crc16(middle, 2, 8),
        crc16(activation + enable.copyOfRange(0, 2)),
        crc16(enable.copyOfRange(2, 4) + timeBytes)
    )
    return timeBytes + bytesOf(cryptoRound(seed(uid, checksums)))
}

private val UNLOCK_START = byteArrayOf(0xc1.toByte(), 0xc4.toByte(), 0xc3.toByte(), 0xc0.toByte(), 0xd4.toByte(), 0xe1.toByte(), 0xe7.toByte(), 0xba.toByte())

internal fun frameKey(uid: ByteArray, nonce: Int): ByteArray {
    val signature = commandSignature(uid, 0x1b, 0x1b6a)
    val x = (signature.u16(0) xor signature.u16(2)) or 0x63
    var words = cryptoRound(seed(uid, x, nonce xor 0x63))
    var key = ByteArray(0)
    repeat(8) {
        key += bytesOf(words)
        words = cryptoRound(words)
    }
    return key
}

/** The plain bytes of a frame of [FRAME_SIZE] bytes, or null when their checksum is wrong. */
internal fun decryptFrame(uid: ByteArray, frame: ByteArray): ByteArray? {
    val key = frameKey(uid, frame.u16(0))
    val plain = ByteArray(PAYLOAD_SIZE) { (frame.u8(it + 2) xor key.u8(it)).toByte() }
    return plain.takeIf(::payloadValid)
}

/** True when the last two of the plain bytes of a frame are the checksum of the others. */
internal fun payloadValid(payload: ByteArray): Boolean = crc16(payload, 0, PAYLOAD_SIZE - 2) == payload.u16(PAYLOAD_SIZE - 2)
