/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/gen2/protocol.c` and `libre2_imp/gen2/legacy.cpp` of Juggluco,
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

import app.aaps.core.utils.crypto.CryptoRandom

/**
 * One login to a Gen 2 sensor (Libre 2 Plus), over NFC or over Bluetooth. Both sides prove that they know the key of the
 * sensor: each sends random bytes, and the other one must send them back encrypted.
 *
 * First [nfcRequest] or [bleRequest]. Then the answer of the sensor goes to [acceptNfc] or [acceptBle], after which the data
 * can be decrypted, or to [readNfcReply] when the command has a short answer and no data.
 */
class Libre2Gen2Session private constructor(private val rootSlot: Int, sensorKey: ByteArray, private val random: (size: Int) -> ByteArray) {

    private val sensorCipher = Libre2Speck(sensorKey)
    private var streamPrefix = ByteArray(4)
    private var salt = ByteArray(3)
    private var counter = 0
    private var sensorRandom = ByteArray(RANDOM_SIZE)
    private var hostRandom = ByteArray(RANDOM_SIZE)
    private var nfcEpoch = ByteArray(2)

    /** Null until the sensor accepted the login. */
    private var dataCipher: Libre2Speck? = null
    private var nfcNonce = ByteArray(Libre2Speck.BLOCK_SIZE)

    /** The 19 bytes that ask for [command], with the first four free for the NFC command. Null when the [challenge] is wrong. */
    fun nfcRequest(command: Int, challenge: ByteArray): ByteArray? {
        if (challenge.size != NFC_CHALLENGE_SIZE || !checksumMatches(challenge)) return null
        sensorRandom = challenge.copyOfRange(0, 7)
        counter = challenge.i32(7)
        salt = challenge.copyOfRange(14, 17)
        streamPrefix = challenge.copyOfRange(17, 21)
        nfcEpoch = challenge.copyOfRange(21, 23)
        return ByteArray(3) + request(command, ble = false, ByteArray(0))
    }

    /** The 19 bytes of the login over Bluetooth. [provisioning] is what the sensor gave when the streaming was enabled over NFC. */
    fun bleRequest(command: Int, provisioning: ByteArray, challenge: ByteArray): ByteArray? {
        if (provisioning.size < BLE_PROVISIONING_SIZE || challenge.size != BLE_CHALLENGE_SIZE) return null
        streamPrefix = provisioning.copyOfRange(0, 4)
        salt = provisioning.copyOfRange(4, 7)
        sensorRandom = challenge.copyOfRange(0, 7)
        counter = challenge.i32(7)
        return request(command, ble = true, provisioning.copyOfRange(7, BLE_PROVISIONING_SIZE))
    }

    private fun request(command: Int, ble: Boolean, extra: ByteArray): ByteArray {
        hostRandom = random(RANDOM_SIZE)
        val plain = hostRandom + command.inv().toByte() + extra + sensorRandom
        return byteArrayOf(command.toByte()) + sensorCipher.crypt(loginNonce(ble, 0), plain)
    }

    private fun loginNonce(ble: Boolean, step: Int): ByteArray {
        val nonce = byteArrayOf(0, salt[0], salt[1], (salt.u8(2) and 0x7f or if (ble) 0x80 else 0).toByte(), 0, 0, 0, 0)
        nonce.putI32(4, counter + step)
        return nonce
    }

    /** True when the sensor proved that it knows the key. An answer that is not accepted changes nothing. */
    fun acceptNfc(response: ByteArray): Boolean = accept(withoutNfcHeader(response), ble = false)

    /** See [acceptNfc]. */
    fun acceptBle(response: ByteArray): Boolean = accept(response, ble = true)

    private fun accept(response: ByteArray?, ble: Boolean): Boolean {
        if (response == null || response.size != ACCEPT_SIZE + CHECKSUM_SIZE) return false
        val plain = sensorCipher.crypt(loginNonce(ble, 1), response.copyOf(ACCEPT_SIZE))
        if (!plain.copyOf(RANDOM_SIZE).contentEquals(hostRandom)) return false
        dataCipher = Libre2Speck(Libre2Speck(SESSION_ROOTS[rootSlot - 1]).derivedKey("ADC_*SpecKpatch#", plain.copyOfRange(RANDOM_SIZE, ACCEPT_SIZE)))
        nfcNonce = dataNonce(ble, if (ble) ByteArray(2) else nfcEpoch)
        return true
    }

    private fun dataNonce(ble: Boolean, end: ByteArray): ByteArray {
        val nonce = ByteArray(2) + streamPrefix + end
        nonce[5] = (nonce.u8(5) and 0x7f or if (ble) 0x80 else 0).toByte()
        return nonce
    }

    /** The [size] bytes that the sensor answers to a command, or null when the answer is not from it. */
    fun readNfcReply(response: ByteArray, size: Int): ByteArray? {
        val end = RANDOM_SIZE + size
        val encrypted = withoutNfcHeader(response) ?: return null
        if (encrypted.size != end + RANDOM_SIZE + CHECKSUM_SIZE) return null
        val plain = sensorCipher.crypt(loginNonce(ble = false, 1), encrypted.copyOf(end + RANDOM_SIZE))
        val fromSensor = plain.copyOf(RANDOM_SIZE).contentEquals(sensorRandom) && plain.copyOfRange(end, end + RANDOM_SIZE).contentEquals(hostRandom)
        return if (fromSensor) plain.copyOfRange(RANDOM_SIZE, end) else null
    }

    /** The 9 bytes of this login that a later login over Bluetooth needs. */
    fun metadata(): ByteArray = streamPrefix + salt + byteArrayOf(rootSlot.toByte(), (rootSlot shr 8).toByte())

    /** Decrypts [count] blocks of the sensor memory. Null when there is no login or when bytes are missing. */
    fun decryptNfc(firstBlock: Int, count: Int, encrypted: ByteArray): ByteArray? {
        val cipher = dataCipher ?: return null
        if (count <= 0 || encrypted.size < count * Libre2Speck.BLOCK_SIZE) return null
        val out = ByteArray(count * Libre2Speck.BLOCK_SIZE)
        for (block in 0 until count) {
            val at = block * Libre2Speck.BLOCK_SIZE
            val nonce = nfcNonce.copyOf()
            nonce[1] = (firstBlock + block).toByte()
            cipher.crypt(nonce, encrypted.copyOfRange(at, at + Libre2Speck.BLOCK_SIZE)).copyInto(out, at)
        }
        return out
    }

    /** Decrypts a frame of the stream. Its first two bytes are a number that is not encrypted. */
    fun decryptBle(frame: ByteArray): ByteArray? {
        val cipher = dataCipher ?: return null
        if (frame.size < FRAME_SIZE) return null
        val number = frame.copyOf(2)
        return number + cipher.crypt(dataNonce(ble = true, number), frame.copyOfRange(2, frame.size))
    }

    companion object {

        private const val RANDOM_SIZE = 7
        private const val NFC_CHALLENGE_SIZE = 25
        private const val BLE_CHALLENGE_SIZE = 14
        private const val BLE_PROVISIONING_SIZE = 10
        private const val NFC_HEADER_SIZE = 8
        private const val ACCEPT_SIZE = 23
        private const val CHECKSUM_SIZE = 2

        private val SENSOR_ROOTS = arrayOf(
            intArrayOf(0xa1, 0xaa, 0x73, 0x8f, 0x0c, 0xf7, 0x58, 0x01, 0xa1, 0x6d, 0xd4, 0xf7, 0x90, 0x6e, 0x97, 0x2a).toBytes(),
            intArrayOf(0x3c, 0xe8, 0xbd, 0xbb, 0x8c, 0xb3, 0x0a, 0x48, 0xa7, 0xd6, 0x93, 0xf7, 0xb7, 0x2e, 0xec, 0x6c).toBytes()
        )
        private val SESSION_ROOTS = arrayOf(
            intArrayOf(0xe8, 0x2f, 0x8f, 0xc3, 0x21, 0x99, 0x56, 0x3c, 0xfd, 0xa8, 0x0c, 0x7f, 0x6c, 0x2a, 0x67, 0x21).toBytes(),
            intArrayOf(0x4e, 0x28, 0x73, 0xbd, 0x16, 0xc5, 0x4a, 0xdc, 0xe0, 0x38, 0xea, 0xd5, 0xb2, 0x5b, 0x68, 0xa3).toBytes()
        )

        private fun IntArray.toBytes(): ByteArray = ByteArray(size) { this[it].toByte() }

        /**
         * A session for the sensor with this [uid]. [rootSlot] says which of the two known root keys the sensor uses. Null when it
         * is neither of them.
         */
        fun open(rootSlot: Int, uid: ByteArray, random: (size: Int) -> ByteArray = CryptoRandom::nextBytes): Libre2Gen2Session? {
            if (rootSlot !in 1..SENSOR_ROOTS.size || uid.size < 2) return null
            // The last two bytes of the uid name the maker. They are not part of the key.
            return Libre2Gen2Session(rootSlot, Libre2Speck(SENSOR_ROOTS[rootSlot - 1]).derivedKey("ADC_*SpeckPatch#", uid.copyOf(uid.size - 2)), random)
        }

        private fun withoutNfcHeader(response: ByteArray): ByteArray? =
            if (response.size < NFC_HEADER_SIZE + CHECKSUM_SIZE) null
            else response.copyOfRange(NFC_HEADER_SIZE, response.size).takeIf(::checksumMatches)

        /** The last two bytes are the checksum of the others. */
        private fun checksumMatches(bytes: ByteArray): Boolean =
            evenCrc16(bytes.copyOf(bytes.size - CHECKSUM_SIZE)) == bytes.u16(bytes.size - CHECKSUM_SIZE)
    }
}

/** The checksum of the Gen 2 messages: [crc16], with a zero behind an odd number of bytes. */
internal fun evenCrc16(bytes: ByteArray): Int = crc16(if (bytes.size % 2 == 0) bytes else bytes + 0)
