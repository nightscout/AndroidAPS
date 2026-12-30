package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class InjectionSnackSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is InjectionSnackSettingPacket) {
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
    fun encodeShouldGenerateValidPacketForSnackBolus() {
        // Given - 3.5U snack bolus
        val amount = 350 // 3.5U * 100
        val packet = InjectionSnackSettingPacket(packetInjector, amount)

        // When
        val encoded = packet.encode(10)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x07.toByte(), encoded[1]) // msgType
        assertEquals(10.toByte(), encoded[2]) // seq
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleSmallSnackBolus() {
        // Given - 0.5U snack bolus
        val amount = 50
        val packet = InjectionSnackSettingPacket(packetInjector, amount)

        // When
        val encoded = packet.encode(1)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleLargeSnackBolus() {
        // Given - 15.0U snack bolus
        val amount = 1500
        val packet = InjectionSnackSettingPacket(packetInjector, amount)

        // When
        val encoded = packet.encode(1)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = InjectionSnackSettingPacket(packetInjector, 350)

        // Then
        assertEquals(0x07.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = InjectionSnackSettingPacket(packetInjector, 350)

        // Then
        assertEquals("PUMP_INJECTION_SNACK_SETTING", packet.friendlyName)
    }
}
