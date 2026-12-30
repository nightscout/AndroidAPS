package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BasalSettingReportPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is BasalSettingReportPacket) {
                it.aapsLogger = aapsLogger
                it.diaconnG8Pump = diaconnG8Pump
        }
        true
    }

    @BeforeTest
    fun setup() {
        diaconnG8Pump = DiaconnG8Pump(aapsLogger, dateUtil, decimalFormatter)
    }

    @Test
    fun handleMessageShouldProcessValidReport() {
        // Given - Successful basal setting report
        val packet = BasalSettingReportPacket(packetInjector)
        val data = createValidPacket(result = 1)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(1, packet.result)
    }

    @Test
    fun handleMessageShouldHandleSuccessResult() {
        // Given - Result = 1 (success)
        val packet = BasalSettingReportPacket(packetInjector)
        val data = createValidPacket(result = 1)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(1, packet.result)
    }

    @Test
    fun handleMessageShouldHandleFailureResult() {
        // Given - Result = 0 or other failure code
        val packet = BasalSettingReportPacket(packetInjector)
        val data = createValidPacket(result = 0)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(0, packet.result)
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = BasalSettingReportPacket(packetInjector)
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
        val packet = BasalSettingReportPacket(packetInjector)

        // Then
        assertEquals(0xCB.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = BasalSettingReportPacket(packetInjector)

        // Then
        assertEquals("PUMP_BASAL_SETTING_REPORT", packet.friendlyName)
    }

    private fun createValidPacket(result: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[1] = 0xCB.toByte()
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
