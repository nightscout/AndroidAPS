package app.aaps.plugins.dexcomg7.logs

import java.io.File
import java.io.RandomAccessFile

/**
 * Reads the driver lines back out of the AAPS log file.
 *
 * AAPS writes one rolling file, `AndroidAPS.log`, in the folder that `logback.xml` names. Each
 * line looks like `10:23:45.123 [main] I/SOME_DRIVER: SOME_DRIVER_SESSION: …`, so the driver a line
 * belongs to is the logger name between the level and the colon.
 *
 * This class knows no driver. The caller says which logger names to keep.
 *
 * The file can be five megabytes. It is never read whole. Only the last [LOG_TAIL_BYTES] are read, and only the last
 * [LOG_MAX_LINES] kept lines are handed back, so the screen stays cheap to open even while a session is writing.
 */
object DriverLogReader {

    /** The name of the file that is being written right now. Older ones are zipped. */
    const val CURRENT_FILE = "AndroidAPS.log"

    private val LINE_START = Regex("""^\d{2}:\d{2}:\d{2}\.\d{3} \[[^]]*] [A-Z]/([^:]+): """)

    /**
     * @param directory the folder `logback.xml` writes to, from `LoggerUtils.logDirectory`.
     * @param loggerNames the logger names of the driver whose lines are wanted.
     * @return the kept lines, oldest first. An empty list when the file is not there yet, which is
     *   the normal answer on a build that has just started.
     */
    fun read(directory: String, loggerNames: Set<String>): List<String> {
        if (loggerNames.isEmpty()) return emptyList()
        val file = File(directory, CURRENT_FILE)
        if (!file.isFile) return emptyList()
        return keep(tail(file, LOG_TAIL_BYTES), loggerNames, LOG_MAX_LINES)
    }

    /**
     * Reads the last bytes of a file as lines.
     *
     * The first line of the block is dropped, because reading from a byte offset almost always
     * lands in the middle of a line and half a line is worse than no line. Nothing is dropped when
     * the whole file fits in the block.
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
        return linesOfTail(block, fromStart = from == 0L)
    }

    /**
     * Keeps the lines of the wanted drivers, and the lines that carry on from them.
     *
     * @param loggerNames the logger names to keep, for example `SOME_DRIVER`.
     * @param maxLines how many lines to hand back at most, counted from the end.
     */
    fun keep(lines: List<String>, loggerNames: Set<String>, maxLines: Int): List<String> =
        keepDriverLines(lines, maxLines) { line -> LINE_START.find(line)?.let { it.groupValues[1] in loggerNames } }
}
