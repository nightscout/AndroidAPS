package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class BolusSpeedSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is BolusSpeedSettingPacket) {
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
    fun encodeShouldGenerateValidPacketWithType() {
        // Given - Speed level 5
        val type = 5
        val packet = BolusSpeedSettingPacket(packetInjector, type)

        // When
        val encoded = packet.encode(10)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x05.toByte(), encoded[1]) // msgType
        assertEquals(10.toByte(), encoded[2]) // seq
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(type.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleMinSpeed() {
        // Given - Speed level 1 (slowest)
        val type = 1
        val packet = BolusSpeedSettingPacket(packetInjector, type)

        // When
        val encoded = packet.encode(5)

        // Then
        assertEquals(type.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleMaxSpeed() {
        // Given - Speed level 8 (fastest)
        val type = 8
        val packet = BolusSpeedSettingPacket(packetInjector, type)

        // When
        val encoded = packet.encode(3)

        // Then
        assertEquals(type.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = BolusSpeedSettingPacket(packetInjector, 5)

        // Then
        assertEquals(0x05.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = BolusSpeedSettingPacket(packetInjector, 5)

        // Then
        assertEquals("PUMP_BOLUS_SPEED_SETTING_PACKET", packet.friendlyName)
    }
}
