package app.aaps.plugins.source.libre2.nfc

import app.aaps.plugins.source.libre2.Libre2Log
import app.aaps.plugins.source.libre2.Libre2LogMarkers.ERROR
import app.aaps.plugins.source.libre2.Libre2LogMarkers.NFC
import app.aaps.plugins.source.libre2.Libre2LogMarkers.maskAddress
import app.aaps.plugins.source.libre2.Libre2Serial
import app.aaps.plugins.source.libre2.decoding.Libre2Decoder
import app.aaps.plugins.source.libre2.decoding.Libre2Gen2Session
import app.aaps.plugins.source.libre2.decoding.sensorSeconds
import app.aaps.plugins.source.libre2.ports.Libre2NfcLink
import app.aaps.plugins.source.libre2.ports.Libre2NfcTag
import app.aaps.plugins.source.libre2.ports.Libre2SensorReader
import app.aaps.plugins.source.libre2.ports.Libre2Tag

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

sealed class NfcFailure(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NotLibre : NfcFailure("Not a Libre sensor")
    class Unsupported(generation: Int) : NfcFailure("Sensor type $generation is not supported")
    class ReadFailed(step: String, cause: Throwable? = null) : NfcFailure("NFC read failed: $step", cause)

    /** The phone moved away from the sensor. Nothing more can be sent to it. */
    class TagLost(cause: Throwable? = null) : NfcFailure("Tag lost", cause)
}

/**
 * Reads a Libre 2 / Libre 2 Plus sensor over NFC. Port of Juggluco AlgNfcV.java and Gen2.java.
 * The phone only carries the bytes ([Libre2NfcTag]): each command and what its answer means is here.
 */
class Libre2Nfc(
    /** Gets the FRAM as the sensor sent it, before the decryption. For `Libre2Recorder` only. */
    private val onRawFram: ((uid: ByteArray, info: ByteArray, raw: ByteArray) -> Unit)? = null
) : Libre2SensorReader {

    /** See [Libre2SensorReader.scan]. */
    override suspend fun scan(tag: Libre2Tag, enableStreaming: Boolean, allowActivation: Boolean, nowMillis: Long): NfcScan {
        val nfcTag = tag as? Libre2NfcTag ?: throw NfcFailure.NotLibre()
        val uid = tag.id
        if (uid.size != 8) {
            Libre2Log.e("$ERROR: NFC uid has ${uid.size}b, not a Libre sensor")
            throw NfcFailure.NotLibre()
        }
        return nfcTag.connected { nfc ->
            val info = command(nfc, byteArrayOf(2, 0xA1.toByte(), 7))?.copyOfRange(1, 7) ?: run {
                // Every NFC-V tag has an 8 byte uid, so only this custom command tells a Libre sensor from another tag.
                // A sensor that did not answer it this time gets "read failed", so the user tries again.
                if (!libreMaker(uid)) {
                    Libre2Log.e("$ERROR: NFC tag does not answer the patch info command and is not from a Libre maker")
                    throw NfcFailure.NotLibre()
                }
                throw NfcFailure.ReadFailed("patch info")
            }
            val generation = Libre2Decoder.securityGeneration(info)
            val meta = Libre2Decoder.patchMetadata(info) ?: throw NfcFailure.Unsupported(generation)
            Libre2Log.i("$NFC: patch info gen=$generation family=${meta.family} activationCommand=${meta.activationCommand} warmup=${meta.warmupMinutes}min wear=${meta.wearMinutes}min")
            if (generation != 1 && generation != 2) {
                Libre2Log.e("$ERROR: NFC sensor generation $generation is not supported")
                throw NfcFailure.Unsupported(generation)
            }

            var fram = readFram(nfc, uid, info, generation)
            Libre2Log.i("$NFC: FRAM read ${fram.size}b state=${fram[4].toInt() and 0xff}")
            var activated = false
            if (Libre2Decoder.needsActivation(fram) && !allowActivation) {
                Libre2Log.i("$NFC: new sensor, not activated: the user must agree first")
                return@connected NfcScan(uid, info, generation, meta.family, meta.activationCommand, meta.warmupMinutes, meta.wearMinutes, fram, activated = false, streaming = null, needsActivation = true)
            }
            if (Libre2Decoder.needsActivation(fram)) {
                Libre2Log.i("$NFC: new sensor, activating")
                val ok = if (generation == 2) activateGen2(nfc, uid) else activateGen1(nfc, uid, info, meta.activationCommand)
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
            NfcScan(uid, info, generation, meta.family, meta.activationCommand, meta.warmupMinutes, meta.wearMinutes, fram, activated, streaming)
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

    private suspend fun readFram(nfc: Libre2NfcLink, uid: ByteArray, info: ByteArray, generation: Int): ByteArray =
        if (generation == 2) {
            readFramGen2(nfc, uid) ?: readFailed("FRAM", generation)
        } else {
            val raw = readBlocks(nfc) ?: readFailed("FRAM", generation)
            onRawFram?.invoke(uid, info, raw)
            Libre2Decoder.decryptFram(uid, info, raw) ?: readFailed("FRAM checksum", generation)
        }

    /** Plain block reads, at most 3 blocks per command. */
    private suspend fun readBlocks(nfc: Libre2NfcLink): ByteArray? {
        val out = ByteArray(FRAM_BLOCKS * BLOCK_BYTES)
        var block = 0
        while (block < FRAM_BLOCKS) {
            val count = minOf(3, FRAM_BLOCKS - block)
            val reply = command(nfc, byteArrayOf(2, 0x23, block.toByte(), (count - 1).toByte())) ?: return null
            if (reply.size < 1 + count * BLOCK_BYTES) return null
            reply.copyInto(out, block * BLOCK_BYTES, 1, 1 + count * BLOCK_BYTES)
            block += count
        }
        return out
    }

    private suspend fun activateGen1(nfc: Libre2NfcLink, uid: ByteArray, info: ByteArray, activationCommand: Int): Boolean {
        val payload = Libre2Decoder.activationPayload(uid, info) ?: return false
        if (payload.isEmpty()) return false
        return command(nfc, byteArrayOf(2, activationCommand.toByte(), 7) + payload) != null
    }

    private suspend fun enableStreamingGen1(nfc: Libre2NfcLink, uid: ByteArray, info: ByteArray, nowMillis: Long): StreamingInfo? {
        val code = sensorSeconds(nowMillis)
        val payload = Libre2Decoder.enableStreamingPayload(uid, info, code) ?: return null
        val reply = command(nfc, byteArrayOf(2, 0xA1.toByte(), 7) + payload) ?: return null
        if (reply.size < 7) return null
        return StreamingInfo(Libre2Serial.macAddress(reply.copyOfRange(1, 7)), code, null)
    }

    // Gen 2 (Libre 2 Plus): every command needs a login of its own.

    /** Returns the login and the filled request, or null. */
    private suspend fun prepareGen2(nfc: Libre2NfcLink, uid: ByteArray, gen2Command: Int): Pair<Libre2Gen2Session, ByteArray>? {
        val root = command(nfc, byteArrayOf(2, 0xA1.toByte(), uid[6], READ_ROOT_SLOT)) ?: return null
        if (root.size < 5) return null
        val rootSlot = (root[3].toInt() and 0xff) or ((root[4].toInt() and 0xff) shl 8)
        val challengeReply = command(nfc, byteArrayOf(2, 0xA1.toByte(), uid[6], READ_CHALLENGE)) ?: return null
        val challenge = challengeReply.copyOfRange(1, challengeReply.size)
        val session = Libre2Gen2Session.open(rootSlot, uid) ?: return null
        val request = session.nfcRequest(gen2Command, challenge) ?: return null
        request[0] = 2
        request[1] = 0xA1.toByte()
        request[2] = 7
        request[3] = gen2Command.toByte()
        return session to request
    }

    private suspend fun readFramGen2(nfc: Libre2NfcLink, uid: ByteArray): ByteArray? {
        val (session, request) = prepareGen2(nfc, uid, AUTHENTICATE_FRAM_READ) ?: return null
        val response = command(nfc, request) ?: return null
        if (!session.acceptNfc(response.copyOfRange(1, response.size))) return null
        val encrypted = ByteArray(FRAM_BLOCKS * BLOCK_BYTES)
        var block = 0
        while (block < FRAM_BLOCKS) {
            val count = minOf(3, FRAM_BLOCKS - block)
            val bytes = count * BLOCK_BYTES
            val reply = command(nfc, byteArrayOf(2, 0xA1.toByte(), 7, READ_BLOCKS, block.toByte(), (count - 1).toByte())) ?: return null
            if (reply.size < BLOCK_REPLY_HEADER + bytes) return null
            reply.copyInto(encrypted, block * BLOCK_BYTES, BLOCK_REPLY_HEADER, BLOCK_REPLY_HEADER + bytes)
            block += count
        }
        return session.decryptNfc(0, FRAM_BLOCKS, encrypted)
    }

    private suspend fun activateGen2(nfc: Libre2NfcLink, uid: ByteArray): Boolean {
        val (session, request) = prepareGen2(nfc, uid, ACTIVATE) ?: return false
        val response = nfc.send(request)
        if (response == null || response.isEmpty()) return false
        return session.readNfcReply(response.copyOfRange(1, response.size), 5) != null
    }

    private suspend fun enableStreamingGen2(nfc: Libre2NfcLink, uid: ByteArray): StreamingInfo? {
        val (session, request) = prepareGen2(nfc, uid, ENABLE_STREAMING) ?: return null
        val response = command(nfc, request) ?: return null
        val reply = session.readNfcReply(response.copyOfRange(1, response.size), 9) ?: return null
        val meta = session.metadata()
        val provisioning = meta.copyOfRange(0, 7) + reply.copyOfRange(6, 9) + meta.copyOfRange(7, 9)
        return StreamingInfo(Libre2Serial.macAddress(reply.copyOfRange(0, 6)), 0, provisioning)
    }

    private fun readFailed(step: String, generation: Int): Nothing {
        Libre2Log.e("$ERROR: NFC $step read failed gen=$generation")
        throw NfcFailure.ReadFailed(step)
    }

    /** Sends a command and returns the full reply (status byte included), or null when it failed 5 times. */
    private suspend fun command(nfc: Libre2NfcLink, cmd: ByteArray): ByteArray? {
        repeat(RETRIES) {
            val reply = nfc.send(cmd)
            if (reply != null && reply.isNotEmpty() && (reply[0].toInt() and 1) == 0) return reply
            if (reply != null) Libre2Log.d("$NFC: cmd=0x${(cmd.getOrNull(1)?.toInt() ?: 0).and(0xff).toString(16)} error reply ${reply.size}b attempt=$it")
        }
        Libre2Log.w("$NFC: cmd=0x${(cmd.getOrNull(1)?.toInt() ?: 0).and(0xff).toString(16)} failed $RETRIES times")
        return null
    }

    private companion object {

        const val RETRIES = 5
        const val BLOCK_BYTES = 8
        const val FRAM_BLOCKS = 43
        const val BLOCK_REPLY_HEADER = 9
        const val ACTIVATE = 0x1b
        const val ENABLE_STREAMING = 0x1e
        const val AUTHENTICATE_FRAM_READ = 0x1f
        const val READ_CHALLENGE: Byte = 0x20
        const val READ_BLOCKS: Byte = 0x21
        const val READ_ROOT_SLOT: Byte = 0x22
    }
}
