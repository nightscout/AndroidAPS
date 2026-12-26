package app.aaps.plugins.dexcomg7.logs

/** How much of the end of the log file to read. The file can be five megabytes. */
internal const val LOG_TAIL_BYTES = 512L * 1024L

/** How many lines the log screen gets at most, the newest ones. */
internal const val LOG_MAX_LINES = 1000

/**
 * Keeps the lines of the driver, and the lines that carry on from them.
 *
 * A failure line written with a cause carries its stack trace on the lines that follow, and those lines have no prefix
 * of their own. They are kept with the line they belong to, because a stack trace with its first line missing is the
 * one thing nobody can read.
 *
 * @param ours true for the first line of an entry of the driver, false for the first line of any other entry, null for
 *   a line that carries on from the one before it
 * @param maxLines how many lines to hand back at most, counted from the end.
 */
internal fun keepDriverLines(lines: List<String>, maxLines: Int = LOG_MAX_LINES, ours: (String) -> Boolean?): List<String> {
    val kept = ArrayList<String>()
    var carrying = false
    for (line in lines) {
        val starts = ours(line)
        if (starts != null) carrying = starts
        if (carrying && (starts != null || line.isNotBlank())) kept.add(line)
    }
    return kept.takeLast(maxLines)
}

/** The last block of the log file as lines. [fromStart] is false when the block starts somewhere in a line: that half line goes. */
internal fun linesOfTail(block: String, fromStart: Boolean): List<String> = block.split("\n").let { if (fromStart) it else it.drop(1) }
