package app.aaps.core.interfaces.remotekeys

/**
 * Some device drivers need a certificate or a private key to talk to the device. That material
 * must not be in this repository. Instead, the file is downloaded once from one or more web
 * addresses, checked against [sha256] and kept in the settings of the phone. See
 * [RemoteKeyStore].
 *
 * The hash is the real protection. A web address can change hands or serve something else, but a
 * file whose hash does not match is never used, so any mirror of the same file is safe to list.
 *
 * The driver owns its source: it puts its own addresses and hash in its own code, and it reads the
 * file itself. The store never looks inside the file.
 *
 * @property id a short name for this file, for example `sensor_name`. It becomes part of the settings
 *   key, so it must stay the same between releases. Lower case letters, digits and `_` only.
 * @property urls the addresses to try, in this order. Each one must use `https`.
 * @property sha256 the SHA-256 of the file **after** it is unpacked, as 64 lower case hex digits.
 *   A release that pins a new hash makes every phone download the new file once.
 * @property compression how the file is packed on the server.
 * @property maxDownloadBytes the most bytes accepted from the server, before unpacking. Keep it small:
 *   an `.xz` file can unpack to about 7000 times its size.
 * @property maxPayloadBytes the most bytes accepted after unpacking. It is checked when the whole file
 *   is unpacked, so it does not limit the memory that the unpacking uses.
 */
data class RemoteKeySource(
    val id: String,
    val urls: List<String>,
    val sha256: String,
    val compression: Compression,
    val maxDownloadBytes: Int = DEFAULT_MAX_DOWNLOAD_BYTES,
    val maxPayloadBytes: Int = DEFAULT_MAX_PAYLOAD_BYTES,
) {

    init {
        require(ID_PATTERN.matches(id)) { "id '$id' may only hold a-z, 0-9 and _, 1 to 40 characters" }
        require(urls.isNotEmpty()) { "source '$id' has no address" }
        require(urls.all { it.startsWith("https://") }) { "every address of source '$id' must use https" }
        require(SHA256_PATTERN.matches(sha256)) { "the hash of source '$id' must be 64 lower case hex digits" }
        require(maxDownloadBytes > 0 && maxPayloadBytes > 0) { "the size limits of source '$id' must be above zero" }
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

        private val ID_PATTERN = Regex("[a-z0-9_]{1,40}")
        private val SHA256_PATTERN = Regex("[0-9a-f]{64}")
    }
}
