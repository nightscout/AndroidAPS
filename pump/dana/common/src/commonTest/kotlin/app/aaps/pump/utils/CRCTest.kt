package app.aaps.pump.utils

import kotlin.test.Test
import kotlin.test.assertEquals

class CRCTest {

    @Test
    fun getCrc16Test() {
        val data = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0)
        assertEquals(27649.toShort(), CRC.getCrc16(data, 0, 10))
    }
}