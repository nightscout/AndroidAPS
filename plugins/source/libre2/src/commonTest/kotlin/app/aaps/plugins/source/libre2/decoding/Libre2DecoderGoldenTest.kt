package app.aaps.plugins.source.libre2.decoding

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The decoding gives the same as the C++ code of Juggluco gave, for every call the app makes. The calls and their results
 * are in `libre2-calls.txt`, the format in `src/commonTest/resources/README.md`.
 */
class Libre2DecoderGoldenTest {

    /** The algorithm state that the next scan or frame gets. */
    private var state: ByteArray? = null
    private val saved = mutableMapOf<String, ByteArray?>()

    /** Of the newest result. */
    private var minutesAfterEnd = 0

    @Test
    fun `the decoding gives the golden results`() {
        val differences = mutableListOf<String>()
        var compared = 0
        var section = ""
        goldenText("libre2-calls.txt").lineSequence().forEachIndexed { index, line ->
            when {
                line.isBlank()       -> Unit
                line.startsWith("#") -> section = line.drop(1).trim()
                " = " !in line       -> changeState(line.split(' '))
                else                 -> {
                    val (call, expected) = line.split(" = ")
                    val actual = run(call.split(' '))
                    compared++
                    if (actual != expected) differences += "line ${index + 1} ($section), ${call.substringBefore(' ')}: expected $expected, got $actual"
                }
            }
        }

        // After the first difference the state is another one, so more can follow from it.
        assertEquals(emptyList(), differences.take(10))
        assertEquals(9203, compared)
    }

    @Test
    fun `a scan after the last minute of the sensor says how old the value is`() {
        val ages = mutableListOf<Int>()
        goldenText("libre2-calls.txt").lineSequence().dropWhile { it != "# scans after the end" }.drop(1).takeWhile { !it.startsWith("#") }
            .filter { it.isNotBlank() }
            .forEach { line ->
                if (" = " !in line) changeState(line.split(' '))
                else {
                    val words = line.substringBefore(" = ").split(' ')
                    if (run(words) != "-") {
                        val expected = if (words[0] == "scan") bytesOf(words[2]).let { maxOf(0, it.u16(CLOCK_IN_FRAM) - it.u16(LAST_MINUTE_IN_FRAM)) } else 0
                        assertEquals(expected, minutesAfterEnd, line.take(40))
                        ages += minutesAfterEnd
                    }
                }
            }
        assertTrue(ages.any { it == 0 } && ages.any { it > 0 }, "$ages")
    }

    private fun changeState(words: List<String>) {
        when (words[0]) {
            "state"  -> state = null
            "save"   -> saved[words[1]] = state
            "load"   -> state = saved.getValue(words[1])
            "resize" -> state = checkNotNull(state).copyOf(words[1].toInt())
            "poke"   -> state = checkNotNull(state).copyOf().also { bytesOf(words[2]).copyInto(it, words[1].toInt()) }
            else     -> error("unknown line: ${words[0]}")
        }
    }

    private fun run(words: List<String>): String {
        fun bytesAt(index: Int) = bytesOf(words[index])
        fun numberAt(index: Int) = words[index].toInt()
        /** The golden file has the seconds of the sensor code, the decoder takes the time of the phone. */
        fun millisAt(index: Int) = (numberAt(index) + SENSOR_EPOCH_SECONDS) * 1000
        return when (words[0]) {
            "generation"      -> Libre2Decoder.securityGeneration(bytesAt(1)).toString()
            "metadata"        -> Libre2Decoder.patchMetadata(bytesAt(1))?.let { "${it.family} ${it.activationCommand} ${it.warmupMinutes} ${it.wearMinutes}" } ?: "-"
            "decryptFram"     -> hexOrNone(Libre2Decoder.decryptFram(bytesAt(1), bytesAt(2), bytesAt(3)))
            "needsActivation" -> if (Libre2Decoder.needsActivation(bytesAt(1))) "1" else "0"
            "activation"      -> hexOrNone(Libre2Decoder.activationPayload(bytesAt(1), bytesAt(2)))
            "enable"          -> hexOrNone(Libre2Decoder.enableStreamingPayload(bytesAt(1), bytesAt(2), numberAt(3)))
            "unlock"          -> hexOrNone(Libre2Decoder.streamingUnlockPayload(bytesAt(1), bytesAt(2), numberAt(3), numberAt(4)))
            "scan"            -> keepState(Libre2Decoder.processScan(bytesAt(1), bytesAt(2), state, millisAt(3), numberAt(4)))
            "stream"          -> keepState(Libre2Decoder.processStream(bytesAt(1), bytesAt(2), bytesAt(3), state, millisAt(4), words[5] == "1"))
            else              -> error("unknown call: ${words[0]}")
        }
    }

    private fun keepState(result: Libre2Result?): String {
        if (result == null) return "-"
        state = result.state
        minutesAfterEnd = result.minutesAfterEnd
        val sums = listOf(checksum(historyOf(result), 0, POINT_SIZE * result.history.size)) +
            STATE_PARTS.zipWithNext { from, to -> checksum(result.state, from, to) } +
            checksum(result.state, STATE_PARTS.last(), result.state.size)
        return hex(headOf(result)) + sums.joinToString("") { " $it" }
    }

    private fun headOf(result: Libre2Result): ByteArray {
        val head = ByteArray(HEADER_SIZE)
        head.putI32(0, result.status)
        head.putI32(4, result.start.toInt())
        listOf(result.minute, result.glucose, result.quality, result.rateHundredths, result.rateQuality, result.trend, result.history.size)
            .forEachIndexed { i, value -> head.putU16(8 + 2 * i, value) }
        return head
    }

    private fun historyOf(result: Libre2Result): ByteArray {
        val points = ByteArray(POINT_SIZE * result.history.size)
        result.history.forEachIndexed { i, point ->
            points.putU16(POINT_SIZE * i, point.minute)
            points.putU16(POINT_SIZE * i + 2, point.quality)
            points.putU16(POINT_SIZE * i + 4, point.glucose)
        }
        return points
    }

    /** FNV-1a, 32 bit. */
    private fun checksum(bytes: ByteArray, from: Int, to: Int): String {
        var hash = 0x811c9dc5u
        for (i in from until to) hash = (hash xor bytes[i].toUByte().toUInt()) * 0x01000193u
        return hash.toString(16).padStart(8, '0')
    }

    private companion object {

        const val HEADER_SIZE = 22
        const val POINT_SIZE = 6
        const val CLOCK_IN_FRAM = 0x13c
        const val LAST_MINUTE_IN_FRAM = 0x146

        /** Where the parts of the state start: the settings, the raw records, the result, and what is behind it. */
        val STATE_PARTS = listOf(0, 416, 896, 1260)
    }
}
