package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppConfirmSettingResponsePacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is AppConfirmSettingResponsePacket) {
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
    fun handleMessageShouldSucceedOnValidResult() {
        // Given
        val packet = AppConfirmSettingResponsePacket(packetInjector)
        val data = createValidPacket(result = 0)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(0, packet.result)
    }

    // The service waits on this: a confirm the pump took.
    @Test
    fun aTakenConfirmIsKeptForTheService() {
        AppConfirmSettingResponsePacket(packetInjector).handleMessage(createValidPacket(result = 0))

        assertEquals(0, diaconnG8Pump.confirmResult)
    }

    // A refused confirm is kept too: the setting did not take effect, so the command failed.
    @Test
    fun aRefusedConfirmIsKeptForTheService() {
        val packet = AppConfirmSettingResponsePacket(packetInjector)

        packet.handleMessage(createValidPacket(result = 10))

        assertTrue(packet.failed)
        assertEquals(10, diaconnG8Pump.confirmResult)
    }

    @Test
    fun handleMessageShouldFailOnInvalidResult() {
        // Given
        val packet = AppConfirmSettingResponsePacket(packetInjector)
        val data = createValidPacket(result = 1)

        // When
        packet.handleMessage(data)

        // Then
        assertTrue(packet.failed)
        assertEquals(1, diaconnG8Pump.resultErrorCode)
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = AppConfirmSettingResponsePacket(packetInjector)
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
        val packet = AppConfirmSettingResponsePacket(packetInjector)

        // Then
        assertEquals(0xB7.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = AppConfirmSettingResponsePacket(packetInjector)

        // Then
        assertEquals("PUMP_APP_CONFIRM_SETTING_RESPONSE", packet.friendlyName)
    }

    private fun createValidPacket(result: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte() // SOP
        data[1] = 0xB7.toByte() // msgType
        data[2] = 0x01.toByte() // seq
        data[3] = 0x00.toByte() // con_end
        data[4] = result.toByte()

        for (i in 5 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }
}
