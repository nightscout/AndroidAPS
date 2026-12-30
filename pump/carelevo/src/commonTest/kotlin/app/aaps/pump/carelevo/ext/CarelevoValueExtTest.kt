package app.aaps.pump.carelevo.ext

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pure-logic tests for the wire byte helpers in `CarelevoValueExt.kt`
 * (`convertBytesToHex`, `convertHexToByteArray`, `checkSum`, `checkSumV2`).
 */
internal class CarelevoValueExtTest {

    // ---------- convertBytesToHex ----------

    @Test
    fun `convertBytesToHex formats a single low byte with leading zero`() {
        assertEquals("0x00", byteArrayOf(0x00).convertBytesToHex())
        assertEquals("0x0a", byteArrayOf(0x0a).convertBytesToHex())
    }

    @Test
    fun `convertBytesToHex formats two-digit hex without extra padding`() {
        // 0x1B = 27 -> "1b"
        assertEquals("0x1b", byteArrayOf(0x1B).convertBytesToHex())
    }

    @Test
    fun `convertBytesToHex concatenates every byte with a 0x prefix each`() {
        assertEquals("0x1b0x64", byteArrayOf(0x1B, 0x64).convertBytesToHex())
    }

    @Test
    fun `convertBytesToHex renders negative bytes as their unsigned two's complement`() {
        assertEquals("0xff", byteArrayOf(0xFF.toByte()).convertBytesToHex())
        assertEquals("0x80", byteArrayOf(0x80.toByte()).convertBytesToHex())
    }

    @Test
    fun `convertBytesToHex of an empty array is the empty string`() {
        assertEquals("", byteArrayOf().convertBytesToHex())
    }

    // ---------- convertHexToByteArray ----------

    @Test
    fun `convertHexToByteArray parses a plain even-length hex string`() {
        assertEquals(listOf(0x1B.toByte(), 0x64.toByte()), "1B64".convertHexToByteArray().toList().toList())
    }

    @Test
    fun `convertHexToByteArray strips every 0x prefix`() {
        assertEquals(listOf(0x1B.toByte(), 0x64.toByte()), "0x1B0x64".convertHexToByteArray().toList().toList())
    }

    @Test
    fun `convertHexToByteArray strips whitespace`() {
        assertEquals(listOf(0x1B.toByte(), 0x64.toByte()), "0x1b 0x64".convertHexToByteArray().toList().toList())
    }

    @Test
    fun `convertHexToByteArray is case-insensitive`() {
        assertEquals(listOf(0x1B.toByte(), 0x64.toByte()), "1b64".convertHexToByteArray().toList().toList())
    }

    @Test
    fun `convertHexToByteArray parses a high byte to its signed value`() {
        // BigInteger("FF",16)=255 -> toByte() = -1
        assertEquals(listOf((-1).toByte()), "ff".convertHexToByteArray().toList().toList())
    }

    @Test
    fun `convertHexToByteArray of empty string is empty`() {
        assertTrue("".convertHexToByteArray().isEmpty())
    }

    @Test
    fun `convertHexToByteArray of an odd-length string yields empty`() {
        // (length % 2 == 0) gate is false for 3 chars -> nothing decoded.
        assertTrue("ABC".convertHexToByteArray().isEmpty())
    }

    @Test
    fun `convertHexToByteArray of invalid hex swallows the exception and yields empty`() {
        // BigInteger("ZZ",16) throws; it is caught and the accumulator stays empty.
        assertTrue("ZZ".convertHexToByteArray().isEmpty())
    }

    @Test
    fun `convertHexToByteArray decodes bytes up to the first invalid pair`() {
        // "1B" decodes, then "ZZ" throws and aborts the loop, keeping what was collected.
        assertEquals(listOf(0x1B.toByte()), "1BZZ".convertHexToByteArray().toList().toList())
    }

    @Test
    fun `bytes-to-hex-to-bytes round trips`() {
        val original = byteArrayOf(0x1B, 0x64, 0x00, 0xFF.toByte())
        val roundTripped = original.convertBytesToHex().convertHexToByteArray()
        assertEquals(listOf(*original.toTypedArray()), roundTripped.toList().toList())
    }

    // ---------- checkSum ----------

    @Test
    fun `checkSum returns true when the running xor matches the expected result`() {
        // 0 ^ 1 ^ 2 ^ 4 = 7
        assertTrue(byteArrayOf(0x01, 0x02, 0x04).checkSum(key = 0, result = 7))
    }

    @Test
    fun `checkSum returns false on a mismatch`() {
        assertFalse(byteArrayOf(0x01, 0x02, 0x04).checkSum(key = 0, result = 8))
    }

    @Test
    fun `checkSum folds in a non-zero key`() {
        // 0x10 ^ 0x01 = 0x11
        assertTrue(byteArrayOf(0x01).checkSum(key = 0x10, result = 0x11))
    }

    @Test
    fun `checkSum of an empty array equals the key byte`() {
        assertTrue(byteArrayOf().checkSum(key = 5, result = 5))
        assertFalse(byteArrayOf().checkSum(key = 5, result = 6))
    }

    @Test
    fun `checkSum compares only the low byte of result`() {
        // 263 & 0xFF = 7, so the high bits of result are ignored.
        assertTrue(byteArrayOf(0x01, 0x02, 0x04).checkSum(key = 0, result = 263))
    }

    // ---------- checkSumV2 ----------

    @Test
    fun `checkSumV2 returns the xor accumulation`() {
        assertEquals(7.toByte(), byteArrayOf(0x01, 0x02, 0x04).checkSumV2(key = 0))
    }

    @Test
    fun `checkSumV2 of an empty array equals the key byte`() {
        assertEquals(5.toByte(), byteArrayOf().checkSumV2(key = 5))
    }

    @Test
    fun `checkSumV2 folds in a non-zero key`() {
        assertEquals(0x11.toByte(), byteArrayOf(0x01).checkSumV2(key = 0x10))
    }

    @Test
    fun `checkSumV2 of a high byte with zero key is that byte`() {
        assertEquals(0xFF.toByte(), byteArrayOf(0xFF.toByte()).checkSumV2(key = 0))
    }

    @Test
    fun `checkSumV2 result satisfies checkSum for the same key`() {
        val data = byteArrayOf(0x1B, 0x64, 0x74)
        val computed = data.checkSumV2(key = 0)
        assertTrue(data.checkSum(key = 0, result = computed.toInt()))
    }
}
