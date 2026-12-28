package app.aaps.plugins.source.libre2

/**
 * Keys and values in a text file, in the format of `java.util.Properties`. The driver has saved its sensors in it from the
 * start, so an update of the app must go on reading it: a user must not have to pair a sensor again that works. Shared
 * code does not have the class of Java.
 */
internal class Libre2Properties {

    private val values = mutableMapOf<String, String>()

    val keys: Set<String> get() = values.keys

    operator fun get(key: String): String? = values[key]

    fun getValue(key: String): String = values.getValue(key)

    operator fun set(key: String, value: String) {
        values[key] = value
    }

    /**
     * Adds the keys and values of a file.
     *
     * @throws IllegalArgumentException when a `\u` has no number after it. The lines before that one are kept.
     */
    fun load(bytes: ByteArray) {
        // The format has one byte for each character. Every other character is written as `\uXXXX`.
        val text = CharArray(bytes.size) { (bytes[it].toInt() and 0xff).toChar() }.concatToString()
        val line = StringBuilder()
        var goesOn = false
        for (part in text.split("\r\n", "\n", "\r").map { it.trimStart(*BLANKS) }) {
            // As Java: after a line that is only a backslash, the next one can still be blank or a note.
            if (line.isEmpty() && (part.isEmpty() || part[0] == '#' || part[0] == '!')) {
                goesOn = false
                continue
            }
            // One backslash at the end: the next line belongs to this one. Two are a backslash in the value.
            goesOn = part.takeLastWhile { it == '\\' }.length % 2 == 1
            line.append(if (goesOn) part.dropLast(1) else part)
            if (!goesOn) {
                add(line.toString())
                line.clear()
            }
        }
        if (goesOn) add(line.toString())
    }

    fun toBytes(): ByteArray = buildString {
        for ((key, value) in values) {
            appendEscaped(key, isKey = true)
            append('=')
            appendEscaped(value, isKey = false)
            append('\n')
        }
    }.encodeToByteArray()

    private fun add(line: String) {
        var end = 0
        while (end < line.length && line[end] !in BLANKS && line[end] !in SEPARATORS) end += if (line[end] == '\\') 2 else 1
        end = end.coerceAtMost(line.length)
        val rest = line.substring(end).trimStart(*BLANKS)
        val value = if (rest.isNotEmpty() && rest[0] in SEPARATORS) rest.drop(1).trimStart(*BLANKS) else rest
        values[unescaped(line.substring(0, end))] = unescaped(value)
    }

    private fun unescaped(text: String): String = buildString {
        var at = 0
        while (at < text.length) {
            val char = text[at++]
            if (char != '\\' || at == text.length) {
                append(char)
                continue
            }
            when (val escaped = text[at++]) {
                't'  -> append('\t')
                'n'  -> append('\n')
                'r'  -> append('\r')
                'f'  -> append(FORM_FEED)

                'u'  -> {
                    require(at + 4 <= text.length) { "No number after \\u" }
                    append(text.substring(at, at + 4).toInt(16).toChar())
                    at += 4
                }

                else -> append(escaped)
            }
        }
    }

    private fun StringBuilder.appendEscaped(text: String, isKey: Boolean) = text.forEachIndexed { index, char ->
        when (char) {
            // A blank ends a key, and the blanks before a value are not read.
            ' '                      -> append(if (isKey || index == 0) "\\ " else " ")
            '\t'                     -> append("\\t")
            '\n'                     -> append("\\n")
            '\r'                     -> append("\\r")
            FORM_FEED                -> append("\\f")
            '\\', '=', ':', '#', '!' -> append('\\').append(char)
            in ' '..'~'              -> append(char)
            else                     -> append("\\u").append(char.code.toString(16).uppercase().padStart(4, '0'))
        }
    }

    private companion object {

        const val FORM_FEED = '\u000c'
        val BLANKS = charArrayOf(' ', '\t', FORM_FEED)
        val SEPARATORS = charArrayOf('=', ':')
    }
}
