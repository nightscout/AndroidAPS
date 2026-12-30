package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConfirmReportPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is ConfirmReportPacket) {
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
    fun handleMessageShouldParseConfirmReport() {
        // Given - Confirm report for temp basal (0x0A)
        val packet = ConfirmReportPacket(packetInjector)
        val data = createValidPacket(reqMsgType = 0x0A)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(0x0A, packet.reqMsgType)
    }

    @Test
    fun handleMessageShouldHandleDifferentMessageTypes() {
        // Test various message types
        val messageTypes = listOf(0x06, 0x07, 0x08, 0x0A, 0x0B)

        messageTypes.forEach { msgType ->
            val packet = ConfirmReportPacket(packetInjector)
            val data = createValidPacket(reqMsgType = msgType)

            packet.handleMessage(data)

            assertFalse(packet.failed)
            assertEquals(msgType, packet.reqMsgType)
        }
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = ConfirmReportPacket(packetInjector)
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
        val packet = ConfirmReportPacket(packetInjector)

        // Then
        assertEquals(0xE8.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = ConfirmReportPacket(packetInjector)

        // Then
        assertEquals("PUMP_CONFIRM_REPORT", packet.friendlyName)
    }

    private fun createValidPacket(reqMsgType: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[1] = 0xE8.toByte()
        data[2] = 0x01.toByte()
        data[3] = 0x00.toByte()
        data[4] = reqMsgType.toByte()

        for (i in 5 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }
}
