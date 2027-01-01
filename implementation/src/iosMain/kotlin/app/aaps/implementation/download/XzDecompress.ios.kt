package app.aaps.implementation.download

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSData
import platform.Foundation.NSDataCompressionAlgorithmLZMA
import platform.Foundation.NSError
import platform.Foundation.create
import platform.Foundation.decompressedDataUsingAlgorithm

/**
 * Foundation's LZMA reads the `.xz` container (`NSData.decompressed(using: .lzma)`
 * in Swift). It cannot stop half way, see the limitation on [xzDecompress].
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal actual fun xzDecompress(input: ByteArray, maxBytes: Int): ByteArray {
    if (input.isEmpty()) throw XzDecodeException("the file is empty")
    val packed = input.usePinned { NSData.create(bytes = it.addressOf(0), length = input.size.convert()) }
    val unpacked = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        packed.decompressedDataUsingAlgorithm(NSDataCompressionAlgorithmLZMA, error.ptr)
            ?: throw XzDecodeException(error.value?.localizedDescription ?: "not a valid xz file")
    }
    // Before the copy below.
    checkUnpackedSize(unpacked.length.toLong(), maxBytes)
    val size = unpacked.length.toInt()
    if (size == 0) return ByteArray(0)
    val bytes = unpacked.bytes ?: throw XzDecodeException("the unpacked data could not be read")
    return bytes.reinterpret<ByteVar>().readBytes(size)
}
