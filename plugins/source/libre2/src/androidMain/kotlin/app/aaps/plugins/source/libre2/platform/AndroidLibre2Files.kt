package app.aaps.plugins.source.libre2.platform

import app.aaps.plugins.source.libre2.ports.Libre2AppLog
import app.aaps.plugins.source.libre2.ports.Libre2Files
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** @param root the private folder of the app. Asked at each use, so building the DI graph does no disk work. */
class AndroidLibre2Files(private val root: () -> File) : Libre2Files {

    override fun names(folder: String): List<String> {
        val dir = file(folder)
        if (!dir.exists()) return emptyList()
        return (dir.listFiles { it.isFile } ?: throw IOException("Could not read the folder $folder")).map { it.name }.sorted()
    }

    override fun read(path: String): ByteArray? = file(path).let { if (it.exists()) it.readBytes() else null }

    override fun write(path: String, bytes: ByteArray) {
        val target = file(path)
        target.parentFile?.mkdirs()
        val temp = File(target.path + ".tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(target)) {
            target.writeBytes(bytes)
            temp.delete()
        }
    }

    override fun append(path: String, text: String) {
        val target = file(path)
        target.parentFile?.mkdirs()
        target.appendText(text)
    }

    override fun size(path: String): Long = file(path).length()

    override fun delete(path: String) {
        val target = file(path)
        if (target.exists() && !target.delete()) throw IOException("Could not delete the file ${target.name}")
    }

    override fun deleteFolder(folder: String) {
        file(folder).deleteRecursively()
    }

    private fun file(path: String) = File(root(), path)
}

/** @param directory the folder `logback.xml` writes to, from `LoggerUtils.logDirectory`. */
class AndroidLibre2AppLog(private val directory: () -> String) : Libre2AppLog {

    /**
     * The first line of the block is dropped, because reading from a byte offset almost always starts in the middle of a
     * line. Nothing is dropped when the whole file fits in the block.
     */
    override fun lastLines(maxBytes: Long): List<String> {
        val file = File(directory(), CURRENT_FILE)
        if (!file.isFile) return emptyList()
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

    companion object {

        /** The name of the file that is being written now. Older ones are zipped. */
        const val CURRENT_FILE = "AndroidAPS.log"
    }
}
