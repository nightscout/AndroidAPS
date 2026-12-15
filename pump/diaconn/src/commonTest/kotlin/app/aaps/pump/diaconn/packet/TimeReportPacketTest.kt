package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TimeReportPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is TimeReportPacket) {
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
    fun handleMessageShouldParseTimeFields() {
        // Given
        val packet = TimeReportPacket(packetInjector)
        val data = createValidPacket(
            year = 25,
            month = 6,
            day = 15,
            hour = 14,
            minute = 30,
            second = 45
        )

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(25, diaconnG8Pump.year)
        assertEquals(6, diaconnG8Pump.month)
        assertEquals(15, diaconnG8Pump.day)
        assertEquals(14, diaconnG8Pump.hour)
        assertEquals(30, diaconnG8Pump.minute)
        assertEquals(45, diaconnG8Pump.second)
    }

    @Test
    fun handleMessageShouldHandleMinimumValues() {
        // Given
        val packet = TimeReportPacket(packetInjector)
        val data = createValidPacket(
            year = 0,
            month = 1,
            day = 1,
            hour = 0,
            minute = 0,
            second = 0
        )

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(0, diaconnG8Pump.year)
        assertEquals(1, diaconnG8Pump.month)
        assertEquals(1, diaconnG8Pump.day)
        assertEquals(0, diaconnG8Pump.hour)
        assertEquals(0, diaconnG8Pump.minute)
        assertEquals(0, diaconnG8Pump.second)
    }

    @Test
    fun handleMessageShouldHandleMaximumValues() {
        // Given
        val packet = TimeReportPacket(packetInjector)
        val data = createValidPacket(
            year = 99,
            month = 12,
            day = 31,
            hour = 23,
            minute = 59,
            second = 59
        )

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(99, diaconnG8Pump.year)
        assertEquals(12, diaconnG8Pump.month)
        assertEquals(31, diaconnG8Pump.day)
        assertEquals(23, diaconnG8Pump.hour)
        assertEquals(59, diaconnG8Pump.minute)
        assertEquals(59, diaconnG8Pump.second)
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = TimeReportPacket(packetInjector)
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
        val packet = TimeReportPacket(packetInjector)

        // Then
        assertEquals(0xCF.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = TimeReportPacket(packetInjector)

        // Then
        assertEquals("PUMP_TIME_REPORT", packet.friendlyName)
    }

    private fun createValidPacket(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int
    ): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte() // SOP
        data[1] = 0xCF.toByte() // msgType
        data[2] = 0x01.toByte() // seq
        data[3] = 0x00.toByte() // con_end
        data[4] = year.toByte()
        data[5] = month.toByte()
        data[6] = day.toByte()
        data[7] = hour.toByte()
        data[8] = minute.toByte()
        data[9] = second.toByte()

        for (i in 10 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }
}
