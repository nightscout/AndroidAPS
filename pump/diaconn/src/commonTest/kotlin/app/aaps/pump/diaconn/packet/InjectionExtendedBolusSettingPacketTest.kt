package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class InjectionExtendedBolusSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is InjectionExtendedBolusSettingPacket) {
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
    fun encodeShouldGenerateValidPacketForExtendedBolus() {
        // Given - 5.0U extended over 60 minutes
        val amount = 500 // 5.0U * 100
        val minutes = 60
        val bcDttm = 946652400L

        val packet = InjectionExtendedBolusSettingPacket(packetInjector, amount, minutes, bcDttm)

        // When
        val encoded = packet.encode(10)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x08.toByte(), encoded[1]) // msgType
        assertEquals(10.toByte(), encoded[2]) // seq
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleShortDurationExtendedBolus() {
        // Given - 2.0U extended over 30 minutes (minimum)
        val amount = 200
        val minutes = 30
        val bcDttm = 946652400L

        val packet = InjectionExtendedBolusSettingPacket(packetInjector, amount, minutes, bcDttm)

        // When
        val encoded = packet.encode(1)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleLongDurationExtendedBolus() {
        // Given - 10.0U extended over 4 hours (240 minutes)
        val amount = 1000
        val minutes = 240
        val bcDttm = 946652400L

        val packet = InjectionExtendedBolusSettingPacket(packetInjector, amount, minutes, bcDttm)

        // When
        val encoded = packet.encode(1)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleMaxDurationExtendedBolus() {
        // Given - Extended bolus over max duration (300 minutes / 5 hours)
        val amount = 1500
        val minutes = 300
        val bcDttm = 946652400L

        val packet = InjectionExtendedBolusSettingPacket(packetInjector, amount, minutes, bcDttm)

        // When
        val encoded = packet.encode(1)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = InjectionExtendedBolusSettingPacket(packetInjector, 500, 60, 946652400L)

        // Then
        assertEquals(0x08.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = InjectionExtendedBolusSettingPacket(packetInjector, 500, 60, 946652400L)

        // Then
        assertEquals("PUMP_INJECTION_EXTENDED_BOLUS_SETTING", packet.friendlyName)
    }
}
