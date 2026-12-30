package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InjectionSnackInquireResponsePacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is InjectionSnackInquireResponsePacket) {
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
    fun handleMessageShouldParseSnackInjectionStatus() {
        // Given - Snack injection in progress
        val packet = InjectionSnackInquireResponsePacket(packetInjector)
        val data = createValidPacket(
            status = 1,      // Injecting
            amount = 500,    // 5.0U
            injAmount = 250, // 2.5U injected
            speed = 3        // Speed 3
        )

        // When
        packet.handleMessage(data)

        // Then
        assertFalse(packet.failed)
        assertEquals(1, diaconnG8Pump.snackStatus)
        assertEquals(5.0, diaconnG8Pump.snackAmount, 0.01)
        assertEquals(2.5, diaconnG8Pump.snackInjAmount, 0.01)
        assertEquals(3, diaconnG8Pump.snackSpeed)
    }

    @Test
    fun handleMessageShouldHandleNoInjection() {
        // Given - No injection in progress
        val packet = InjectionSnackInquireResponsePacket(packetInjector)
        val data = createValidPacket(
            status = 2,    // Not injecting
            amount = 0,
            injAmount = 0,
            speed = 0
        )

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(2, diaconnG8Pump.snackStatus)
        assertEquals(0.0, diaconnG8Pump.snackAmount, 0.01)
        assertEquals(0.0, diaconnG8Pump.snackInjAmount, 0.01)
    }

    @Test
    fun handleMessageShouldHandleCompletedInjection() {
        // Given - Injection completed (10U set, 10U injected)
        val packet = InjectionSnackInquireResponsePacket(packetInjector)
        val data = createValidPacket(
            status = 2,       // Completed
            amount = 1000,    // 10.0U
            injAmount = 1000, // 10.0U
            speed = 5
        )

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(10.0, diaconnG8Pump.snackAmount, 0.01)
        assertEquals(10.0, diaconnG8Pump.snackInjAmount, 0.01)
    }

    @Test
    fun handleMessageShouldHandlePartialInjection() {
        // Given - Partial injection (8U set, 3.5U injected)
        val packet = InjectionSnackInquireResponsePacket(packetInjector)
        val data = createValidPacket(
            status = 1,
            amount = 800,
            injAmount = 350,
            speed = 4
        )

        // When
        packet.handleMessage(data)

        // Then
        assertEquals(8.0, diaconnG8Pump.snackAmount, 0.01)
        assertEquals(3.5, diaconnG8Pump.snackInjAmount, 0.01)
    }

    @Test
    fun handleMessageShouldHandleDifferentSpeeds() {
        // Given - Test different injection speeds
        val packet = InjectionSnackInquireResponsePacket(packetInjector)

        for (speed in 1..8) {
            val data = createValidPacket(
                status = 1,
                amount = 500,
                injAmount = 250,
                speed = speed
            )
            packet.handleMessage(data)
            assertEquals(speed, diaconnG8Pump.snackSpeed)
        }
    }

    @Test
    fun handleMessageShouldFailOnInvalidResult() {
        // Given
        val packet = InjectionSnackInquireResponsePacket(packetInjector)
        val data = createPacketWithResult(17) // CRC error

        // When
        packet.handleMessage(data)

        // Then
        assertTrue(packet.failed)
    }

    @Test
    fun handleMessageShouldFailOnDefectivePacket() {
        // Given
        val packet = InjectionSnackInquireResponsePacket(packetInjector)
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
        val packet = InjectionSnackInquireResponsePacket(packetInjector)

        // Then
        assertEquals(0x87.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = InjectionSnackInquireResponsePacket(packetInjector)

        // Then
        assertEquals("PUMP_INJECTION_SNACK_INQUIRE_RESPONSE", packet.friendlyName)
    }

    private fun createValidPacket(status: Int, amount: Int, injAmount: Int, speed: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte() // SOP
        data[1] = 0x87.toByte() // msgType
        data[2] = 0x01.toByte() // seq
        data[3] = 0x00.toByte() // con_end
        data[4] = 16.toByte()   // result (success)
        data[5] = status.toByte()
        data[6] = (amount and 0xFF).toByte() // amount low byte
        data[7] = ((amount shr 8) and 0xFF).toByte() // amount high byte
        data[8] = (injAmount and 0xFF).toByte() // injAmount low byte
        data[9] = ((injAmount shr 8) and 0xFF).toByte() // injAmount high byte
        data[10] = speed.toByte()

        for (i in 11 until 19) {
            data[i] = 0xff.toByte()
        }

        data[19] = DiaconnG8Packet.getCRC(data, 19)
        return data
    }

    private fun createPacketWithResult(result: Int): ByteArray {
        val data = ByteArray(20)
        data[0] = 0xef.toByte()
        data[1] = 0x87.toByte()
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
