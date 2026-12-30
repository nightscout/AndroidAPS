package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class TempBasalSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is TempBasalSettingPacket) {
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
    fun encodeShouldGenerateValidPacketForStartingTempBasal() {
        // Given - Start temp basal at 150% for 4 hours (16 * 15min intervals)
        val status = 1 // Running
        val time = 16 // 4 hours = 16 * 15min
        val injectRateRatio = 50150 // 150% = 50000 + 150

        val packet = TempBasalSettingPacket(packetInjector, status, time, injectRateRatio)
        val msgSeq = 10

        // When
        val encoded = packet.encode(msgSeq)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x0A.toByte(), encoded[1]) // msgType
        assertEquals(msgSeq.toByte(), encoded[2])
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(status.toByte(), encoded[4])
        assertEquals(time.toByte(), encoded[5])

        // Verify CRC
        val defectResult = DiaconnG8Packet.defect(encoded)
        assertEquals(0, defectResult)
    }

    @Test
    fun encodeShouldGenerateValidPacketForStoppingTempBasal() {
        // Given - Stop temp basal
        val status = 2 // Dismissed
        val time = 0
        val injectRateRatio = 0

        val packet = TempBasalSettingPacket(packetInjector, status, time, injectRateRatio)

        // When
        val encoded = packet.encode(5)

        // Then
        assertEquals(status.toByte(), encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldGenerateValidPacketForAbsoluteTempBasal() {
        // Given - Absolute temp basal 3.5 U/h = 350 + 1000 = 1350
        val status = 1
        val time = 8 // 2 hours
        val injectRateRatio = 1350 // 3.5 U/h

        val packet = TempBasalSettingPacket(packetInjector, status, time, injectRateRatio)

        // When
        val encoded = packet.encode(1)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = TempBasalSettingPacket(packetInjector, 1, 10, 50100)

        // Then
        assertEquals(0x0A.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = TempBasalSettingPacket(packetInjector, 1, 10, 50100)

        // Then
        assertEquals("PUMP_TEMP_BASAL_SETTING", packet.friendlyName)
    }
}
