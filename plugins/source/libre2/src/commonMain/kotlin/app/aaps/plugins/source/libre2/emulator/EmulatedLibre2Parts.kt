package app.aaps.plugins.source.libre2.emulator

import app.aaps.plugins.source.libre2.decoding.Libre2Result
import app.aaps.plugins.source.libre2.decoding.SENSOR_EPOCH_SECONDS
import app.aaps.plugins.source.libre2.decoding.i32
import app.aaps.plugins.source.libre2.decoding.putI32
import app.aaps.plugins.source.libre2.decoding.putU16
import app.aaps.plugins.source.libre2.decoding.u16
import app.aaps.plugins.source.libre2.nfc.NfcFailure
import app.aaps.plugins.source.libre2.nfc.NfcScan
import app.aaps.plugins.source.libre2.nfc.StreamingInfo
import app.aaps.plugins.source.libre2.ports.Libre2Algorithm
import app.aaps.plugins.source.libre2.ports.Libre2SensorReader
import app.aaps.plugins.source.libre2.ports.Libre2Tag

/** The emulated sensor in the NFC field: the tag a test gives to the Libre 2 screen. */
class EmulatedLibre2Tag(override val id: ByteArray) : Libre2Tag

/**
 * The emulator's own format between its parts, in place of the encrypted FRAM, frames and unlock. It is not the format
 * of a real sensor: the driver passes these bytes on to [EmulatedLibre2Algorithm] without reading them, as it does
 * with real ones and `Libre2Decoder`.
 */
internal object EmulatedLibre2Format {

    private const val FRAM_BYTES = 344
    private const val FRAME_BYTES = 46
    private const val FRAM_MAGIC = 0x4d45324c // "L2EM"
    private const val FRAME_MAGIC = 0x4645324c // "L2EF"
    private const val UNLOCK_MAGIC = 0x5545324c // "L2EU"

    /** Patch info of a Libre 2 (EU) sensor: 9D 08 30 01. */
    val INFO = byteArrayOf(0x9d.toByte(), 0x08, 0x30, 0x01, 0x00, 0x00)

    fun fram(uid: ByteArray, minute: Int, state: Int): ByteArray {
        val bytes = ByteArray(FRAM_BYTES)
        // The real FRAM has the sensor state at byte 4, and NfcScan reads it there.
        bytes[4] = state.toByte()
        write(bytes, 8, FRAM_MAGIC, uid, minute)
        return bytes
    }

    fun frame(uid: ByteArray, minute: Int): ByteArray {
        val bytes = ByteArray(FRAME_BYTES)
        write(bytes, 0, FRAME_MAGIC, uid, minute)
        return bytes
    }

    fun unlock(enableCode: Int, count: Int): ByteArray =
        ByteArray(12).apply {
            putI32(0, UNLOCK_MAGIC)
            putI32(4, enableCode)
            putI32(8, count)
        }

    /** The uid and the minute of a FRAM, or null when it is not one of the emulator's. */
    fun readFram(bytes: ByteArray): Pair<ByteArray, Int>? = read(bytes, 8, FRAM_MAGIC, FRAM_BYTES)

    fun readFrame(bytes: ByteArray): Pair<ByteArray, Int>? = read(bytes, 0, FRAME_MAGIC, FRAME_BYTES)

    /** The enable code and the count, or null. */
    fun readUnlock(bytes: ByteArray): Pair<Int, Int>? =
        if (bytes.size != 12 || bytes.i32(0) != UNLOCK_MAGIC) null else bytes.i32(4) to bytes.i32(8)

    private fun write(bytes: ByteArray, offset: Int, magic: Int, uid: ByteArray, minute: Int) {
        bytes.putI32(offset, magic)
        uid.copyInto(bytes, offset + 4)
        bytes.putU16(offset + 12, minute)
    }

    private fun read(bytes: ByteArray, offset: Int, magic: Int, size: Int): Pair<ByteArray, Int>? =
        if (bytes.size != size || bytes.i32(offset) != magic) null else bytes.copyOfRange(offset + 4, offset + 12) to bytes.u16(offset + 12)
}

/** The NFC reader of the emulator: a scan of the emulated sensor, if [Libre2Tag.id] is its uid. */
class EmulatedLibre2Reader(private val emulator: Libre2Emulator) : Libre2SensorReader {

    override suspend fun scan(tag: Libre2Tag, enableStreaming: Boolean, allowActivation: Boolean, nowMillis: Long): NfcScan {
        val answer = emulator.scan(tag.id, enableStreaming, allowActivation) ?: throw NfcFailure.NotLibre()
        return NfcScan(
            uid = answer.uid,
            info = EmulatedLibre2Format.INFO,
            generation = 1,
            family = Libre2Emulator.FAMILY,
            activationCommand = 0xA1,
            warmupMinutes = Libre2Emulator.WARMUP_MINUTES,
            wearMinutes = Libre2Emulator.WEAR_MINUTES,
            fram = EmulatedLibre2Format.fram(answer.uid, answer.minute, answer.state),
            activated = answer.activated,
            needsActivation = answer.needsActivation,
            streaming = answer.enableCode?.let { StreamingInfo(answer.address, it, null) }
        )
    }
}

/** The decoding of the emulator's format: what `Libre2Decoder` does for a real sensor. */
class EmulatedLibre2Algorithm(private val emulator: Libre2Emulator) : Libre2Algorithm {

    override fun processScan(info: ByteArray, fram: ByteArray, state: ByteArray?, nowMillis: Long, knownStart: Int): Libre2Result? {
        val (uid, minute) = EmulatedLibre2Format.readFram(fram) ?: return null
        val sensor = emulator.sensorFor(uid) ?: return null
        return result(sensor, minute, Libre2Emulator.historyOfScan(minute))
    }

    override fun processStream(uid: ByteArray, info: ByteArray, frame: ByteArray, state: ByteArray?, nowMillis: Long, plaintext: Boolean): Libre2Result? {
        val (frameUid, minute) = EmulatedLibre2Format.readFrame(frame) ?: return null
        if (!frameUid.contentEquals(uid)) return null
        val sensor = emulator.sensorFor(uid) ?: return null
        return result(sensor, minute, Libre2Emulator.historyOfFrame(minute))
    }

    override fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, enableCode: Int, count: Int): ByteArray =
        EmulatedLibre2Format.unlock(enableCode, count)

    private fun result(sensor: Libre2Emulator.Sensor, minute: Int, history: List<Int>): Libre2Result {
        val value = emulator.valueAt(sensor, minute)
        return Libre2Result(
            status = 0,
            start = sensor.startMs / 1000 - SENSOR_EPOCH_SECONDS,
            minute = minute,
            glucose = value ?: 0,
            quality = if (value == null) BAD else 0,
            rateHundredths = 0,
            rateQuality = 1,
            trend = if (value == null) 0 else 3,
            history = history.map { m ->
                val v = emulator.valueAt(sensor, m)
                Libre2Result.HistoryPoint(m, if (v == null) BAD else 0, v ?: 0)
            },
            state = STATE
        )
    }

    private companion object {

        const val BAD = 0x8000
        val STATE = byteArrayOf(1)
    }
}
