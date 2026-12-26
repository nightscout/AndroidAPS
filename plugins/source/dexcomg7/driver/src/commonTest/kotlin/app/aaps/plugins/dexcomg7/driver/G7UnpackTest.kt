package app.aaps.plugins.dexcomg7.driver

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Each platform has its own unpacking, so each runs this. The packed data was made with zlib. */
class G7UnpackTest {

    private val text = "G7 ".repeat(20) + "end"
    private val zlib = Base64.decode("eJxzN1dwJxel5qUAAKNNDZA=")
    private val gzip = Base64.decode("H4sIAAAAAAAACnM3V3AnF6XmpQAAv28i+j8AAAA=")

    @Test
    fun `zlib and gzip data is unpacked`() {
        assertEquals(text, g7Unpack(zlib, gzip = false, maxBytes = 1_000)?.decodeToString())
        assertEquals(text, g7Unpack(gzip, gzip = true, maxBytes = 1_000)?.decodeToString())
    }

    @Test
    fun `data of exactly the limit is given and one byte more is not`() {
        assertEquals(text, g7Unpack(zlib, gzip = false, maxBytes = text.length)?.decodeToString())
        assertNull(g7Unpack(zlib, gzip = false, maxBytes = text.length - 1))
        assertNull(g7Unpack(gzip, gzip = true, maxBytes = text.length - 1))
    }

    @Test
    fun `damaged and cut and other data gives nothing`() {
        assertNull(g7Unpack(zlib.copyOf(zlib.size - 6), gzip = false, maxBytes = 1_000))
        assertNull(g7Unpack(gzip.copyOf(gzip.size - 12), gzip = true, maxBytes = 1_000))
        assertNull(g7Unpack(zlib, gzip = true, maxBytes = 1_000))
        assertNull(g7Unpack(gzip, gzip = false, maxBytes = 1_000))
        assertNull(g7Unpack(ByteArray(0), gzip = false, maxBytes = 1_000))
        assertNull(g7Unpack("no packed data".encodeToByteArray(), gzip = false, maxBytes = 1_000))
    }
}
