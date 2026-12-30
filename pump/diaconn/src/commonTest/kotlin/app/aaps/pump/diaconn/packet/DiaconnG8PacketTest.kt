package app.aaps.pump.diaconn.packet

import app.aaps.shared.tests.CommonTestBase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class DiaconnG8PacketTest : CommonTestBase() {

    @Test
    fun getCRCShouldCalculateCorrectly() {
        // Given
        val data = byteArrayOf(
            0xef.toByte(), 0x6E.toByte(), 0x01.toByte(), 0x00.toByte(),
            0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte(),
            0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte(),
            0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte(),
            0xff.toByte(), 0xff.toByte(), 0xff.toByte()
        )

        // When
        val crc = DiaconnG8Packet.getCRC(data, 19)

        // Then - CRC should be calculated consistently
        assertNotEquals(0, crc)
        // Verify it's reproducible
        assertEquals(crc, DiaconnG8Packet.getCRC(data, 19))
    }

    @Test
    fun defectShouldDetectWrongSOP() {
        // Given
        val data = ByteArray(20)
        data[0] = 0x00 // Wrong SOP (should be 0xef)

        // When
        val result = DiaconnG8Packet.defect(data)

        // Then
        assertEquals(98, result) // Start code check error
    }

    @Test
    fun defectShouldDetectWrongLength() {
        // Given
        val data = ByteArray(15) // Wrong length
        data[0] = 0xef.toByte()

        // When
        val result = DiaconnG8Packet.defect(data)

        // Then
        assertEquals(97, result) // Length check error
    }

    @Test
    fun defectShouldDetectWrongCRC() {
        // Given
        val data = ByteArray(20)
        data[0] = 0xef.toByte() // Correct SOP
        data[19] = 0x00 // Wrong CRC

        // When
        val result = DiaconnG8Packet.defect(data)

        // Then
        assertEquals(99, result) // CRC check error
    }

    @Test
    fun defectShouldPassValidPacket() {
        // Given
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[1] = 0x6E.toByte()
        for (i in 2 until 19) {
            data[i] = 0xff.toByte()
        }
        data[19] = DiaconnG8Packet.getCRC(data, 19)

        // When
        val result = DiaconnG8Packet.defect(data)

        // Then
        assertEquals(0, result) // No error
    }

    @Test
    fun defectShouldHandleBigPackets() {
        // Given
        val data = ByteArray(182)
        data[0] = 0xed.toByte() // SOP_BIG
        for (i in 1 until 181) {
            data[i] = 0xff.toByte()
        }
        data[181] = DiaconnG8Packet.getCRC(data, 181)

        // When
        val result = DiaconnG8Packet.defect(data)

        // Then
        assertEquals(0, result) // No error
    }

    @Test
    fun toHexShouldFormatCorrectly() {
        // Given
        val data = byteArrayOf(0xef.toByte(), 0x6E.toByte(), 0x01.toByte())

        // When
        val hex = DiaconnG8Packet.toHex(data)

        // Then
        assertEquals("ef 6e 01 ", hex)
    }

    @Test
    fun toNarrowHexShouldFormatCorrectly() {
        // Given
        val data = byteArrayOf(0xef.toByte(), 0x6E.toByte(), 0x01.toByte())

        // When
        val hex = DiaconnG8Packet.toNarrowHex(data)

        // Then
        assertEquals("ef6e01", hex)
    }

    @Test
    fun getByteToIntShouldHandleUnsignedValues() {
        // Given
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[4] = 0xFF.toByte() // 255 unsigned, -1 signed

        val buffer = DiaconnG8Packet.prefixDecode(data)

        // When
        val value = DiaconnG8Packet.getByteToInt(buffer)

        // Then
        assertEquals(255, value) // Should be unsigned
    }

    @Test
    fun getShortToIntShouldHandleLittleEndian() {
        // Given
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[4] = 0x39.toByte() // Low byte
        data[5] = 0x30.toByte() // High byte
        // Together: 0x3039 = 12345 in little endian

        val buffer = DiaconnG8Packet.prefixDecode(data)

        // When
        val value = DiaconnG8Packet.getShortToInt(buffer)

        // Then
        assertEquals(12345, value)
    }

    @Test
    fun getIntToIntShouldHandleLittleEndian() {
        // Given
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[4] = 0x15.toByte() // Byte 0
        data[5] = 0xCD.toByte() // Byte 1
        data[6] = 0x5B.toByte() // Byte 2
        data[7] = 0x07.toByte() // Byte 3
        // Together: 0x075BCD15 = 123456789 in little endian

        val buffer = DiaconnG8Packet.prefixDecode(data)

        // When
        val value = DiaconnG8Packet.getIntToInt(buffer)

        // Then
        assertEquals(123456789, value)
    }

    @Test
    fun prefixDecodeShouldPositionBufferCorrectly() {
        // Given
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[1] = 0x6E.toByte()
        data[2] = 0x01.toByte()
        data[3] = 0x00.toByte()
        data[4] = 0x42.toByte() // First data byte

        // When
        val buffer = DiaconnG8Packet.prefixDecode(data)

        // Then
        assertEquals(4, buffer.position()) // Should skip header
        assertEquals(0x42.toByte(), buffer.get()) // Should read first data byte
    }

    @Test
    fun constantsShouldBeCorrect() {
        // Verify packet constants
        assertEquals(20, DiaconnG8Packet.MSG_LEN)
        assertEquals(182, DiaconnG8Packet.MSG_LEN_BIG)
        assertEquals(0xef.toByte(), DiaconnG8Packet.SOP)
        assertEquals(0xed.toByte(), DiaconnG8Packet.SOP_BIG)
        assertEquals(1, DiaconnG8Packet.MSG_TYPE_LOC)
        assertEquals(2, DiaconnG8Packet.MSG_SEQ_LOC)
        assertEquals(4.toByte(), DiaconnG8Packet.BT_MSG_DATA_LOC)
        assertEquals(0xff.toByte(), DiaconnG8Packet.MSG_PAD)
        assertEquals(0x00.toByte(), DiaconnG8Packet.MSG_CON_END)
        assertEquals(0x01.toByte(), DiaconnG8Packet.MSG_CON_CONTINUE)
    }
}
