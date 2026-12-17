package app.aaps.plugins.source.libre2.nfc

import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.NfcV
import app.aaps.plugins.source.libre2.Libre2Log
import app.aaps.plugins.source.libre2.Libre2LogMarkers.ERROR
import app.aaps.plugins.source.libre2.Libre2LogMarkers.NFC
import app.aaps.plugins.source.libre2.Libre2LogMarkers.maskAddress
import app.aaps.plugins.source.libre2.Libre2Serial
import app.aaps.plugins.source.libre2.nativelib.Libre2Gen2
import app.aaps.plugins.source.libre2.nativelib.Libre2Native
import app.aaps.plugins.source.libre2.ports.AndroidLibre2Tag
import app.aaps.plugins.source.libre2.ports.Libre2SensorReader
import app.aaps.plugins.source.libre2.ports.Libre2Tag
import java.io.IOException

/** Data read from the sensor in one NFC scan. */
class NfcScan(
    val uid: ByteArray,
    val info: ByteArray,
    val generation: Int,
    val family: Int,
    val activationCommand: Int,
    val warmupMinutes: Int,
    val wearMinutes: Int,
    /** Plain FRAM, 344 bytes. */
    val fram: ByteArray,
    val activated: Boolean,
    val streaming: StreamingInfo?,
    /** True when the sensor is new and was not activated, because the user did not agree yet. */
    val needsActivation: Boolean = false
) {

    val sensorState: Int get() = fram[4].toInt() and 0xff
    val serial: String get() = Libre2Serial.short(if (generation == 2) 3 else family, uid)
}

class StreamingInfo(val address: String, val enableCode: Int, val provisioning: ByteArray?)

sealed class NfcFailure(message: String) : Exception(message) {
    class NotLibre : NfcFailure("Not a Libre sensor")
    class Unsupported(generation: Int) : NfcFailure("Sensor type $generation is not supported")
    class ReadFailed(step: String) : NfcFailure("NFC read failed: $step")
}

/**
 * Reads a Libre 2 / Libre 2 Plus sensor over NFC. Port of Juggluco AlgNfcV.java and Gen2.java.
 * All calls block and must run off the main thread, while the tag is still in the field.
 */
class Libre2Nfc(
    /** Gets the FRAM as the sensor sent it, before the decryption. For `Libre2Recorder` only. */
    private val onRawFram: ((uid: ByteArray, info: ByteArray, raw: ByteArray) -> Unit)? = null
) : Libre2SensorReader {

    /** See [Libre2SensorReader.scan]. */
    @Throws(NfcFailure::class, IOException::class)
    override fun scan(tag: Libre2Tag, enableStreaming: Boolean, allowActivation: Boolean, nowMillis: Long): NfcScan {
        val androidTag = (tag as? AndroidLibre2Tag)?.tag ?: throw NfcFailure.NotLibre()
        return scan(androidTag, enableStreaming, allowActivation, nowMillis)
    }

    @Throws(NfcFailure::class, IOException::class)
    private fun scan(tag: Tag, enableStreaming: Boolean, allowActivation: Boolean, nowMillis: Long): NfcScan {
        val nfc = NfcV.get(tag) ?: run {
            Libre2Log.e("$ERROR: NFC tag is not NfcV, not a Libre sensor")
            throw NfcFailure.NotLibre()
        }
        val uid = tag.id
        if (uid.size != 8) {
            Libre2Log.e("$ERROR: NFC uid has ${uid.size}b, not a Libre sensor")
            throw NfcFailure.NotLibre()
        }
        nfc.use {
            nfc.connect()
            val info = command(nfc, byteArrayOf(2, 0xA1.toByte(), 7))?.copyOfRange(1, 7) ?: run {
                // Every NFC-V tag has an 8 byte uid, so only this custom command tells a Libre sensor from another tag.
                // A sensor that did not answer it this time gets "read failed", so the user tries again.
                if (!libreMaker(uid)) {
                    Libre2Log.e("$ERROR: NFC tag does not answer the patch info command and is not from a Libre maker")
                    throw NfcFailure.NotLibre()
                }
                throw NfcFailure.ReadFailed("patch info")
            }
            val generation = Libre2Native.securityGeneration(info)
            val meta = Libre2Native.patchMetadata(info) ?: throw NfcFailure.Unsupported(generation)
            Libre2Log.i("$NFC: patch info gen=$generation family=${meta[0]} activationCommand=${meta[1]} warmup=${meta[2]}min wear=${meta[3]}min")
            if (generation != 1 && generation != 2) {
                Libre2Log.e("$ERROR: NFC sensor generation $generation is not supported")
                throw NfcFailure.Unsupported(generation)
            }

            var fram = readFram(nfc, uid, info, generation)
            Libre2Log.i("$NFC: FRAM read ${fram.size}b state=${fram[4].toInt() and 0xff}")
            var activated = false
            if (Libre2Native.needsActivation(fram) && !allowActivation) {
                Libre2Log.i("$NFC: new sensor, not activated: the user must agree first")
                return NfcScan(uid, info, generation, meta[0], meta[1], meta[2], meta[3], fram, activated = false, streaming = null, needsActivation = true)
            }
            if (Libre2Native.needsActivation(fram)) {
                Libre2Log.i("$NFC: new sensor, activating")
                val ok = if (generation == 2) activateGen2(nfc, uid) else activateGen1(nfc, uid, info, meta[1])
                if (!ok) {
                    Libre2Log.e("$ERROR: NFC activation failed")
                    throw NfcFailure.ReadFailed("activation")
                }
                Libre2Log.i("$NFC: sensor activated")
                activated = true
                fram = readFram(nfc, uid, info, generation)
            }
            val state = fram[4].toInt() and 0xff
            val streaming = if ((enableStreaming || activated) && state in 1..3) {
                if (generation == 2) enableStreamingGen2(nfc, uid) else enableStreamingGen1(nfc, uid, info, nowMillis)
            } else null
            when {
                streaming != null                               -> Libre2Log.i("$NFC: streaming enabled addr=${maskAddress(streaming.address)} provisioning=${streaming.provisioning?.size ?: 0}b")
                (enableStreaming || activated) && state in 1..3 -> Libre2Log.e("$ERROR: NFC enable streaming failed")
                else                                            -> Libre2Log.i("$NFC: streaming not changed (asked=$enableStreaming state=$state)")
            }
            return NfcScan(uid, info, generation, meta[0], meta[1], meta[2], meta[3], fram, activated, streaming)
        }
    }

    /**
     * True when the uid says that the chip is from a maker of Libre sensors. Android gives the uid with the lowest byte
     * first: byte 7 is 0xE0 (ISO 15693), byte 6 the IC maker code. 0x07 is Texas Instruments, the maker in older
     * Libre sensors, and 0x7A is the maker in the Libre 2 Plus (EU) sensor that was tested. Only used when the patch
     * info command got no answer: a sensor that answers it is read, whatever its maker code.
     */
    private fun libreMaker(uid: ByteArray): Boolean =
        uid[7] == 0xE0.toByte() && (uid[6] == 0x07.toByte() || uid[6] == 0x7A.toByte())

    private fun readFram(nfc: NfcV, uid: ByteArray, info: ByteArray, generation: Int): ByteArray =
        if (generation == 2) {
            readFramGen2(nfc, uid) ?: readFailed("FRAM", generation)
        } else {
            val raw = readBlocks(nfc) ?: readFailed("FRAM", generation)
            onRawFram?.invoke(uid, info, raw)
            Libre2Native.decryptFram(uid, info, raw) ?: readFailed("FRAM checksum", generation)
        }

    /** Plain block reads, at most 3 blocks per command. */
    private fun readBlocks(nfc: NfcV): ByteArray? {
        val out = ByteArray(FRAM_BLOCKS * BLOCK_BYTES)
        var block = 0
        while (block < FRAM_BLOCKS) {
            val count = minOf(3, FRAM_BLOCKS - block)
            val reply = command(nfc, byteArrayOf(2, 0x23, block.toByte(), (count - 1).toByte())) ?: return null
            if (reply.size < 1 + count * BLOCK_BYTES) return null
            System.arraycopy(reply, 1, out, block * BLOCK_BYTES, count * BLOCK_BYTES)
            block += count
        }
        return out
    }

    private fun activateGen1(nfc: NfcV, uid: ByteArray, info: ByteArray, activationCommand: Int): Boolean {
        val payload = Libre2Native.activationPayload(uid, info) ?: return false
        if (payload.isEmpty()) return false
        return command(nfc, byteArrayOf(2, activationCommand.toByte(), 7) + payload) != null
    }

    private fun enableStreamingGen1(nfc: NfcV, uid: ByteArray, info: ByteArray, nowMillis: Long): StreamingInfo? {
        val code = Libre2Native.algorithmNow(nowMillis)
        val payload = Libre2Native.enableStreamingPayload(uid, info, code) ?: return null
        val reply = command(nfc, byteArrayOf(2, 0xA1.toByte(), 7) + payload) ?: return null
        if (reply.size < 7) return null
        return StreamingInfo(Libre2Serial.macAddress(reply.copyOfRange(1, 7)), code, null)
    }

    // Gen 2 (Libre 2 Plus): every command needs an authenticated session.

    /** Returns the session and the filled request, or null. The caller must close the session. */
    private fun prepareGen2(nfc: NfcV, uid: ByteArray, gen2Command: Int): Pair<Int, ByteArray>? {
        val root = command(nfc, byteArrayOf(2, 0xA1.toByte(), uid[6], READ_ROOT_SLOT)) ?: return null
        if (root.size < 5) return null
        val rootSlot = (root[3].toInt() and 0xff) or ((root[4].toInt() and 0xff) shl 8)
        val challengeReply = command(nfc, byteArrayOf(2, 0xA1.toByte(), uid[6], READ_CHALLENGE)) ?: return null
        val challenge = challengeReply.copyOfRange(1, challengeReply.size)
        val session = Libre2Gen2.openSession(rootSlot, uid)
        if (session < 0) return null
        val request = Libre2Gen2.nfcAuth(session, gen2Command, challenge)
        if (request == null || request.size != AUTH_REQUEST_BYTES) {
            Libre2Gen2.closeSession(session)
            return null
        }
        request[0] = 2
        request[1] = 0xA1.toByte()
        request[2] = 7
        request[3] = gen2Command.toByte()
        return session to request
    }

    private fun readFramGen2(nfc: NfcV, uid: ByteArray): ByteArray? {
        val (session, request) = prepareGen2(nfc, uid, AUTHENTICATE_FRAM_READ) ?: return null
        try {
            val response = command(nfc, request) ?: return null
            if (!Libre2Gen2.acceptNfc(session, response.copyOfRange(1, response.size))) return null
            val encrypted = ByteArray(FRAM_BLOCKS * BLOCK_BYTES)
            var block = 0
            while (block < FRAM_BLOCKS) {
                val count = minOf(3, FRAM_BLOCKS - block)
                val bytes = count * BLOCK_BYTES
                val reply = command(nfc, byteArrayOf(2, 0xA1.toByte(), 7, READ_BLOCKS, block.toByte(), (count - 1).toByte())) ?: return null
                if (reply.size < BLOCK_REPLY_HEADER + bytes) return null
                System.arraycopy(reply, BLOCK_REPLY_HEADER, encrypted, block * BLOCK_BYTES, bytes)
                block += count
            }
            val plain = Libre2Gen2.decryptNfc(session, 0, FRAM_BLOCKS, encrypted) ?: return null
            return if (plain.size >= FRAM_BYTES) plain.copyOfRange(0, FRAM_BYTES) else null
        } finally {
            Libre2Gen2.closeSession(session)
        }
    }

    private fun activateGen2(nfc: NfcV, uid: ByteArray): Boolean {
        val (session, request) = prepareGen2(nfc, uid, ACTIVATE) ?: return false
        try {
            val response = transceive(nfc, request)
            if (response == null || response.isEmpty()) return false
            return Libre2Gen2.readNfcReply(session, response.copyOfRange(1, response.size), 5)?.size == 5
        } finally {
            Libre2Gen2.closeSession(session)
        }
    }

    private fun enableStreamingGen2(nfc: NfcV, uid: ByteArray): StreamingInfo? {
        val (session, request) = prepareGen2(nfc, uid, ENABLE_STREAMING) ?: return null
        try {
            val response = command(nfc, request) ?: return null
            val reply = Libre2Gen2.readNfcReply(session, response.copyOfRange(1, response.size), 9)
            if (reply == null || reply.size != 9) return null
            val meta = Libre2Gen2.exportMeta(session, 9)
            if (meta == null || meta.size != 9) return null
            val provisioning = ByteArray(12)
            System.arraycopy(meta, 0, provisioning, 0, 7)
            System.arraycopy(reply, 6, provisioning, 7, 3)
            System.arraycopy(meta, 7, provisioning, 10, 2)
            return StreamingInfo(Libre2Serial.macAddress(reply.copyOfRange(0, 6)), 0, provisioning)
        } finally {
            Libre2Gen2.closeSession(session)
        }
    }

    private fun readFailed(step: String, generation: Int): Nothing {
        Libre2Log.e("$ERROR: NFC $step read failed gen=$generation")
        throw NfcFailure.ReadFailed(step)
    }

    /** Sends a command and returns the full reply (status byte included), or null when it failed 5 times. */
    private fun command(nfc: NfcV, cmd: ByteArray): ByteArray? {
        repeat(RETRIES) {
            val reply = transceive(nfc, cmd)
            if (reply != null && reply.isNotEmpty() && (reply[0].toInt() and 1) == 0) return reply
            if (reply != null) Libre2Log.d("$NFC: cmd=0x${(cmd.getOrNull(1)?.toInt() ?: 0).and(0xff).toString(16)} error reply ${reply.size}b attempt=$it")
        }
        Libre2Log.w("$NFC: cmd=0x${(cmd.getOrNull(1)?.toInt() ?: 0).and(0xff).toString(16)} failed $RETRIES times")
        return null
    }

    private fun transceive(nfc: NfcV, cmd: ByteArray): ByteArray? =
        try {
            nfc.transceive(cmd)
        } catch (e: TagLostException) {
            throw IOException("Tag lost", e)
        } catch (e: IOException) {
            Libre2Log.w("$NFC: transceive failed cmd=0x${(cmd.getOrNull(1)?.toInt() ?: 0).and(0xff).toString(16)}: ${e.message}")
            null
        }

    private companion object {

        const val RETRIES = 5
        const val BLOCK_BYTES = 8
        const val FRAM_BLOCKS = 43
        const val FRAM_BYTES = FRAM_BLOCKS * BLOCK_BYTES
        const val AUTH_REQUEST_BYTES = 19
        const val BLOCK_REPLY_HEADER = 9
        const val ACTIVATE = 0x1b
        const val ENABLE_STREAMING = 0x1e
        const val AUTHENTICATE_FRAM_READ = 0x1f
        const val READ_CHALLENGE: Byte = 0x20
        const val READ_BLOCKS: Byte = 0x21
        const val READ_ROOT_SLOT: Byte = 0x22
    }
}
