package app.aaps.plugins.dexcomoneplus

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream

internal actual fun onePlusUnpack(packed: ByteArray, gzip: Boolean, maxBytes: Int): ByteArray? = try {
    val source = packed.inputStream()
    (if (gzip) GZIPInputStream(source) else InflaterInputStream(source)).use { input ->
        val unpacked = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        var read = input.read(buffer)
        while (read >= 0 && unpacked.size() + read <= maxBytes) {
            unpacked.write(buffer, 0, read)
            read = input.read(buffer)
        }
        // Not at the end: the next piece went over the limit.
        if (read < 0) unpacked.toByteArray() else null
    }
} catch (_: IOException) {
    null
}
