package app.aaps.plugins.source.libre2.nativelib

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.aaps.plugins.source.libre2.recording.Libre2Recorder
import app.aaps.plugins.source.libre2.recording.RecordingLibre2Algorithm
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The native decoding against the bytes of a real sensor (`_docs/CGM_DRIVER_ACCEPTANCE.md`, T1).
 *
 * The recording comes from `Libre2Recorder` (option file `record_libre2`). It holds the uid of the sensor and the
 * glucose values of the person who wore it, so it is health data and is NOT in the repo. Put it on the device first:
 * ```
 * adb push libre2-recording.jsonl /sdcard/Android/data/app.aaps.plugins.source.libre2.test/files/
 * ```
 * or give another path with `-e libre2Recording <path>`. Without a recording the test is skipped.
 *
 * Each line is decoded again by the native code, with the same input, the same algorithm state and the same time.
 * - `scan`, `stream` and `unlock`: the line that the decoding writes now must be the same as the recorded line. This
 *   checks the glucose, the trend, the history and the new algorithm state.
 * - `raw_fram` (Gen 1 only): the decryption must pass its checksums, and give the FRAM of the scan that follows it.
 *
 * Last recording that passed: 2026-12-16, FreeStyle Libre 2 Plus (EU), Gen 1 security, made with the native code built
 * with `-ffp-contract=off -fno-fast-math`. 6 scans, 41 raw FRAM reads, 5 Bluetooth frames, 1 unlock. It was replayed
 * on an arm64 emulator only. A recording made with an older build of the native code gives a different algorithm state
 * and does not pass.
 *
 * It shows that the decoding gives the same result as when it was recorded, not that the result is correct.
 */
@RunWith(AndroidJUnit4::class)
class Libre2RecordingReplayTest {

    @Test
    fun aRecordingOfARealSensorDecodesTheSameAgain() {
        val lines = recording().readLines().filter { it.isNotBlank() }
        assumeTrue("The recording is empty", lines.isNotEmpty())

        var at = 0L
        val out = File.createTempFile("libre2-replay", ".jsonl").apply { deleteOnExit() }
        val algorithm = RecordingLibre2Algorithm(NativeLibre2Algorithm, Libre2Recorder(out) { at })
        var checked = 0

        lines.forEachIndexed { index, line ->
            val json = JSONObject(line)
            val type = json.getString("type")
            val where = "line ${index + 1} ($type)"
            at = json.getLong("at")
            out.writeText("")
            when (type) {
                "scan" -> algorithm.processScan(
                    bytes(json, "info")!!, bytes(json, "fram")!!, bytes(json, "state"), json.getLong("now"), json.getInt("knownStart")
                )

                "stream" -> algorithm.processStream(
                    bytes(json, "uid")!!, bytes(json, "info")!!, bytes(json, "frame")!!, bytes(json, "state"), json.getLong("now"),
                    json.getBoolean("plaintext")
                )

                "unlock" -> algorithm.streamingUnlockPayload(
                    bytes(json, "uid")!!, bytes(json, "info")!!, json.getInt("enableCode"), json.getInt("count")
                )

                "raw_fram" -> {
                    val plain = Libre2Native.decryptFram(bytes(json, "uid")!!, bytes(json, "info")!!, bytes(json, "raw")!!)
                    assertNotNull("$where: the checksums of the decrypted FRAM fail", plain)
                    val next = lines.getOrNull(index + 1)?.let(::JSONObject)
                    // The FRAM is read again after an activation, so a raw FRAM can also be followed by another raw FRAM.
                    if (next?.getString("type") == "scan")
                        assertTrue("$where: the decrypted FRAM is not the FRAM of the next scan", plain!!.contentEquals(bytes(next, "fram")))
                    checked++
                    return@forEachIndexed
                }

                else -> error("$where: unknown type")
            }
            // Only the line number in the message: the lines themselves are health data.
            assertEquals("$where: the decoding gives a different result", 1, out.readLines().size)
            assertTrue("$where: the decoding gives a different result", out.readLines().single() == line)
            checked++
        }
        assertEquals(lines.size, checked)
    }

    private fun recording(): File {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val path = InstrumentationRegistry.getArguments().getString(ARGUMENT)
        val file = path?.let(::File) ?: File(instrumentation.targetContext.getExternalFilesDir(null), Libre2Recorder.FILE_NAME)
        assumeTrue("No Libre 2 recording at ${file.path}. It is health data and not in the repo, see the KDoc.", file.canRead())
        return file
    }

    private fun bytes(json: JSONObject, key: String): ByteArray? {
        if (json.isNull(key)) return null
        val hex = json.getString(key)
        return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private companion object {

        const val ARGUMENT = "libre2Recording"
    }
}
