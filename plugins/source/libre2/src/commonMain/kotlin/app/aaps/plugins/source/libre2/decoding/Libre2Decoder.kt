/*
 * This file is part of AndroidAPS. It is a Kotlin port of `libre2_imp/backend.cpp` of Juggluco,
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

import app.aaps.plugins.source.libre2.ports.Libre2Algorithm

/** 2010-01-01 00:00:00 UTC in unix seconds. The sensor code counts its seconds from here. */
const val SENSOR_EPOCH_SECONDS = 1262304000L

/** The seconds of the sensor code for a phone time. */
fun sensorSeconds(millis: Long): Int = (millis / 1000 - SENSOR_EPOCH_SECONDS).toInt()

/**
 * The decoding of a Libre 2 sensor: its memory, the frames of its stream, and the commands of a Gen 1 sensor. The login of a
 * Gen 2 sensor is in [Libre2Gen2Session].
 *
 * It keeps nothing between two calls: the state goes in and comes out. Bytes of a wrong length give null, they never throw.
 */
object Libre2Decoder : Libre2Algorithm {

    /** 0 = Libre 1, 1 = Libre 2 Gen 1, 2 = Libre 2 Gen 2 (Libre 2 Plus), -1 = unknown. */
    fun securityGeneration(info: ByteArray): Int = if (info.size == PATCH_INFO_SIZE) generationOf(sensorType(info)) else -1

    fun patchMetadata(info: ByteArray): Libre2PatchMetadata? = if (info.size == PATCH_INFO_SIZE) metadataOf(info) else null

    /** Decrypts the memory when its type needs that. Returns the plain 344 bytes, or null when a checksum is wrong. */
    fun decryptFram(uid: ByteArray, info: ByteArray, fram: ByteArray): ByteArray? {
        if (uid.size != UID_SIZE || info.size != PATCH_INFO_SIZE || fram.size != FRAM_SIZE) return null
        val type = sensorType(info)
        val plain = when {
            classicPayloadCipher(type) -> cryptFram(uid, info, fram)
            encryptedScanOnly(type)    -> cryptFram(uid, info, fram, us14Day = true)
            else                       -> fram.copyOf()
        }
        return plain.takeIf { readMemory(it).valid }
    }

    /** True for the plain memory of a new sensor, that was never started. */
    fun needsActivation(fram: ByteArray): Boolean {
        if (fram.size != FRAM_SIZE || fram.u8(4) != 1) return false
        val memory = readMemory(fram)
        return memory.valid && memory.age == 0
    }

    fun activationPayload(uid: ByteArray, info: ByteArray): ByteArray? = when {
        uid.size != UID_SIZE || info.size != PATCH_INFO_SIZE -> null
        metadataOf(info).activationCommand == 0xa1           -> signedActivationPayload(uid)
        else                                                 -> byteArrayOf(0xc2.toByte(), 0xad.toByte(), 0x75, 0x21)
    }

    /** Gen 1 only. [code] is the time of the scan that enables the streaming, see [sensorSeconds]. */
    fun enableStreamingPayload(uid: ByteArray, info: ByteArray, code: Int): ByteArray? =
        if (uid.size == UID_SIZE && securityGeneration(info) == 1) enableStreamingCommand(uid, info, code) else null

    override fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, enableCode: Int, count: Int): ByteArray? =
        if (uid.size == UID_SIZE && securityGeneration(info) == 1) streamingUnlockCommand(uid, info, enableCode, count) else null

    /**
     * Without a state and without a [knownStart] (0) there is no glucose yet: the result has only the first state, and the start
     * that the clock of the sensor gives.
     */
    override fun processScan(info: ByteArray, fram: ByteArray, state: ByteArray?, nowMillis: Long, knownStart: Int): Libre2Result? {
        if (info.size != PATCH_INFO_SIZE || fram.size != FRAM_SIZE) return null
        val memory = readMemory(fram, libre1 = securityGeneration(info) == 0)
        if (!memory.valid || !memory.readable) return null
        val now = sensorSeconds(nowMillis)
        val metadata = metadataOf(info)
        if ((state == null || state.isEmpty()) && knownStart == 0) {
            val start = now - sensorElapsedSeconds(memory.age, memory.lastAge, nominalWearMinutes(fram.u8(TYPE_IN_FRAM)))
            return firstResult(Libre2State.initial(memory, metadata.warmupMinutes, metadata.wearMinutes), start)
        }
        val previous = usableState(state, metadata) ?: run {
            if (knownStart == 0 || now.toUInt() < knownStart.toUInt()) return null
            Libre2State.started(Libre2State.initial(memory, metadata.warmupMinutes, metadata.wearMinutes), knownStart)
        }
        return calculateScan(memory, previous, now)?.let(::resultOf)
    }

    /** A Gen 2 frame is decrypted by its [Libre2Gen2Session] first, and comes with [plaintext] true. */
    override fun processStream(uid: ByteArray, info: ByteArray, frame: ByteArray, state: ByteArray?, nowMillis: Long, plaintext: Boolean): Libre2Result? {
        if (uid.size != UID_SIZE || info.size != PATCH_INFO_SIZE || frame.size != FRAME_SIZE) return null
        val generation = securityGeneration(info)
        if (generation == 0) return null
        val previous = usableState(state, metadataOf(info)) ?: return null
        val plain = frame.copyOfRange(FRAME_SIZE - PAYLOAD_SIZE, FRAME_SIZE)
        val encrypted = !plaintext && classicPayloadCipher(sensorType(info)) && (generation == 1 || !payloadValid(plain))
        val payload = if (encrypted) decryptFrame(uid, frame) ?: return null else plain
        return calculateFrame(payload, previous, sensorSeconds(nowMillis))?.let(::resultOf)
    }

    /**
     * The state holds no uid, so this cannot see whether the state is of this sensor. `Libre2SensorStore` makes sure of that:
     * it has one state file for each sensor.
     */
    private fun usableState(state: ByteArray?, metadata: Libre2PatchMetadata): Libre2State? =
        state?.let { Libre2State.read(it) }?.takeIf { it.start != 0 && it.nominalWearMinutes == metadata.wearMinutes }

    private fun firstResult(state: Libre2State, start: Int): Libre2Result = Libre2Result(
        status = 1, start = start.toUInt().toLong(), minute = 0, glucose = 0, quality = NO_VALUE, rateHundredths = 0, rateQuality = 1, trend = 0,
        history = emptyList(), state = state.toBytes()
    )

    private fun resultOf(state: Libre2State): Libre2Result {
        val s = state.settings
        val at = Libre2State.RESULT
        return Libre2Result(
            status = 0,
            start = state.start.toUInt().toLong(),
            minute = s.u16(at + Libre2State.RESULT_MINUTE),
            glucose = s.u16(at + Libre2State.RESULT_GLUCOSE),
            quality = s.u16(at + Libre2State.RESULT_QUALITY),
            rateHundredths = s.u16(at + Libre2State.RESULT_RATE).signed16(),
            rateQuality = s.u16(at + Libre2State.RESULT_RATE_QUALITY),
            trend = s.i32(at + Libre2State.RESULT_ARROW),
            history = state.reportedHistory().take(s.u16(at + Libre2State.RESULT_HISTORY_COUNT))
                .map { Libre2Result.HistoryPoint(it.minute, it.quality, it.glucose) },
            state = state.toBytes(),
            minutesAfterEnd = s.u16(at + Libre2State.RESULT_MINUTES_AFTER_END)
        )
    }

    private const val TYPE_IN_FRAM = 0x142
}
