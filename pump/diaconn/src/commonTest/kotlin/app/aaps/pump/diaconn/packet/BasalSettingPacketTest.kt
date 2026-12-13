package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class BasalSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is BasalSettingPacket) {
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
    fun encodeShouldGenerateValidPacketForFirstGroup() {
        // Given - First group (00-05) with specific basal rates
        // Rates: 0.5, 0.5, 0.6, 0.6, 0.7, 0.7 U/h -> multiply by 100: 50, 50, 60, 60, 70, 70
        val pattern = 1 // Basic pattern
        val group = 1   // 00-05 hours
        val packet = BasalSettingPacket(
            packetInjector,
            pattern, group,
            50, 50, 60, 60, 70, 70
        )

        // When
        val encoded = packet.encode(1)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x0B.toByte(), encoded[1]) // msgType
        assertEquals(0x01.toByte(), encoded[3]) // MSG_CON_CONTINUE (not last group)
        assertEquals(pattern.toByte(), encoded[4])
        assertEquals(group.toByte(), encoded[5])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldGenerateValidPacketForLastGroup() {
        // Given - Last group (18-23) should use MSG_CON_END
        val pattern = 1
        val group = 4 // 18-23 hours (last group)
        val packet = BasalSettingPacket(
            packetInjector,
            pattern, group,
            100, 100, 100, 100, 100, 100
        )

        // When
        val encoded = packet.encode(4)

        // Then
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END (last group)
        assertEquals(pattern.toByte(), encoded[4])
        assertEquals(group.toByte(), encoded[5])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleVariableBasalRates() {
        // Given - Different rates for different hours
        val packet = BasalSettingPacket(
            packetInjector,
            2, // Life1 pattern
            2, // 06-11 hours
            80, 85, 90, 95, 100, 105 // Gradually increasing
        )

        // When
        val encoded = packet.encode(2)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(2.toByte(), encoded[4]) // pattern
        assertEquals(2.toByte(), encoded[5]) // group
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleAllPatterns() {
        // Test all pattern types (1-6)
        for (pattern in 1..6) {
            val packet = BasalSettingPacket(
                packetInjector,
                pattern,
                1,
                50, 50, 50, 50, 50, 50
            )

            val encoded = packet.encode(1)
            assertEquals(pattern.toByte(), encoded[4])
            assertEquals(0, DiaconnG8Packet.defect(encoded))
        }
    }

    @Test
    fun encodeShouldHandleAllGroups() {
        // Test all hour groups (1-4)
        for (group in 1..4) {
            val packet = BasalSettingPacket(
                packetInjector,
                1,
                group,
                50, 50, 50, 50, 50, 50
            )

            val encoded = packet.encode(group)
            assertEquals(group.toByte(), encoded[5])

            // Verify continuation flag
            if (group == 4) {
                assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
            } else {
                assertEquals(0x01.toByte(), encoded[3]) // MSG_CON_CONTINUE
            }
        }
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = BasalSettingPacket(
            packetInjector,
            1, 1,
            50, 50, 50, 50, 50, 50
        )

        // Then
        assertEquals(0x0B.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = BasalSettingPacket(
            packetInjector,
            1, 1,
            50, 50, 50, 50, 50, 50
        )

        // Then
        assertEquals("PUMP_BASAL_SETTING", packet.friendlyName)
    }
}
