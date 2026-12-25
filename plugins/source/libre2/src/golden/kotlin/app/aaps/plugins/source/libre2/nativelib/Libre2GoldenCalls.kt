package app.aaps.plugins.source.libre2.nativelib

/** The calls of a Libre 2 decoding that `libre2-calls.txt` checks. The same as in [Libre2Native]. */
interface Libre2Decoding {

    fun securityGeneration(info: ByteArray): Int
    fun patchMetadata(info: ByteArray): IntArray?
    fun decryptFram(uid: ByteArray, info: ByteArray, fram: ByteArray): ByteArray?
    fun needsActivation(plainFram: ByteArray): Boolean
    fun processScan(info: ByteArray, plainFram: ByteArray, state: ByteArray?, now: Int, knownStart: Int): ByteArray?
    fun processStream(uid: ByteArray, info: ByteArray, packet: ByteArray, state: ByteArray?, now: Int, plaintext: Boolean): ByteArray?
    fun activationPayload(uid: ByteArray, info: ByteArray): ByteArray?
    fun enableStreamingPayload(uid: ByteArray, info: ByteArray, code: Int): ByteArray?
    fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, code: Int, count: Int): ByteArray?
}

/**
 * Plays the lines of `libre2-calls.txt` against a decoding and compares each result. The format is in
 * `src/golden/README.md`. Plain Kotlin only, so that it can also run on iOS.
 */
class Libre2GoldenCalls(private val decoding: Libre2Decoding) {

    /** The number of calls that were compared. */
    var compared = 0
        private set

    private var state: ByteArray? = null
    private val saved = mutableMapOf<String, ByteArray?>()

    /** Returns the differences, at most [limit]. After the first one the state is another one, so more can follow from it. */
    fun play(lines: Sequence<String>, limit: Int = 10): List<String> {
        val differences = mutableListOf<String>()
        var section = ""
        lines.forEachIndexed { index, line ->
            if (differences.size >= limit) return differences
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
        return differences
    }

    private fun changeState(words: List<String>) {
        when (words[0]) {
            "state"  -> state = null
            "save"   -> saved[words[1]] = state
            "load"   -> state = saved.getValue(words[1])
            "resize" -> state = state!!.copyOf(words[1].toInt())
            "poke"   -> state = state!!.copyOf().also { bytes(words[2]).copyInto(it, words[1].toInt()) }
            else     -> error("unknown line: ${words[0]}")
        }
    }

    private fun run(words: List<String>): String {
        fun bytesAt(index: Int) = bytes(words[index])
        fun numberAt(index: Int) = words[index].toInt()
        return when (words[0]) {
            "generation"      -> decoding.securityGeneration(bytesAt(1)).toString()
            "metadata"        -> decoding.patchMetadata(bytesAt(1))?.joinToString(" ") ?: "-"
            "decryptFram"     -> text(decoding.decryptFram(bytesAt(1), bytesAt(2), bytesAt(3)))
            "needsActivation" -> if (decoding.needsActivation(bytesAt(1))) "1" else "0"
            "activation"      -> text(decoding.activationPayload(bytesAt(1), bytesAt(2)))
            "enable"          -> text(decoding.enableStreamingPayload(bytesAt(1), bytesAt(2), numberAt(3)))
            "unlock"          -> text(decoding.streamingUnlockPayload(bytesAt(1), bytesAt(2), numberAt(3), numberAt(4)))
            "scan"            -> keepState(decoding.processScan(bytesAt(1), bytesAt(2), state, numberAt(3), numberAt(4)))
            "stream"          -> keepState(decoding.processStream(bytesAt(1), bytesAt(2), bytesAt(3), state, numberAt(4), words[5] == "1"))
            else              -> error("unknown call: ${words[0]}")
        }
    }

    private fun keepState(result: ByteArray?): String {
        if (result == null) return "-"
        val history = HEADER_SIZE + POINT_SIZE * ((result[20].toInt() and 0xff) or ((result[21].toInt() and 0xff) shl 8))
        val next = result.copyOfRange(history, result.size)
        state = next
        val sums = listOf(checksum(result, HEADER_SIZE, history)) +
            STATE_PARTS.zipWithNext { from, to -> checksum(next, from, to) } + checksum(next, STATE_PARTS.last(), next.size)
        return hex(result.copyOf(HEADER_SIZE)) + sums.joinToString("") { " $it" }
    }

    private fun checksum(bytes: ByteArray, from: Int, to: Int): String {
        var hash = 0x811c9dc5u
        for (i in from until to) hash = (hash xor bytes[i].toUByte().toUInt()) * 0x01000193u
        return hash.toString(16).padStart(8, '0')
    }

    private fun text(bytes: ByteArray?): String = when {
        bytes == null   -> "-"
        bytes.isEmpty() -> "."
        else            -> hex(bytes)
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { it.toUByte().toString(16).padStart(2, '0') }

    private fun bytes(text: String): ByteArray =
        if (text == ".") ByteArray(0) else ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    private companion object {

        const val HEADER_SIZE = 22
        const val POINT_SIZE = 6

        /** Where the parts of the state start: the settings, the raw records, the result, and what is behind it. */
        val STATE_PARTS = listOf(0, 416, 896, 1260)
    }
}
