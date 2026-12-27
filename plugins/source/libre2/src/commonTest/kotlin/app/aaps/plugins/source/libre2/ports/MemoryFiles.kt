package app.aaps.plugins.source.libre2.ports

/** The files of the driver in memory, for the tests on every platform. */
internal class MemoryFiles : Libre2Files {

    private val files = mutableMapOf<String, ByteArray>()

    override fun names(folder: String): List<String> =
        files.keys.filter { it.startsWith("$folder/") }.map { it.removePrefix("$folder/") }.filter { '/' !in it }.sorted()

    override fun read(path: String): ByteArray? = files[path]?.copyOf()

    override fun write(path: String, bytes: ByteArray) {
        files[path] = bytes.copyOf()
    }

    override fun append(path: String, text: String) {
        files[path] = (files[path] ?: ByteArray(0)) + text.encodeToByteArray()
    }

    override fun size(path: String): Long = files[path]?.size?.toLong() ?: 0L

    override fun delete(path: String) {
        files -= path
    }

    override fun deleteFolder(folder: String) {
        files.keys.removeAll { it.startsWith("$folder/") }
    }
}
