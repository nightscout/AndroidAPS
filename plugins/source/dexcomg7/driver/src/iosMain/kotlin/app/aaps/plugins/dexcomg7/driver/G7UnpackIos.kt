package app.aaps.plugins.dexcomg7.driver

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_FINISH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream

/** The largest window of zlib data, and what is added to it for gzip data. */
private const val WINDOW_BITS = 15
private const val GZIP = 16

@OptIn(ExperimentalForeignApi::class)
internal actual fun g7Unpack(packed: ByteArray, gzip: Boolean, maxBytes: Int): ByteArray? {
    if (packed.isEmpty()) return null
    // One more than allowed, so data that is too long is seen
    val unpacked = ByteArray(maxBytes + 1)
    return memScoped {
        val stream = alloc<z_stream>()
        stream.zalloc = null
        stream.zfree = null
        stream.opaque = null
        packed.usePinned { source ->
            unpacked.usePinned { target ->
                stream.next_in = source.addressOf(0).reinterpret<UByteVar>()
                stream.avail_in = packed.size.convert()
                if (inflateInit2_(stream.ptr, if (gzip) WINDOW_BITS + GZIP else WINDOW_BITS, ZLIB_VERSION, sizeOf<z_stream>().convert()) != Z_OK) return@memScoped null
                stream.next_out = target.addressOf(0).reinterpret<UByteVar>()
                stream.avail_out = unpacked.size.convert()
                // All of it in one call: anything else than the end is damaged, cut or too long
                val result = inflate(stream.ptr, Z_FINISH)
                val size = unpacked.size - stream.avail_out.toInt()
                inflateEnd(stream.ptr)
                if (result == Z_STREAM_END && size <= maxBytes) unpacked.copyOf(size) else null
            }
        }
    }
}
