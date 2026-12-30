package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class BasalPauseSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is BasalPauseSettingPacket) {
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
    fun encodeShouldGenerateValidPacketForPauseBasal() {
        // Given - Pause basal
        val status = 1 // Pause
        val packet = BasalPauseSettingPacket(packetInjector, status)

        // When
        val encoded = packet.encode(10)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x03.toByte(), encoded[1]) // msgType
        assertEquals(10.toByte(), encoded[2]) // seq
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(status.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldGenerateValidPacketForResumeBasal() {
        // Given - Resume/cancel pause
        val status = 2 // Cancel pause
        val packet = BasalPauseSettingPacket(packetInjector, status)

        // When
        val encoded = packet.encode(5)

        // Then
        assertEquals(status.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = BasalPauseSettingPacket(packetInjector, 1)

        // Then
        assertEquals(0x03.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = BasalPauseSettingPacket(packetInjector, 1)

        // Then
        assertEquals("PUMP_BASAL_PAUSE_SETTING", packet.friendlyName)
    }
}
