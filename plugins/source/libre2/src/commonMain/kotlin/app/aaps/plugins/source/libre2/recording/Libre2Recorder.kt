package app.aaps.plugins.source.libre2.recording

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.plugins.source.libre2.Libre2Log
import app.aaps.plugins.source.libre2.Libre2LogMarkers.ERROR
import app.aaps.plugins.source.libre2.Libre2LogMarkers.SESSION
import app.aaps.plugins.source.libre2.decoding.Libre2Result
import app.aaps.plugins.source.libre2.ports.Libre2Algorithm
import app.aaps.plugins.source.libre2.ports.Libre2Files
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/**
 * Records the bytes of a real sensor, for the unit tests with real bytes (`_docs/CGM_DRIVER_ACCEPTANCE.md`, T1). Only
 * while the option file `record_libre2` is there. One JSON object per line in [FILE_NAME], in the app's private storage:
 * - `raw_fram`: the FRAM of an NFC scan as the sensor sent it, before the decryption;
 * - `scan` and `stream`: what the decoding got (the decrypted FRAM or the Bluetooth frame, the algorithm state
 *   before, the time) and what it gave;
 * - `unlock`: the Bluetooth unlock payload for an enable code and a count.
 *
 * A recording has the uid of the sensor and the glucose values of the person who wears it. It is health data: never
 * commit it, attach it to an issue or upload it as it is.
 */
class Libre2Recorder(
    private val files: Libre2Files,
    private val maxBytes: Long = MAX_BYTES,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() }
) {

    private val lock = AapsLock()

    /** True once the file reached [maxBytes]. Then nothing more is written until the app starts again. */
    @Volatile var full = false
        private set

    fun rawFram(uid: ByteArray, info: ByteArray, raw: ByteArray) =
        write("raw_fram", "\"uid\":${hex(uid)},\"info\":${hex(info)},\"raw\":${hex(raw)}")

    fun scan(info: ByteArray, fram: ByteArray, state: ByteArray?, nowMillis: Long, knownStart: Int, result: Libre2Result?) =
        write("scan", "\"info\":${hex(info)},\"fram\":${hex(fram)},\"state\":${hex(state)},\"now\":$nowMillis,\"knownStart\":$knownStart,\"result\":${json(result)}")

    fun stream(uid: ByteArray, info: ByteArray, frame: ByteArray, state: ByteArray?, nowMillis: Long, plaintext: Boolean, result: Libre2Result?) =
        write(
            "stream",
            "\"uid\":${hex(uid)},\"info\":${hex(info)},\"frame\":${hex(frame)},\"state\":${hex(state)},\"now\":$nowMillis," +
                "\"plaintext\":$plaintext,\"result\":${json(result)}"
        )

    fun unlock(uid: ByteArray, info: ByteArray, enableCode: Int, count: Int, payload: ByteArray?) =
        write("unlock", "\"uid\":${hex(uid)},\"info\":${hex(info)},\"enableCode\":$enableCode,\"count\":$count,\"payload\":${hex(payload)}")

    private fun write(type: String, fields: String): Unit = lock.withLock {
        if (full) return
        try {
            // A forgotten option file must not fill the phone: one Bluetooth frame is about 27 KB with the algorithm state.
            if (files.size(FILE_NAME) >= maxBytes) {
                full = true
                Libre2Log.i("$SESSION: Libre 2 recording stopped, the file reached ${maxBytes / 1024} KB")
                return
            }
            files.append(FILE_NAME, "{\"type\":\"$type\",\"at\":${clock()},$fields}\n")
        } catch (e: Exception) {
            // A recording must never stop the driver.
            Libre2Log.e("$ERROR: recording failed: ${e.message}", e)
        }
    }

    private fun hex(bytes: ByteArray?): String = bytes?.let { "\"${it.toHexString()}\"" } ?: "null"

    private fun json(result: Libre2Result?): String = result?.let { r ->
        val history = r.history.joinToString(",", "[", "]") { "[${it.minute},${it.quality},${it.glucose}]" }
        "{\"status\":${r.status},\"start\":${r.start},\"minute\":${r.minute},\"glucose\":${r.glucose},\"quality\":${r.quality}," +
            "\"rateHundredths\":${r.rateHundredths},\"rateQuality\":${r.rateQuality},\"trend\":${r.trend},\"history\":$history," +
            "\"state\":${hex(r.state)}}"
    } ?: "null"

    companion object {

        const val FILE_NAME = "libre2-recording.jsonl"

        /** About 3 hours of Bluetooth frames. Enough for the tests, small enough to forget. */
        const val MAX_BYTES = 5L * 1024 * 1024
    }
}

/** The decoding of [delegate], with each call and its result written to [recorder]. */
class RecordingLibre2Algorithm(private val delegate: Libre2Algorithm, private val recorder: Libre2Recorder) : Libre2Algorithm {

    override fun processScan(info: ByteArray, fram: ByteArray, state: ByteArray?, nowMillis: Long, knownStart: Int): Libre2Result? =
        delegate.processScan(info, fram, state, nowMillis, knownStart).also { recorder.scan(info, fram, state, nowMillis, knownStart, it) }

    override fun processStream(uid: ByteArray, info: ByteArray, frame: ByteArray, state: ByteArray?, nowMillis: Long, plaintext: Boolean): Libre2Result? =
        delegate.processStream(uid, info, frame, state, nowMillis, plaintext).also { recorder.stream(uid, info, frame, state, nowMillis, plaintext, it) }

    override fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, enableCode: Int, count: Int): ByteArray? =
        delegate.streamingUnlockPayload(uid, info, enableCode, count).also { recorder.unlock(uid, info, enableCode, count, it) }
}
