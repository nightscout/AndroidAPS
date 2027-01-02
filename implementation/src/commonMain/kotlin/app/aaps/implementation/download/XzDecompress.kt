package app.aaps.implementation.download

/**
 * Unpacks an `.xz` file.
 *
 * Android and the desktop use the XZ for Java library, iOS uses Foundation's LZMA.
 *
 * Only for a file whose hash was checked before: the whole file is unpacked before [maxBytes] is checked, and on iOS a
 * harmful file could ask for a very large work buffer in its header. [VerifiedFileFetcher] checks the hash first.
 *
 * @throws XzDecodeException when the input is not a valid `.xz` file, or when it unpacks to more
 *   than [maxBytes] bytes.
 */
internal expect fun xzDecompress(input: ByteArray, maxBytes: Int): ByteArray

/**
 * [xzDecompress] could not give a result.
 *
 * @property tooLarge true when the file could be read but unpacks to more than the limit.
 */
internal class XzDecodeException(message: String, val tooLarge: Boolean = false) : Exception(message)

/** The check both platforms do after unpacking. */
internal fun checkUnpackedSize(size: Long, maxBytes: Int) {
    if (size > maxBytes) throw XzDecodeException("the file unpacks to $size bytes, more than $maxBytes", tooLarge = true)
}
