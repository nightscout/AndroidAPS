package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SnackLimitInquireResponsePacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is SnackLimitInquireResponsePacket) {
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
    fun handleMessageShouldParseBolusLimits() {
        // Given - maxBolus 10.0U, maxBolusPerDay 50.0U
        val packet = SnackLimitInquireResponsePacket(packetInjector)
        val data = createValidPacket(maxBolus = 1000, maxBolusPerDay = 5000)

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(10.0, diaconnG8Pump.maxBolus, 0.01)
        assertEquals(50.0, diaconnG8Pump.maxBolusePerDay, 0.01)
    }

    @Test
    fun handleMessageShouldHandleMinimumLimits() {
        // Given - Minimum limits (0.5U bolus, 5.0U per day)
        val packet = SnackLimitInquireResponsePacket(packetInjector)
        val data = createValidPacket(maxBolus = 50, maxBolusPerDay = 500)

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(0.5, diaconnG8Pump.maxBolus, 0.01)
        assertEquals(5.0, diaconnG8Pump.maxBolusePerDay, 0.01)
    }

    @Test
    fun handleMessageShouldHandleMaximumLimits() {
        // Given - Maximum limits (25.0U bolus, 200.0U per day)
        val packet = SnackLimitInquireResponsePacket(packetInjector)
        val data = createValidPacket(maxBolus = 2500, maxBolusPerDay = 20000)

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(25.0, diaconnG8Pump.maxBolus, 0.01)
        assertEquals(200.0, diaconnG8Pump.maxBolusePerDay, 0.01)
    }

    @Test
    fun handleMessageShouldHandleTypicalLimits() {
        // Given - Typical limits (15.0U bolus, 100.0U per day)
        val packet = SnackLimitInquireResponsePacket(packetInjector)
        val data = createValidPacket(maxBolus = 1500, maxBolusPerDay = 10000)

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(15.0, diaconnG8Pump.maxBolus, 0.01)
        assertEquals(100.0, diaconnG8Pump.maxBolusePerDay, 0.01)
    }

    @Test
    fun handleMessageShouldHandleDecimalValues() {
        // Given - Decimal values (7.55U bolus, 38.75U per day)
        val packet = SnackLimitInquireResponsePacket(packetInjector)
        val data = createValidPacket(maxBolus = 755, maxBolusPerDay = 3875)

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(7.55, diaconnG8Pump.maxBolus, 0.01)
        assertEquals(38.75, diaconnG8Pump.maxBolusePerDay, 0.01)
    }

    @Test
    fun handleMessageShouldFailOnInvalidResult() {
        // Given
        val packet = SnackLimitInquireResponsePacket(packetInjector)
        val data = createPacketWithResult(17) // CRC error

        // When
        packet.handleMessage(data)

        // Then
        assertTrue(packet.failed)
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = SnackLimitInquireResponsePacket(packetInjector)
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
        val packet = SnackLimitInquireResponsePacket(packetInjector)

        // Then
        assertEquals(0x90.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = SnackLimitInquireResponsePacket(packetInjector)

        // Then
        assertEquals("PUMP_SNACK_LIMIT_INQUIRE_RESPONSE", packet.friendlyName)
    }

    private fun createValidPacket(maxBolus: Int, maxBolusPerDay: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte() // SOP
        data[1] = 0x90.toByte() // msgType
        data[2] = 0x01.toByte() // seq
        data[3] = 0x00.toByte() // con_end
        data[4] = 16.toByte()   // result (success)
        data[5] = (maxBolus and 0xFF).toByte() // maxBolus low byte
        data[6] = ((maxBolus shr 8) and 0xFF).toByte() // maxBolus high byte
        data[7] = (maxBolusPerDay and 0xFF).toByte() // maxBolusPerDay low byte
        data[8] = ((maxBolusPerDay shr 8) and 0xFF).toByte() // maxBolusPerDay high byte

        for (i in 9 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }

    private fun createPacketWithResult(result: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[1] = 0x90.toByte()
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
