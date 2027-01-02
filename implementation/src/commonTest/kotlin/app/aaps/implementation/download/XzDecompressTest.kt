package app.aaps.implementation.download

import app.aaps.implementation.download.VerifiedFileTestData.PAYLOAD
import app.aaps.implementation.download.VerifiedFileTestData.XZ_CRC32
import app.aaps.implementation.download.VerifiedFileTestData.XZ_CRC64
import app.aaps.implementation.download.VerifiedFileTestData.XZ_EMPTY
import app.aaps.implementation.download.VerifiedFileTestData.XZ_SHA256
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The real decoder of each platform: XZ for Java on the JVM, Foundation on iOS. These tests run on
 * both, so they also prove the two agree.
 */
class XzDecompressTest {

    @Test
    fun unpacksAFileWithACrc32Check() {
        assertContentEquals(PAYLOAD, xzDecompress(XZ_CRC32, 1024))
    }

    @Test
    fun unpacksAFileWithACrc64Check() {
        assertContentEquals(PAYLOAD, xzDecompress(XZ_CRC64, 1024))
    }

    @Test
    fun unpacksAFileWithASha256Check() {
        assertContentEquals(PAYLOAD, xzDecompress(XZ_SHA256, 1024))
    }

    @Test
    fun unpacksAnEmptyFile() {
        assertContentEquals(ByteArray(0), xzDecompress(XZ_EMPTY, 1024))
    }

    @Test
    fun acceptsAFileOfExactlyTheLimit() {
        assertContentEquals(PAYLOAD, xzDecompress(XZ_CRC32, PAYLOAD.size))
    }

    @Test
    fun refusesAFileThatUnpacksToMoreThanTheLimit() {
        val e = assertFailsWith<XzDecodeException> { xzDecompress(XZ_CRC32, PAYLOAD.size - 1) }
        assertTrue(e.tooLarge)
    }

    @Test
    fun refusesAFileThatIsCutOff() {
        val e = assertFailsWith<XzDecodeException> { xzDecompress(XZ_CRC32.copyOf(XZ_CRC32.size - 5), 1024) }
        assertFalse(e.tooLarge)
    }

    @Test
    fun refusesAFileWithABrokenCheck() {
        // The CRC32 of the block sits 24 bytes from the end (4 bytes check, 8 bytes index, 12 bytes footer).
        val at = XZ_CRC32.size - 24
        val broken = XZ_CRC32.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
        assertFailsWith<XzDecodeException> { xzDecompress(broken, 1024) }
    }

    @Test
    fun refusesSomethingThatIsNotXz() {
        val e = assertFailsWith<XzDecodeException> { xzDecompress(PAYLOAD, 1024) }
        assertFalse(e.tooLarge)
    }
}
