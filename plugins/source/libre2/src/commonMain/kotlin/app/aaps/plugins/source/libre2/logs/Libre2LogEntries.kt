package app.aaps.plugins.source.libre2.logs

/**
 * One line of the sensor log, with the lines that carry on from it (a stack trace).
 *
 * @param text the line, and the lines that carry on from it, joined with a line break
 * @param key a key that no other entry of the same list has, for a lazy list
 */
data class Libre2LogEntry(val text: String, val key: String)

/**
 * Turns the lines of [Libre2LogReader] into entries for the log screen, newest first.
 *
 * The newest line is what a person looks for first, so it comes at the top. A stack trace must stay
 * under the line it belongs to, also when the order is turned around. That is why the lines are
 * put into entries before the order is turned.
 */
object Libre2LogEntries {

    private val LINE_START = Regex("""^\d{2}:\d{2}:\d{2}\.\d{3} \[[^]]*] [A-Z]/""")

    /**
     * @param lines the lines as [Libre2LogReader.read] gives them, oldest first
     * @return the entries, newest first
     */
    fun newestFirst(lines: List<String>): List<Libre2LogEntry> {
        val texts = ArrayList<StringBuilder>()
        for (line in lines) {
            if (!LINE_START.containsMatchIn(line) && texts.isNotEmpty()) {
                texts.last().append('\n').append(line)
            } else {
                texts.add(StringBuilder(line))
            }
        }
        // The same text can come two times. A counter for each text keeps every key unique.
        val seen = HashMap<String, Int>()
        val entries = texts.map { text ->
            val value = text.toString()
            val count = seen.getOrElse(value) { 0 }
            seen[value] = count + 1
            Libre2LogEntry(text = value, key = "$count:$value")
        }
        return entries.asReversed()
    }
}
