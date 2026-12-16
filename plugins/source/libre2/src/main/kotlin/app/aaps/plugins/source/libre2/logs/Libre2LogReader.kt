package app.aaps.plugins.source.libre2.logs

import app.aaps.plugins.source.libre2.Libre2LogMarkers
import java.io.File
import java.io.RandomAccessFile

/**
 * Reads the Libre 2 lines back out of the AAPS log file.
 *
 * AAPS writes one rolling file, `AndroidAPS.log`, in the folder that `logback.xml` names. A Libre 2
 * line looks like `10:23:45.123 [main] I/LIBRE2: LIBRE2_SESSION: [***BCD] …`. The logger name is the
 * one between the level and the colon. The driver writes all its lines with `Libre2Log`, under the
 * logger [Libre2LogMarkers.TAG], so that name is what this class keeps.
 *
 * Two rules shape this class:
 *
 * - The file can be five megabytes. It is never read whole. Only the last [TAIL_BYTES] are read,
 *   and only the last [MAX_LINES] kept lines are given back, so the screen stays cheap to open.
 * - A failure line written with a cause has its stack trace on the lines that follow, and those
 *   lines have no prefix of their own. They are kept with the line they belong to.
 *
 * Written after `DriverLogReader` of the Dexcom G7 driver in nightscout/AndroidAPS (branch `dexcom`).
 */
object Libre2LogReader {

    /** The name of the file that is being written now. Older ones are zipped. */
    const val CURRENT_FILE = "AndroidAPS.log"

    /** How much of the end of the file to read. */
    const val TAIL_BYTES = 512L * 1024L

    /** How many lines to keep, newest last. */
    const val MAX_LINES = 1000

    private val LINE_START = Regex("""^\d{2}:\d{2}:\d{2}\.\d{3} \[[^]]*] [A-Z]/([^:]+): """)

    /**
     * @param directory the folder `logback.xml` writes to, from `LoggerUtils.logDirectory`.
     * @return the kept lines, oldest first. An empty list when the file is not there yet.
     */
    fun read(directory: String): List<String> {
        val file = File(directory, CURRENT_FILE)
        if (!file.isFile) return emptyList()
        return keep(tail(file, TAIL_BYTES), MAX_LINES)
    }

    /**
     * Reads the last bytes of a file as lines.
     *
     * The first line of the block is dropped, because reading from a byte offset almost always
     * starts in the middle of a line. Nothing is dropped when the whole file fits in the block.
     */
    fun tail(file: File, maxBytes: Long): List<String> {
        val length = file.length()
        val from = if (length > maxBytes) length - maxBytes else 0L
        val block = RandomAccessFile(file, "r").use { handle ->
            handle.seek(from)
            val bytes = ByteArray((length - from).toInt())
            handle.readFully(bytes)
            String(bytes, Charsets.UTF_8)
        }
        val lines = block.split("\n")
        return if (from > 0L) lines.drop(1) else lines
    }

    /**
     * Keeps the Libre 2 lines, and the lines that carry on from them.
     *
     * @param maxLines how many lines to give back at most, counted from the end.
     */
    fun keep(lines: List<String>, maxLines: Int): List<String> {
        val kept = ArrayList<String>()
        var carrying = false
        for (line in lines) {
            val match = LINE_START.find(line)
            if (match != null) {
                carrying = match.groupValues[1] == Libre2LogMarkers.TAG
                if (carrying) kept.add(line)
            } else if (carrying && line.isNotBlank()) {
                kept.add(line)
            }
        }
        return if (kept.size > maxLines) kept.subList(kept.size - maxLines, kept.size).toList() else kept
    }
}
