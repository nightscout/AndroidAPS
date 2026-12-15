package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InjectionBlockReportPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is InjectionBlockReportPacket) {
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
    fun handleMessageShouldParseInjectionBlockFields() {
        // Given
        val packet = InjectionBlockReportPacket(packetInjector)
        val data = createValidPacket(
            grade = 2,
            process = 1,
            remainAmount = 12345, // 123.45 units
            type = 3
        )

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(2, diaconnG8Pump.injectionBlockGrade)
        assertEquals(1, diaconnG8Pump.injectionBlockProcess)
        assertEquals(123.45, diaconnG8Pump.injectionBlockRemainAmount, 0.01)
        assertEquals(3, diaconnG8Pump.injectionBlockType)
    }

    @Test
    fun handleMessageShouldHandleCriticalGrade() {
        // Given
        val packet = InjectionBlockReportPacket(packetInjector)
        val data = createValidPacket(
            grade = 4,
            process = 2,
            remainAmount = 0,
            type = 1
        )

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(4, diaconnG8Pump.injectionBlockGrade)
        assertEquals(2, diaconnG8Pump.injectionBlockProcess)
        assertEquals(0.0, diaconnG8Pump.injectionBlockRemainAmount, 0.01)
        assertEquals(1, diaconnG8Pump.injectionBlockType)
    }

    @Test
    fun handleMessageShouldHandleNeedleType() {
        // Given
        val packet = InjectionBlockReportPacket(packetInjector)
        val data = createValidPacket(
            grade = 1,
            process = 3,
            remainAmount = 30000, // 300.00 units
            type = 7
        )

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(1, diaconnG8Pump.injectionBlockGrade)
        assertEquals(3, diaconnG8Pump.injectionBlockProcess)
        assertEquals(300.0, diaconnG8Pump.injectionBlockRemainAmount, 0.01)
        assertEquals(7, diaconnG8Pump.injectionBlockType)
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = InjectionBlockReportPacket(packetInjector)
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
        val packet = InjectionBlockReportPacket(packetInjector)

        // Then
        assertEquals(0xD8.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = InjectionBlockReportPacket(packetInjector)

        // Then
        assertEquals("PUMP_INJECTION_BLOCK_REPORT", packet.friendlyName)
    }

    private fun createValidPacket(
        grade: Int,
        process: Int,
        remainAmount: Int,
        type: Int
    ): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte() // SOP
        data[1] = 0xD8.toByte() // msgType
        data[2] = 0x01.toByte() // seq
        data[3] = 0x00.toByte() // con_end
        data[4] = grade.toByte()
        data[5] = process.toByte()
        data[6] = (remainAmount and 0xFF).toByte()
        data[7] = ((remainAmount shr 8) and 0xFF).toByte()
        data[8] = type.toByte()

        for (i in 9 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }
}
