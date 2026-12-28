package app.aaps.implementation.remotekeys

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The memory limit of XZ for Java. iOS has no such limit, so this test is not in commonTest. */
class XzDecompressMemoryLimitTest {

    @Test
    fun refusesASmallFileThatAsksForALargeWorkBuffer() {
        // 487 times the letter x, in a valid file of 68 bytes that asks for 128 MiB.
        val file = Base64.decode("/Td6WFoAAAFpIt42AgAhAR4AAACbB1Fm4AHmAAhdADxv+73XOyAAAFGD9WIAASDnAwAAAMpluEw+MA2LAgAAAAABWVo=")

        val e = assertFailsWith<XzDecodeException> { xzDecompress(file, 1024) }

        assertFalse(e.tooLarge)
        assertTrue("memory" in e.message.orEmpty(), "refused for another reason: ${e.message}")
    }
}
