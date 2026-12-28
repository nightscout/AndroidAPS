package app.aaps.plugins.dexcomg7.logs

/**
 * One line of the driver log, with the lines that carry on from it (a stack trace).
 *
 * @param text the line, and the lines that carry on from it, joined with a line break
 * @param key a key that no other entry of the same list has, for a lazy list
 */
data class DriverLogEntry(val text: String, val key: String)

/**
 * Turns the lines of [app.aaps.plugins.dexcomg7.DexcomG7Host.driverLog] into entries for the log screens, newest first.
 *
 * The newest line is what a person looks for first, so it comes at the top. A stack trace must stay
 * under the line it belongs to, also when the order is turned around. That is why the lines are
 * grouped into entries before the order is turned.
 */
object DriverLogEntries {

    /** A line of the Android log file. */
    private val LINE_START = Regex("""^\d{2}:\d{2}:\d{2}\.\d{3} \[[^]]*] [A-Z]/""")

    /**
     * @param lines the driver lines, oldest first
     * @return the entries, newest first
     */
    fun newestFirst(lines: List<String>): List<DriverLogEntry> {
        val texts = ArrayList<StringBuilder>()
        for (line in lines) {
            if (!LINE_START.containsMatchIn(line) && !IosLogLines.starts(line) && texts.isNotEmpty()) {
                texts.last().append('\n').append(line)
            } else {
                texts.add(StringBuilder(line))
            }
        }
        // The same text can come twice. A counter per text keeps every key unique.
        val seen = HashMap<String, Int>()
        val entries = texts.map { text ->
            val value = text.toString()
            val count = seen.getOrElse(value) { 0 }
            seen[value] = count + 1
            DriverLogEntry(text = value, key = "$count:$value")
        }
        return entries.asReversed()
    }
}
