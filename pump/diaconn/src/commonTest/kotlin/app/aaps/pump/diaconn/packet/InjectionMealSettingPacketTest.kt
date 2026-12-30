package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class InjectionMealSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is InjectionMealSettingPacket) {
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
    fun encodeShouldGenerateValidPacketForMealBolus() {
        // Given - 5.0U meal bolus
        val amount = 500 // 5.0U * 100
        val bcDttm = 946652400L // Fixed time reference

        val packet = InjectionMealSettingPacket(packetInjector, amount, bcDttm)

        // When
        val encoded = packet.encode(10)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x06.toByte(), encoded[1]) // msgType
        assertEquals(10.toByte(), encoded[2]) // seq
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleSmallBolus() {
        // Given - 0.5U meal bolus
        val amount = 50 // 0.5U * 100
        val bcDttm = 946652400L

        val packet = InjectionMealSettingPacket(packetInjector, amount, bcDttm)

        // When
        val encoded = packet.encode(1)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleLargeBolus() {
        // Given - 20.0U meal bolus
        val amount = 2000 // 20.0U * 100
        val bcDttm = 946652400L

        val packet = InjectionMealSettingPacket(packetInjector, amount, bcDttm)

        // When
        val encoded = packet.encode(1)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = InjectionMealSettingPacket(packetInjector, 500, 946652400L)

        // Then
        assertEquals(0x06.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = InjectionMealSettingPacket(packetInjector, 500, 946652400L)

        // Then
        assertEquals("PUMP_INJECTION_MEAL_SETTING", packet.friendlyName)
    }
}
