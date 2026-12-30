package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LanguageInquireResponsePacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is LanguageInquireResponsePacket) {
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
    fun handleMessageShouldParseLanguageSetting() {
        // Given - Korean language (value 1)
        val packet = LanguageInquireResponsePacket(packetInjector)
        val data = createValidPacket(language = 1)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(1, diaconnG8Pump.selectedLanguage)
    }

    @Test
    fun handleMessageShouldHandleEnglishLanguage() {
        // Given - English language (value 0)
        val packet = LanguageInquireResponsePacket(packetInjector)
        val data = createValidPacket(language = 0)

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(0, diaconnG8Pump.selectedLanguage)
    }

    @Test
    fun handleMessageShouldHandleOtherLanguages() {
        // Given - Test different language codes
        val packet = LanguageInquireResponsePacket(packetInjector)

        for (langCode in 0..5) {
            val data = createValidPacket(language = langCode)
            packet.handleMessage(data)
            assertEquals(langCode, diaconnG8Pump.selectedLanguage)
        }
    }

    @Test
    fun handleMessageShouldFailOnInvalidResult() {
        // Given
        val packet = LanguageInquireResponsePacket(packetInjector)
        val data = createPacketWithResult(17) // CRC error

        // When
        packet.handleMessage(data)

        // Then
        assertTrue(packet.failed)
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = LanguageInquireResponsePacket(packetInjector)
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
        val packet = LanguageInquireResponsePacket(packetInjector)

        // Then
        assertEquals(0xA0.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = LanguageInquireResponsePacket(packetInjector)

        // Then
        assertEquals("PUMP_LANGUAGE_INQUIRE_RESPONSE", packet.friendlyName)
    }

    private fun createValidPacket(language: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte() // SOP
        data[1] = 0xA0.toByte() // msgType
        data[2] = 0x01.toByte() // seq
        data[3] = 0x00.toByte() // con_end
        data[4] = 16.toByte()   // result (success)
        data[5] = language.toByte()

        for (i in 6 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }

    private fun createPacketWithResult(result: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[1] = 0xA0.toByte()
        data[2] = 0x01.toByte()
        data[3] = 0x00.toByte()
        data[4] = result.toByte()

        for (i in 5 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }
}
