package app.aaps.core.interfaces.download

/**
 * A file for [VerifiedFileDownloader]: where it is, and how to know that it is the right one.
 *
 * The hash is the real protection. A web address can change hands or serve something else, but a
 * file whose hash does not match is never used, so any mirror of the same file is safe to list.
 *
 * The caller owns its source: it puts its own addresses and hash in its own code, and it reads the
 * file itself. The downloader never looks inside the file.
 *
 * @property urls the addresses to try, in this order. Each one must use `https`.
 * @property sha256 the SHA-256 of the file as the server gives it, so **before** it is unpacked, as 64 lower case hex
 *   digits. For a file that is not packed, this is the hash of the file itself. A file with another hash is never
 *   unpacked or used. Every address must give exactly the same file.
 * @property compression how the file is packed on the server.
 * @property maxDownloadBytes the most bytes accepted from the server, before unpacking. Keep it small:
 *   an `.xz` file can unpack to about 7000 times its size. For a file that is not packed, set it to the
 *   size of the file at least: the default is lower than the default of [maxPayloadBytes].
 * @property maxPayloadBytes the most bytes accepted after unpacking. It is checked when the whole file
 *   is unpacked, so it does not limit the memory that the unpacking uses.
 */
data class VerifiedFileSource(
    val urls: List<String>,
    val sha256: String,
    val compression: Compression,
    val maxDownloadBytes: Int = DEFAULT_MAX_DOWNLOAD_BYTES,
    val maxPayloadBytes: Int = DEFAULT_MAX_PAYLOAD_BYTES,
) {

    init {
        require(urls.isNotEmpty()) { "a source needs at least one address" }
        require(urls.all { it.startsWith("https://") }) { "every address must use https, but got $urls" }
        require(SHA256_PATTERN.matches(sha256)) { "the hash must be 64 lower case hex digits, but got '$sha256'" }
        require(maxDownloadBytes > 0 && maxPayloadBytes > 0) { "the size limits must be above zero, but got $maxDownloadBytes and $maxPayloadBytes" }
    }

    /** How a file is packed on the server. */
    enum class Compression {

        /** Not packed: the download is the file. */
        NONE,

        /** An `.xz` file, as made by `xz` or by Python's `lzma` module. */
        XZ,
    }

    companion object {

        const val DEFAULT_MAX_DOWNLOAD_BYTES = 4 * 1024
        const val DEFAULT_MAX_PAYLOAD_BYTES = 16 * 1024

        private val SHA256_PATTERN = Regex("[0-9a-f]{64}")
    }
}
