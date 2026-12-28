package app.aaps.core.utils

import kotlin.test.Test
import kotlin.test.assertEquals

class Crc32Test {

    @Test
    fun crcOfTheStandardCheckText() {
        // The check value every CRC-32 implementation is tested with.
        assertEquals(0xCBF43926L, Crc32.of("123456789".encodeToByteArray()))
        assertEquals(0L, Crc32.of(ByteArray(0)))
    }

    @Test
    fun theValueIsUnsigned() {
        // The CRC of a single 0x00 byte has its top bit set: a signed Int would make it negative.
        assertEquals(0xD202EF8DL, Crc32.of(byteArrayOf(0)))
    }
}
