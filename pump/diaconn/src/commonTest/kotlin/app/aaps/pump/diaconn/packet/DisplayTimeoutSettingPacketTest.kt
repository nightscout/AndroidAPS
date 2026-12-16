package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DisplayTimeoutSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is DisplayTimeoutSettingPacket) {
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
        // Given - Timeout type 2 (40 sec)
        val type = 2
        val packet = DisplayTimeoutSettingPacket(packetInjector, type)

        // When
        val encoded = packet.encode(7)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x0E.toByte(), encoded[1]) // msgType
        assertEquals(7.toByte(), encoded[2]) // seq
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(type.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandle30SecTimeout() {
        // Given - Type 1 (30 sec)
        val type = 1
        val packet = DisplayTimeoutSettingPacket(packetInjector, type)

        // When
        val encoded = packet.encode(4)

        // Then
        assertEquals(type.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandle50SecTimeout() {
        // Given - Type 3 (50 sec)
        val type = 3
        val packet = DisplayTimeoutSettingPacket(packetInjector, type)

        // When
        val encoded = packet.encode(9)

        // Then
        assertEquals(type.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = DisplayTimeoutSettingPacket(packetInjector, 2)

        // Then
        assertEquals(0x0E.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = DisplayTimeoutSettingPacket(packetInjector, 2)

        // Then
        assertEquals("PUMP_DISPLAY_TIMEOUT_SETTING_PACKET", packet.friendlyName)
    }
}
