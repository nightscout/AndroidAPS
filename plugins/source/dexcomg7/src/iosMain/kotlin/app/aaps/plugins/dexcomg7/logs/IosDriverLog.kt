package app.aaps.plugins.dexcomg7.logs

import app.aaps.core.interfaces.logging.IosLogFile
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileHandle
import platform.Foundation.closeFile
import platform.Foundation.fileHandleForReadingAtPath
import platform.Foundation.readDataToEndOfFile
import platform.Foundation.seekToEndOfFile
import platform.Foundation.seekToFileOffset
import platform.posix.memcpy

/** Reads the driver lines back out of the iOS log file. Only its last [LOG_TAIL_BYTES] are read. */
@OptIn(ExperimentalForeignApi::class)
internal object IosDriverLog {

    /** @return the lines of the driver, oldest first. Empty when there is no log file yet */
    fun read(path: String? = IosLogFile.directory()?.let { "$it/${IosLogFile.NAME}" }): List<String> =
        path?.let { keepDriverLines(tail(it, LOG_TAIL_BYTES), ours = IosLogLines::ours) }.orEmpty()

    fun tail(path: String, maxBytes: Long): List<String> {
        val file = NSFileHandle.fileHandleForReadingAtPath(path) ?: return emptyList()
        val length = file.seekToEndOfFile().toLong()
        val from = (length - maxBytes).coerceAtLeast(0L)
        file.seekToFileOffset(from.convert())
        val block = file.readDataToEndOfFile().toByteArray()
        file.closeFile()
        // The block can start in the middle of a character too, so not through NSString, which gives null for that
        return linesOfTail(block.decodeToString(), fromStart = from == 0L)
    }

    private fun NSData.toByteArray(): ByteArray = ByteArray(length.toInt()).also { target ->
        if (target.isNotEmpty()) target.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
    }
}
