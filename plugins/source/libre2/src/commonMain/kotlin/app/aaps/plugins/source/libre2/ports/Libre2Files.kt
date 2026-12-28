package app.aaps.plugins.source.libre2.ports

/**
 * The files of the driver on this phone, in the private storage of the app. A path is relative to that storage, with `/`.
 *
 * Each function throws when the storage fails. A file that is not there is no failure.
 */
interface Libre2Files {

    /** The names of the files in [folder], sorted. Empty when there is no such folder. */
    fun names(folder: String): List<String>

    /** The whole file, or null when it is not there. */
    fun read(path: String): ByteArray?

    /** Writes the whole file, also its folder. A killed app leaves the old file or the new one, never half of one. */
    fun write(path: String, bytes: ByteArray)

    /** Adds [text] at the end of the file. Makes the file and its folder when they are not there. */
    fun append(path: String, text: String)

    /** In bytes, 0 when the file is not there. */
    fun size(path: String): Long

    fun delete(path: String)

    /** With all that is in it. */
    fun deleteFolder(folder: String)
}

/** The log file of the app, which also has the lines of this driver. */
fun interface Libre2AppLog {

    /** The last lines of the log, oldest first, from at most [maxBytes] of it. Empty when there is no log yet. */
    fun lastLines(maxBytes: Long): List<String>
}
