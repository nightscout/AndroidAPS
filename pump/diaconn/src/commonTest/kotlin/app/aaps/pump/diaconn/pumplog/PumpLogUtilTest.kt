package app.aaps.pump.diaconn.pumplog

import app.aaps.pump.diaconn.common.LeBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PumpLogUtilTest {

    /** As a log record writes its time: "2026-11-11 18:55:12". */
    private val logTime = Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")

    @Test
    fun getTypeShouldExtractUpperTwoBits() {
        // Type is stored in upper 2 bits (bits 6-7)
        // Format: TTXXXXXX where T=type, X=kind

        // Type 0 (binary: 00xxxxxx)
        assertEquals(0.toByte(), PumpLogUtil.getType(0b00111111.toByte()))

        // Type 1 (binary: 01xxxxxx)
        assertEquals(1.toByte(), PumpLogUtil.getType(0b01000000.toByte()))
        assertEquals(1.toByte(), PumpLogUtil.getType(0b01111111.toByte()))

        // Type 2 (binary: 10xxxxxx)
        assertEquals(2.toByte(), PumpLogUtil.getType(0b10000000.toByte()))
        assertEquals(2.toByte(), PumpLogUtil.getType(0b10111111.toByte()))

        // Type 3 (binary: 11xxxxxx)
        assertEquals(3.toByte(), PumpLogUtil.getType(0b11000000.toByte()))
        assertEquals(3.toByte(), PumpLogUtil.getType(0b11111111.toByte()))
    }

    @Test
    fun getKindShouldExtractLowerSixBits() {
        // Kind is stored in lower 6 bits (bits 0-5)
        // Format: XXKKKKKK where X=type, K=kind

        // Kind 0 (binary: xx000000)
        assertEquals(0.toByte(), PumpLogUtil.getKind(0b00000000.toByte()))
        assertEquals(0.toByte(), PumpLogUtil.getKind(0b11000000.toByte()))

        // Kind 1 (binary: xx000001)
        assertEquals(1.toByte(), PumpLogUtil.getKind(0b00000001.toByte()))
        assertEquals(1.toByte(), PumpLogUtil.getKind(0b11000001.toByte()))

        // Kind 63 (binary: xx111111) - maximum 6-bit value
        assertEquals(63.toByte(), PumpLogUtil.getKind(0b00111111.toByte()))
        assertEquals(63.toByte(), PumpLogUtil.getKind(0b11111111.toByte()))

        // Example: Type 2, Kind 8 (binary: 10001000)
        val combined = 0b10001000.toByte()
        assertEquals(2.toByte(), PumpLogUtil.getType(combined))
        assertEquals(8.toByte(), PumpLogUtil.getKind(combined))
    }

    @Test
    fun hexStringToByteArrayShouldConvertValidHexString() {
        // Simple single byte
        assertContentEquals(byteArrayOf(0x00), PumpLogUtil.hexStringToByteArray("00"))
        assertContentEquals(byteArrayOf(0xFF.toByte()), PumpLogUtil.hexStringToByteArray("FF"))

        // Multiple bytes
        assertContentEquals(byteArrayOf(0x01, 0x02), PumpLogUtil.hexStringToByteArray("0102"))
        assertContentEquals(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte()), PumpLogUtil.hexStringToByteArray("AABBCC"))

        // Mixed case
        assertContentEquals(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte()), PumpLogUtil.hexStringToByteArray("aAbBcC"))

        // Real packet example (4 bytes timestamp + 1 byte type/kind)
        assertContentEquals(byteArrayOf(0x23, 0xC1.toByte(), 0xAB.toByte(), 0x64, 0x08), PumpLogUtil.hexStringToByteArray("23C1AB6408"))
    }

    @Test
    fun hexStringToByteArrayShouldHandleEmptyString() {
        assertContentEquals(byteArrayOf(), PumpLogUtil.hexStringToByteArray(""))
    }

    @Test
    fun isPumpVersionGeShouldCompareMajorVersions() {
        // Major version greater
        assertTrue(PumpLogUtil.isPumpVersionGe("3.0", 2, 63))
        assertTrue(PumpLogUtil.isPumpVersionGe("3.50", 2, 63))

        // Major version less
        assertFalse(PumpLogUtil.isPumpVersionGe("1.99", 2, 0))
        assertFalse(PumpLogUtil.isPumpVersionGe("1.0", 2, 0))
    }

    @Test
    fun isPumpVersionGeShouldCompareMinorVersionsWhenMajorEqual() {
        // Minor version greater
        assertTrue(PumpLogUtil.isPumpVersionGe("2.64", 2, 63))
        assertTrue(PumpLogUtil.isPumpVersionGe("2.100", 2, 63))

        // Minor version equal
        assertTrue(PumpLogUtil.isPumpVersionGe("2.63", 2, 63))

        // Minor version less
        assertFalse(PumpLogUtil.isPumpVersionGe("2.62", 2, 63))
        assertFalse(PumpLogUtil.isPumpVersionGe("2.0", 2, 63))
    }

    @Test
    fun isPumpVersionGeShouldHandleVersionsWithNonDigits() {
        // Version strings might have extra characters
        assertTrue(PumpLogUtil.isPumpVersionGe("v2.63", 2, 63))
        assertTrue(PumpLogUtil.isPumpVersionGe("2.63.1", 2, 63))
        assertTrue(PumpLogUtil.isPumpVersionGe("version 3.50", 2, 63))
    }

    @Test
    fun getTypeShouldHandleFromHexString() {
        // Test the overload that takes a hex string
        // Byte at position 4 contains type/kind: 0x08 = type 0, kind 8
        assertEquals(0.toByte(), PumpLogUtil.getType("23C1AB6408"))

        // 0x48 = 0b01001000 = type 1, kind 8
        assertEquals(1.toByte(), PumpLogUtil.getType("23C1AB6448"))

        // 0x88 = 0b10001000 = type 2, kind 8
        assertEquals(2.toByte(), PumpLogUtil.getType("23C1AB6488"))

        // 0xC8 = 0b11001000 = type 3, kind 8
        assertEquals(3.toByte(), PumpLogUtil.getType("23C1AB64C8"))
    }

    @Test
    fun getKindShouldHandleFromHexString() {
        // Test the overload that takes a hex string
        // Byte at position 4 contains type/kind

        // 0x08 = 0b00001000 = type 0, kind 8
        assertEquals(8.toByte(), PumpLogUtil.getKind("23C1AB6408"))

        // 0x0A = 0b00001010 = type 0, kind 10
        assertEquals(10.toByte(), PumpLogUtil.getKind("23C1AB640A"))

        // 0x3F = 0b00111111 = type 0, kind 63 (max kind value)
        assertEquals(63.toByte(), PumpLogUtil.getKind("23C1AB643F"))
    }

    @Test
    fun getDttmShouldConvertTimestampFromABuffer() {
        // Test timestamp conversion from a buffer
        val buffer = LeBuffer.wrap(byteArrayOf(0x23, 0xC1.toByte(), 0xAB.toByte(), 0x64))

        val result = PumpLogUtil.getDttm(buffer)

        // Should return a formatted date string in "yyyy-MM-dd HH:mm:ss" format
        assertTrue(logTime.matches(result), result)
    }

    @Test
    fun getDttmShouldConvertTimestampFromHexString() {
        // Test timestamp conversion from hex string
        // First 4 bytes are timestamp in little-endian format
        val result = PumpLogUtil.getDttm("23C1AB6408")

        // Should return a formatted date string in "yyyy-MM-dd HH:mm:ss" format
        assertTrue(logTime.matches(result), result)

        // The same timestamp should produce the same result
        val buffer = LeBuffer.wrap(byteArrayOf(0x23, 0xC1.toByte(), 0xAB.toByte(), 0x64))
        val bufferResult = PumpLogUtil.getDttm(buffer)

        assertEquals(bufferResult, result)
    }
}
