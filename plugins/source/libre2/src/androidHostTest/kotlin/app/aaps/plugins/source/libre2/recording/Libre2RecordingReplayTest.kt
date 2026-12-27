package app.aaps.plugins.source.libre2.recording

import app.aaps.plugins.source.libre2.decoding.Libre2Decoder
import app.aaps.plugins.source.libre2.decoding.SENSOR_EPOCH_SECONDS
import app.aaps.plugins.source.libre2.decoding.bytesOf
import app.aaps.plugins.source.libre2.decoding.goldenLines
import app.aaps.plugins.source.libre2.platform.AndroidLibre2Files
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * The decoding against the bytes of a real sensor (`_docs/CGM_DRIVER_ACCEPTANCE.md`, T1).
 *
 * The recording comes from [Libre2Recorder] (option file `record_libre2`). It holds the uid of the sensor and the
 * glucose values of the person who wore it, so it is health data and is NOT in the repo. Give its path in the
 * environment variable `LIBRE2_RECORDING` and run the test with `--rerun`, because Gradle does not see that the
 * recording changed. Without a recording the test is skipped. [aMadeUpRecordingDecodesTheSameAgain] always runs, and
 * checks that a recording can be read and that a difference is found.
 *
 * Each line is decoded again, with the same input, the same algorithm state and the same time.
 * - `scan`, `stream` and `unlock`: the line that the decoding writes now must be the same as the recorded line. This
 *   checks the glucose, the trend, the history and the new algorithm state.
 * - `raw_fram` (Gen 1 only): the decryption must pass its checksums, and give the FRAM of the scan that follows it.
 *
 * A recording that the C++ code made is worth the most: it shows that the Kotlin decoding gives the same with real bytes.
 * Such a recording must be from a build with `-ffp-contract=off -fno-fast-math` (2026-12-16 or later). An older one has
 * another algorithm state in its last bits.
 *
 * It shows that the decoding gives the same result as when it was recorded, not that the result is correct.
 */
class Libre2RecordingReplayTest {

    @TempDir lateinit var dir: File

    @Test
    fun aRecordingOfARealSensorDecodesTheSameAgain() {
        val path = System.getenv(VARIABLE)
        assumeTrue(path != null, "No recording in $VARIABLE. It is health data and not in the repo, see the KDoc.")
        replay(File(checkNotNull(path)).readLines().filter { it.isNotBlank() })
    }

    @Test
    fun aMadeUpRecordingDecodesTheSameAgain() {
        val file = File(dir, "made-up/${Libre2Recorder.FILE_NAME}")
        val recorder = Libre2Recorder(AndroidLibre2Files { file.parentFile!! }, maxBytes = Long.MAX_VALUE) { 1_800_000_000_000L }
        val algorithm = RecordingLibre2Algorithm(Libre2Decoder, recorder)
        var state: ByteArray? = null
        val golden = goldenLines("libre2-calls.txt")
        // The first 80 minutes of a sensor: the warmup and the first values.
        val firstMinutes = golden.filter { it.section == "whole life of a sensor of type 30" && it.name in setOf("scan", "stream") }.take(80)
        val rawFrams = golden.filter { it.name == "decryptFram" && it.results[0] != "-" }.take(5)
        (firstMinutes + rawFrams + golden.filter { it.name == "unlock" }.take(5)).forEach { line ->
            fun bytes(index: Int) = bytesOf(line.arguments[index])
            fun number(index: Int) = line.arguments[index].toInt()
            fun millis(index: Int) = (number(index) + SENSOR_EPOCH_SECONDS) * 1000
            when (line.name) {
                "decryptFram" -> {
                    recorder.rawFram(bytes(0), bytes(1), bytes(2))
                    algorithm.processScan(bytes(1), bytesOf(line.results[0]), null, 1_800_000_000_000L, 0)
                }

                "scan"        -> state = algorithm.processScan(bytes(0), bytes(1), state, millis(2), number(3))?.state ?: state
                "stream"      -> state = algorithm.processStream(bytes(0), bytes(1), bytes(2), state, millis(3), line.arguments[4] == "1")?.state ?: state
                "unlock"      -> algorithm.streamingUnlockPayload(bytes(0), bytes(1), number(2), number(3))
            }
        }
        val lines = file.readLines()
        assertThat(lines.map { Json.parseToJsonElement(it).jsonObject.text("type") }.toSet()).containsExactly("raw_fram", "scan", "stream", "unlock")
        val withValue = lines.indexOfFirst { it.contains("\"type\":\"stream\"") && VALUE in it }
        assertThat(withValue).isAtLeast(0)

        replay(lines)

        val changed = lines.toMutableList().also { it[withValue] = it[withValue].replace(VALUE, "\"glucose\":1") }
        assertThrows<AssertionError> { replay(changed) }
    }

    private fun replay(lines: List<String>) {
        assertWithMessage("lines in the recording").that(lines.size).isGreaterThan(0)
        var at = 0L
        val out = File(dir, Libre2Recorder.FILE_NAME)
        val algorithm = RecordingLibre2Algorithm(Libre2Decoder, Libre2Recorder(AndroidLibre2Files { dir }) { at })

        lines.forEachIndexed { index, line ->
            val json = Json.parseToJsonElement(line).jsonObject
            val type = json.text("type")
            // Only the line number in the messages: the lines themselves are health data.
            val where = "line ${index + 1} ($type)"
            at = json.text("at").toLong()
            out.writeText("")
            when (type) {
                "scan"     -> algorithm.processScan(
                    json.bytes("info")!!, json.bytes("fram")!!, json.bytes("state"), json.text("now").toLong(), json.text("knownStart").toInt()
                )

                "stream"   -> algorithm.processStream(
                    json.bytes("uid")!!, json.bytes("info")!!, json.bytes("frame")!!, json.bytes("state"), json.text("now").toLong(),
                    json.text("plaintext").toBooleanStrict()
                )

                "unlock"   -> algorithm.streamingUnlockPayload(
                    json.bytes("uid")!!, json.bytes("info")!!, json.text("enableCode").toInt(), json.text("count").toInt()
                )

                "raw_fram" -> {
                    val plain = Libre2Decoder.decryptFram(json.bytes("uid")!!, json.bytes("info")!!, json.bytes("raw")!!)
                    assertWithMessage("$where: the checksums of the decrypted FRAM are right").that(plain != null).isTrue()
                    val next = lines.getOrNull(index + 1)?.let { Json.parseToJsonElement(it).jsonObject }
                    // The FRAM is read again after an activation, so a raw FRAM can also be followed by another raw FRAM.
                    if (next?.text("type") == "scan")
                        assertWithMessage("$where: the decrypted FRAM is the FRAM of the next scan").that(plain.contentEquals(next.bytes("fram"))).isTrue()
                    return@forEachIndexed
                }

                else       -> error("$where: unknown type")
            }
            assertWithMessage("$where: the decoding gives the recorded result").that(out.readLines() == listOf(line)).isTrue()
        }
    }

    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

    private fun JsonObject.bytes(key: String): ByteArray? {
        if (getValue(key) is JsonNull) return null
        val hex = text(key)
        return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private companion object {

        const val VARIABLE = "LIBRE2_RECORDING"

        /** A glucose value that is not 0. */
        val VALUE = Regex("\"glucose\":[1-9][0-9]*")
    }
}
