package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SoundSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is SoundSettingPacket) {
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
    fun encodeShouldGenerateValidPacketWithTypeAndIntensity() {
        // Given - Type 2 with intensity 3
        val type = 2
        val intensity = 3
        val packet = SoundSettingPacket(packetInjector, type, intensity)

        // When
        val encoded = packet.encode(11)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x0D.toByte(), encoded[1]) // msgType
        assertEquals(11.toByte(), encoded[2]) // seq
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(type.toByte(), encoded[4])
        assertEquals(intensity.toByte(), encoded[5])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleType1WithIntensity1() {
        // Given - Type 1, Intensity 1 (min)
        val type = 1
        val intensity = 1
        val packet = SoundSettingPacket(packetInjector, type, intensity)

        // When
        val encoded = packet.encode(5)

        // Then
        assertEquals(type.toByte(), encoded[4])
        assertEquals(intensity.toByte(), encoded[5])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleType3WithIntensity5() {
        // Given - Type 3, Intensity 5
        val type = 3
        val intensity = 5
        val packet = SoundSettingPacket(packetInjector, type, intensity)

        // When
        val encoded = packet.encode(8)

        // Then
        assertEquals(type.toByte(), encoded[4])
        assertEquals(intensity.toByte(), encoded[5])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleAllTypeAndIntensityCombinations() {
        // Test various combinations of type and intensity
        val testCases = listOf(
            Pair(1, 1),
            Pair(1, 3),
            Pair(2, 2),
            Pair(3, 4),
            Pair(4, 5)
        )

        testCases.forEach { (type, intensity) ->
            val packet = SoundSettingPacket(packetInjector, type, intensity)
            val encoded = packet.encode(1)

            assertEquals(type.toByte(), encoded[4])
            assertEquals(intensity.toByte(), encoded[5])
            assertEquals(0, DiaconnG8Packet.defect(encoded))
        }
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = SoundSettingPacket(packetInjector, 2, 3)

        // Then
        assertEquals(0x0D.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = SoundSettingPacket(packetInjector, 2, 3)

        // Then
        assertEquals("PUMP_SOUND_SETTING", packet.friendlyName)
    }
}
