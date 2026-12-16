package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LanguageSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is LanguageSettingPacket) {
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
        // Given - Korean language
        val type = 2
        val packet = LanguageSettingPacket(packetInjector, type)

        // When
        val encoded = packet.encode(9)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x20.toByte(), encoded[1]) // msgType
        assertEquals(9.toByte(), encoded[2]) // seq
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(type.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleChineseLanguage() {
        // Given - Type 1 (Chinese)
        val type = 1
        val packet = LanguageSettingPacket(packetInjector, type)

        // When
        val encoded = packet.encode(5)

        // Then
        assertEquals(type.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleKoreanLanguage() {
        // Given - Type 2 (Korean)
        val type = 2
        val packet = LanguageSettingPacket(packetInjector, type)

        // When
        val encoded = packet.encode(7)

        // Then
        assertEquals(type.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleEnglishLanguage() {
        // Given - Type 3 (English)
        val type = 3
        val packet = LanguageSettingPacket(packetInjector, type)

        // When
        val encoded = packet.encode(12)

        // Then
        assertEquals(type.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = LanguageSettingPacket(packetInjector, 2)

        // Then
        assertEquals(0x20.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = LanguageSettingPacket(packetInjector, 2)

        // Then
        assertEquals("PUMP_LANGUAGE_SETTING", packet.friendlyName)
    }
}
