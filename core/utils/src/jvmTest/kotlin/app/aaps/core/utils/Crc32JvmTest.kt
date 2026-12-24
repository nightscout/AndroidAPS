package app.aaps.core.utils

import java.util.zip.CRC32
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** [Crc32] against `java.util.zip.CRC32`, which the Omnipod and zip code used before. */
class Crc32JvmTest {

    @Test
    fun theCrcIsTheOneJavaUtilZipComputes() {
        val random = Random(7)
        repeat(500) {
            val data = random.nextBytes(random.nextInt(0, 5000))
            val expected = CRC32().apply { update(data) }.value
            assertEquals(expected, Crc32.of(data))
        }
    }
}
