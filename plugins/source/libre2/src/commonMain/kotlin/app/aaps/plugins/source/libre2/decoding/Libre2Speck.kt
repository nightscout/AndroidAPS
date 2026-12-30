/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/gen2/protocol.c` of Juggluco,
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

/** The block cipher of a Gen 2 sensor: Speck with blocks of 64 bits and a [key] of 128 bits. */
internal class Libre2Speck(key: ByteArray) {

    private val roundKeys = IntArray(ROUNDS)

    init {
        var current = key.i32(0)
        val words = intArrayOf(key.i32(4), key.i32(8), key.i32(12))
        for (round in 0 until ROUNDS) {
            roundKeys[round] = current
            val next = (words[round % 3].rotateRight(8) + current) xor round
            words[round % 3] = next
            current = current.rotateLeft(3) xor next
        }
    }

    fun encryptBlock(block: ByteArray): ByteArray {
        var left = block.i32(4)
        var right = block.i32(0)
        for (roundKey in roundKeys) {
            left = (left.rotateRight(8) + right) xor roundKey
            right = right.rotateLeft(3) xor left
        }
        val out = ByteArray(BLOCK_SIZE)
        out.putI32(0, right)
        out.putI32(4, left)
        return out
    }

    /**
     * Encrypts or decrypts, both are the same. The first byte of the nonce is the counter of the blocks, it starts at that of
     * [nonce]. After 256 blocks it starts again from 0.
     */
    fun crypt(nonce: ByteArray, input: ByteArray): ByteArray {
        val counter = nonce.copyOf()
        val out = ByteArray(input.size)
        for (at in input.indices step BLOCK_SIZE) {
            val key = encryptBlock(counter)
            for (i in at until minOf(at + BLOCK_SIZE, input.size)) out[i] = (input.u8(i) xor key.u8(i - at)).toByte()
            counter[0]++
        }
        return out
    }

    /** The checksum with a key (CMAC) of [message]. */
    private fun mac(message: ByteArray): ByteArray {
        val rest = message.size % BLOCK_SIZE
        var lastKey = doubled(encryptBlock(ByteArray(BLOCK_SIZE)))
        val padded = if (rest == 0) message else {
            lastKey = doubled(lastKey)
            message + ByteArray(BLOCK_SIZE - rest).also { it[0] = 0x80.toByte() }
        }
        var block = ByteArray(BLOCK_SIZE)
        for (at in padded.indices step BLOCK_SIZE) {
            for (i in block.indices) block[i] = (block.u8(i) xor padded.u8(at + i)).toByte()
            if (at + BLOCK_SIZE == padded.size) for (i in block.indices) block[i] = (block.u8(i) xor lastKey.u8(i)).toByte()
            block = encryptBlock(block)
        }
        return block
    }

    /** A new key of 16 bytes, made from this one, a [label] and a [context]. */
    fun derivedKey(label: String, context: ByteArray): ByteArray {
        // A zero ends the label. The last two bytes are the size of the new key in bits.
        val message = label.encodeToByteArray() + 0 + context + KEY_BITS
        return mac(byteArrayOf(1) + message) + mac(byteArrayOf(2) + message)
    }

    companion object {

        const val BLOCK_SIZE = 8
        private const val ROUNDS = 27
        private val KEY_BITS = byteArrayOf(128.toByte(), 0)

        /** One bit to the left, as a number with the highest byte first. */
        private fun doubled(block: ByteArray): ByteArray {
            val out = ByteArray(BLOCK_SIZE) { i -> (block.u8(i) shl 1 or if (i < BLOCK_SIZE - 1) block.u8(i + 1) shr 7 else 0).toByte() }
            if (block[0] < 0) out[BLOCK_SIZE - 1] = (out.u8(BLOCK_SIZE - 1) xor 0x1b).toByte()
            return out
        }
    }
}
