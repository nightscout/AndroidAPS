package app.aaps.plugins.source.libre2.decoding

/** One line of a golden file: `name arguments = results`, see `src/test/resources/README.md`. */
internal class GoldenLine(val number: Int, val section: String, val name: String, val arguments: List<String>, val results: List<String>)

/** The calls of a golden file from the test resources, without its comments. */
internal fun goldenLines(file: String): List<GoldenLine> {
    val stream = checkNotNull(GoldenLine::class.java.classLoader?.getResourceAsStream(file)) { "$file is missing" }
    var section = ""
    return stream.bufferedReader().useLines { lines ->
        lines.mapIndexedNotNull { index, line ->
            if (line.startsWith("#")) section = line.drop(1).trim()
            if (" = " !in line) return@mapIndexedNotNull null
            val (call, results) = line.split(" = ")
            val words = call.split(' ')
            GoldenLine(index + 1, section, words[0], words.drop(1), results.split(' '))
        }.toList()
    }
}

internal fun hex(bytes: ByteArray): String = bytes.joinToString("") { it.toUByte().toString(16).padStart(2, '0') }

/** "-" is null and "." is an empty array. */
internal fun hexOrNone(bytes: ByteArray?): String = if (bytes == null) "-" else if (bytes.isEmpty()) "." else hex(bytes)

internal fun bytesOf(text: String): ByteArray =
    if (text == "." || text == "-") ByteArray(0) else ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

/** A float as the hex of its bits, so that a comparison is exact. */
internal fun bits(value: Float): String = value.toRawBits().toUInt().toString(16).padStart(8, '0')

internal fun floatOf(text: String): Float = Float.fromBits(text.toUInt(16).toInt())

internal fun bits(values: FloatArray): String = values.joinToString(",") { bits(it) }

internal fun floatsOf(text: String): FloatArray = text.split(',').map(::floatOf).toFloatArray()

internal fun intsOf(text: String): IntArray = text.split(',').map { it.toInt() }.toIntArray()

internal fun ints(values: IntArray): String = values.joinToString(",")
