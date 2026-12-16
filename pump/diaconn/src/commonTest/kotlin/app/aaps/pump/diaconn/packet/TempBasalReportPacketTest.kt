package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TempBasalReportPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is TempBasalReportPacket) {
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
    fun handleMessageShouldParseTempBasalActiveStatus() {
        // Given
        val packet = TempBasalReportPacket(packetInjector)
        val data = createValidPacket(tbStatus = 1)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(1, diaconnG8Pump.tbStatus)
    }

    // A real G8 (fw 2.50), 1.8 s after the confirm of 1.15 U/h for 30 min. It took the status only, and kept the time and
    // rate of the last inquiry: "running" with 50100.
    @Test
    fun theTimeAndRateOfARealReportAreRead() {
        diaconnG8Pump.tbTime = 4
        diaconnG8Pump.tbInjectRateRatio = 50100
        val real = "ef ca 25 00 01 02 5b 04 ff ff ff ff ff ff ff ff ff ff ff bb".split(" ").map { it.toInt(16).toByte() }.toByteArray()

        TempBasalReportPacket(packetInjector).handleMessage(real)

        assertEquals(1, diaconnG8Pump.tbStatus)
        assertEquals(2, diaconnG8Pump.tbTime)
        assertEquals(1115, diaconnG8Pump.tbInjectRateRatio)
    }

    @Test
    fun handleMessageShouldParseTempBasalInactiveStatus() {
        // Given
        val packet = TempBasalReportPacket(packetInjector)
        val data = createValidPacket(tbStatus = 0)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(0, diaconnG8Pump.tbStatus)
    }

    @Test
    fun handleMessageShouldHandleHighStatusValue() {
        // Given
        val packet = TempBasalReportPacket(packetInjector)
        val data = createValidPacket(tbStatus = 255)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(255, diaconnG8Pump.tbStatus)
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = TempBasalReportPacket(packetInjector)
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
        val packet = TempBasalReportPacket(packetInjector)

        // Then
        assertEquals(0xCA.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = TempBasalReportPacket(packetInjector)

        // Then
        assertEquals("PUMP_TEMP_BASAL_REPORT", packet.friendlyName)
    }

    private fun createValidPacket(tbStatus: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte() // SOP
        data[1] = 0xCA.toByte() // msgType
        data[2] = 0x01.toByte() // seq
        data[3] = 0x00.toByte() // con_end
        data[4] = tbStatus.toByte()

        for (i in 5 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }
}
