package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogStatusInquireResponsePacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is LogStatusInquireResponsePacket) {
                it.aapsLogger = aapsLogger
                it.dateUtil = dateUtil
                it.diaconnG8Pump = diaconnG8Pump
        }
        true
    }

    @BeforeTest
    fun setup() {
        diaconnG8Pump = DiaconnG8Pump(aapsLogger, dateUtil, decimalFormatter)
    }

    @Test
    fun handleMessageShouldParseLogStatus() {
        // Given - Last log 1500, wrapping count 5
        val packet = LogStatusInquireResponsePacket(packetInjector)
        val data = createValidPacket(lastLogNum = 1500, wrappingCount = 5)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(1500, diaconnG8Pump.pumpLastLogNum)
        assertEquals(5, diaconnG8Pump.pumpWrappingCount)
    }

    @Test
    fun handleMessageShouldHandleZeroLogNumber() {
        // Given - No logs yet (new pump)
        val packet = LogStatusInquireResponsePacket(packetInjector)
        val data = createValidPacket(lastLogNum = 0, wrappingCount = 0)

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(0, diaconnG8Pump.pumpLastLogNum)
        assertEquals(0, diaconnG8Pump.pumpWrappingCount)
    }

    @Test
    fun handleMessageShouldHandleMaxLogNumber() {
        // Given - Maximum log storage (65535 logs)
        val packet = LogStatusInquireResponsePacket(packetInjector)
        val data = createValidPacket(lastLogNum = 65535, wrappingCount = 255)

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(65535, diaconnG8Pump.pumpLastLogNum)
        assertEquals(255, diaconnG8Pump.pumpWrappingCount)
    }

    @Test
    fun handleMessageShouldHandleLargeLogNumber() {
        // Given - Large log number after wrapping
        val packet = LogStatusInquireResponsePacket(packetInjector)
        val data = createValidPacket(lastLogNum = 50000, wrappingCount = 10)

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(50000, diaconnG8Pump.pumpLastLogNum)
        assertEquals(10, diaconnG8Pump.pumpWrappingCount)
    }

    @Test
    fun handleMessageShouldHandleMultipleWrappings() {
        // Given - Multiple wrappings (pump used for long time)
        val packet = LogStatusInquireResponsePacket(packetInjector)
        val data = createValidPacket(lastLogNum = 32000, wrappingCount = 100)

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(32000, diaconnG8Pump.pumpLastLogNum)
        assertEquals(100, diaconnG8Pump.pumpWrappingCount)
    }

    @Test
    fun handleMessageShouldFailOnInvalidResult() {
        // Given
        val packet = LogStatusInquireResponsePacket(packetInjector)
        val data = createPacketWithResult(17) // CRC error

        // When
        packet.handleMessage(data)

        // Then
        assertTrue(packet.failed)
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = LogStatusInquireResponsePacket(packetInjector)
        val data = ByteArray(20)
        data[0] = 0x00 // Wrong SOP

        // When
        packet.handleMessage(data)

        // Then
        assertTrue(packet.failed)
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = LogStatusInquireResponsePacket(packetInjector)

        // Then
        assertEquals(0x96.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = LogStatusInquireResponsePacket(packetInjector)

        // Then
        assertEquals("PUMP_LOG_STATUS_INQUIRE_RESPONSE", packet.friendlyName)
    }

    private fun createValidPacket(lastLogNum: Int, wrappingCount: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte() // SOP
        data[1] = 0x96.toByte() // msgType
        data[2] = 0x01.toByte() // seq
        data[3] = 0x00.toByte() // con_end
        data[4] = 16.toByte()   // result (success)
        data[5] = (lastLogNum and 0xFF).toByte() // lastLogNum low byte
        data[6] = ((lastLogNum shr 8) and 0xFF).toByte() // lastLogNum high byte
        data[7] = wrappingCount.toByte()

        for (i in 8 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }

    private fun createPacketWithResult(result: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[1] = 0x96.toByte()
        data[2] = 0x01.toByte()
        data[3] = 0x00.toByte()
        data[4] = result.toByte()

        for (i in 5 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }
}
