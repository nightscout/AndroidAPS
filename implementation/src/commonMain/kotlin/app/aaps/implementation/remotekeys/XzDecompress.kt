package app.aaps.implementation.remotekeys

/**
 * Unpacks an `.xz` file.
 *
 * Android and the desktop use the XZ for Java library, iOS uses Foundation's LZMA.
 *
 * **Known limitation:** the whole file is unpacked before [maxBytes] is checked. With the
 * default download limit of 4 KB, the unpacked data cannot be more than about 28 MB. On iOS only, a
 * harmful file can also ask for a very large work buffer in its header. Android and the desktop refuse
 * such a file. We accept this on purpose, because a driver only lists addresses that it trusts. If a
 * source ever comes from a less trusted place, this is the spot to add a guard.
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
internal fun ByteArray.checkUnpackedSize(maxBytes: Int): ByteArray {
    if (size > maxBytes) throw XzDecodeException("the file unpacks to $size bytes, more than $maxBytes", tooLarge = true)
    return this
}
