package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InjectionExtendedBolusSettingResponsePacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is InjectionExtendedBolusSettingResponsePacket) {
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
    fun handleMessageShouldParseOtpNumber() {
        // Given
        val packet = InjectionExtendedBolusSettingResponsePacket(packetInjector)
        val data = createValidPacket(otpNumber = 123456)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(0, packet.result)
        assertEquals(123456, diaconnG8Pump.otpNumber)
    }

    @Test
    fun handleMessageShouldHandleZeroOtpNumber() {
        // Given
        val packet = InjectionExtendedBolusSettingResponsePacket(packetInjector)
        val data = createValidPacket(otpNumber = 0)

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(0, diaconnG8Pump.otpNumber)
    }

    @Test
    fun handleMessageShouldHandleLargeOtpNumber() {
        // Given
        val packet = InjectionExtendedBolusSettingResponsePacket(packetInjector)
        val data = createValidPacket(otpNumber = 999999)

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(999999, diaconnG8Pump.otpNumber)
    }

    @Test
    fun handleMessageShouldFailOnInvalidResult() {
        // Given
        val packet = InjectionExtendedBolusSettingResponsePacket(packetInjector)
        val data = createPacketWithResult(1)

        // When
        packet.handleMessage(data)

        // Then
        assertTrue(packet.failed)
        assertEquals(1, diaconnG8Pump.resultErrorCode)
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = InjectionExtendedBolusSettingResponsePacket(packetInjector)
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
        val packet = InjectionExtendedBolusSettingResponsePacket(packetInjector)

        // Then
        assertEquals(0x88.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = InjectionExtendedBolusSettingResponsePacket(packetInjector)

        // Then
        assertEquals("PUMP_INJECTION_EXTENDED_BOLUS_SETTING_RESPONSE", packet.friendlyName)
    }

    private fun createValidPacket(otpNumber: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte() // SOP
        data[1] = 0x88.toByte() // msgType
        data[2] = 0x01.toByte() // seq
        data[3] = 0x00.toByte() // con_end
        data[4] = 0.toByte()    // result (0 = success for setting response)
        data[5] = (otpNumber and 0xFF).toByte()
        data[6] = ((otpNumber shr 8) and 0xFF).toByte()
        data[7] = ((otpNumber shr 16) and 0xFF).toByte()
        data[8] = ((otpNumber shr 24) and 0xFF).toByte()

        for (i in 9 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }

    private fun createPacketWithResult(result: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[1] = 0x88.toByte()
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
