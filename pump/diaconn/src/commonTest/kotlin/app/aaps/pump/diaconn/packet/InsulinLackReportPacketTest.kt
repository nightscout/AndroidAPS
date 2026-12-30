package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InsulinLackReportPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is InsulinLackReportPacket) {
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
    fun handleMessageShouldParseInsulinWarningFields() {
        // Given
        val packet = InsulinLackReportPacket(packetInjector)
        val data = createValidPacket(
            grade = 2,
            process = 1,
            remain = 50
        )

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(2, diaconnG8Pump.insulinWarningGrade)
        assertEquals(1, diaconnG8Pump.insulinWarningProcess)
        assertEquals(50, diaconnG8Pump.insulinWarningRemain)
    }

    @Test
    fun handleMessageShouldHandleCriticalWarning() {
        // Given
        val packet = InsulinLackReportPacket(packetInjector)
        val data = createValidPacket(
            grade = 4,
            process = 2,
            remain = 0
        )

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(4, diaconnG8Pump.insulinWarningGrade)
        assertEquals(2, diaconnG8Pump.insulinWarningProcess)
        assertEquals(0, diaconnG8Pump.insulinWarningRemain)
    }

    @Test
    fun handleMessageShouldHandleFullInsulinLevel() {
        // Given
        val packet = InsulinLackReportPacket(packetInjector)
        val data = createValidPacket(
            grade = 1,
            process = 3,
            remain = 100
        )

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(1, diaconnG8Pump.insulinWarningGrade)
        assertEquals(3, diaconnG8Pump.insulinWarningProcess)
        assertEquals(100, diaconnG8Pump.insulinWarningRemain)
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = InsulinLackReportPacket(packetInjector)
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
        val packet = InsulinLackReportPacket(packetInjector)

        // Then
        assertEquals(0xD9.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = InsulinLackReportPacket(packetInjector)

        // Then
        assertEquals("PUMP_INJECTION_LACK_REPORT", packet.friendlyName)
    }

    private fun createValidPacket(
        grade: Int,
        process: Int,
        remain: Int
    ): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte() // SOP
        data[1] = 0xD9.toByte() // msgType
        data[2] = 0x01.toByte() // seq
        data[3] = 0x00.toByte() // con_end
        data[4] = grade.toByte()
        data[5] = process.toByte()
        data[6] = remain.toByte()

        for (i in 7 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }
}
