package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class InjectionBasalSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is InjectionBasalSettingPacket) {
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
    fun encodeShouldGenerateValidPacketWithPattern() {
        // Given - Pattern 2 (Life1)
        val pattern = 2
        val packet = InjectionBasalSettingPacket(packetInjector, pattern)

        // When
        val encoded = packet.encode(6)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x0C.toByte(), encoded[1]) // msgType
        assertEquals(6.toByte(), encoded[2]) // seq
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(pattern.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleBasicPattern() {
        // Given - Pattern 1 (Basic)
        val pattern = 1
        val packet = InjectionBasalSettingPacket(packetInjector, pattern)

        // When
        val encoded = packet.encode(3)

        // Then
        assertEquals(pattern.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleLife2Pattern() {
        // Given - Pattern 3 (Life2)
        val pattern = 3
        val packet = InjectionBasalSettingPacket(packetInjector, pattern)

        // When
        val encoded = packet.encode(8)

        // Then
        assertEquals(pattern.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleLife3Pattern() {
        // Given - Pattern 4 (Life3)
        val pattern = 4
        val packet = InjectionBasalSettingPacket(packetInjector, pattern)

        // When
        val encoded = packet.encode(2)

        // Then
        assertEquals(pattern.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleDoctor1Pattern() {
        // Given - Pattern 5 (Doctor1)
        val pattern = 5
        val packet = InjectionBasalSettingPacket(packetInjector, pattern)

        // When
        val encoded = packet.encode(11)

        // Then
        assertEquals(pattern.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleDoctor2Pattern() {
        // Given - Pattern 6 (Doctor2)
        val pattern = 6
        val packet = InjectionBasalSettingPacket(packetInjector, pattern)

        // When
        val encoded = packet.encode(15)

        // Then
        assertEquals(pattern.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = InjectionBasalSettingPacket(packetInjector, 2)

        // Then
        assertEquals(0x0C.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = InjectionBasalSettingPacket(packetInjector, 2)

        // Then
        assertEquals("PUMP_INJECTION_BASAL_SETTING", packet.friendlyName)
    }
}
