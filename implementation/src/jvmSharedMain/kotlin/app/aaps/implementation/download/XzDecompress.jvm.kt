package app.aaps.implementation.download

import org.tukaani.xz.XZInputStream
import java.io.ByteArrayInputStream
import java.io.IOException

/**
 * The most memory a file may ask for, in KiB. This is just enough for `xz -9`, the highest preset.
 * A file can use that preset, so do not lower it. It only stops a harmful file that asks for more.
 */
private const val MEMORY_LIMIT_KIB = 65 * 1024

internal actual fun xzDecompress(input: ByteArray, maxBytes: Int): ByteArray {
    val unpacked = try {
        XZInputStream(ByteArrayInputStream(input), MEMORY_LIMIT_KIB).use { it.readBytes() }
    } catch (e: IOException) {
        // XZ for Java reports a bad header, a broken check and a cut off file all as an IOException.
        throw XzDecodeException(e.message ?: "not a valid xz file")
    }
    checkUnpackedSize(unpacked.size.toLong(), maxBytes)
    return unpacked
}
