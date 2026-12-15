package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class InjectionCancelSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is InjectionCancelSettingPacket) {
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
    fun encodeShouldGenerateValidPacketForMealBolusCancel() {
        // Given - Cancel meal bolus (msgType 0x06)
        val reqMsgType = 0x06.toByte()
        val packet = InjectionCancelSettingPacket(packetInjector, reqMsgType)

        // When
        val encoded = packet.encode(10)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x2B.toByte(), encoded[1]) // msgType
        assertEquals(10.toByte(), encoded[2]) // seq
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(reqMsgType, encoded[4]) // Request type to cancel
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldGenerateValidPacketForExtendedBolusCancel() {
        // Given - Cancel extended bolus (msgType 0x08)
        val reqMsgType = 0x08.toByte()
        val packet = InjectionCancelSettingPacket(packetInjector, reqMsgType)

        // When
        val encoded = packet.encode(5)

        // Then
        assertEquals(reqMsgType, encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldGenerateValidPacketForSnackBolusCancel() {
        // Given - Cancel snack bolus (msgType 0x07)
        val reqMsgType = 0x07.toByte()
        val packet = InjectionCancelSettingPacket(packetInjector, reqMsgType)

        // When
        val encoded = packet.encode(1)

        // Then
        assertEquals(reqMsgType, encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = InjectionCancelSettingPacket(packetInjector, 0x06.toByte())

        // Then
        assertEquals(0x2B.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = InjectionCancelSettingPacket(packetInjector, 0x06.toByte())

        // Then
        assertEquals("PUMP_INJECTION_CANCEL_SETTING_REQUEST", packet.friendlyName)
    }
}
