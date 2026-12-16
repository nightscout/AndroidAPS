package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BolusSpeedSettingReportPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is BolusSpeedSettingReportPacket) {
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
        // Given - Speed level 5 report
        val packet = BolusSpeedSettingReportPacket(packetInjector)
        val data = createValidPacket(speed = 5)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(5, diaconnG8Pump.speed)
    }

    @Test
    fun handleMessageShouldHandleMinSpeed() {
        // Given - Speed level 1 (slowest)
        val packet = BolusSpeedSettingReportPacket(packetInjector)
        val data = createValidPacket(speed = 1)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(1, diaconnG8Pump.speed)
    }

    @Test
    fun handleMessageShouldHandleMaxSpeed() {
        // Given - Speed level 8 (fastest)
        val packet = BolusSpeedSettingReportPacket(packetInjector)
        val data = createValidPacket(speed = 8)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(8, diaconnG8Pump.speed)
    }

    @Test
    fun handleMessageShouldHandleAllSpeedLevels() {
        // Test all speed levels 1-8
        for (speed in 1..8) {
            val packet = BolusSpeedSettingReportPacket(packetInjector)
            val data = createValidPacket(speed = speed)

            packet.handleMessage(data)

            assertFalse(packet.failed)
            assertEquals(speed, diaconnG8Pump.speed)
        }
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = BolusSpeedSettingReportPacket(packetInjector)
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
        val packet = BolusSpeedSettingReportPacket(packetInjector)

        // Then
        assertEquals(0xC5.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = BolusSpeedSettingReportPacket(packetInjector)

        // Then
        assertEquals("PUMP_BOLUS_SPEED_SETTING_REPORT", packet.friendlyName)
    }

    private fun createValidPacket(speed: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[1] = 0xC5.toByte()
        data[2] = 0x01.toByte()
        data[3] = 0x00.toByte()
        data[4] = speed.toByte()

        for (i in 5 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }
}
