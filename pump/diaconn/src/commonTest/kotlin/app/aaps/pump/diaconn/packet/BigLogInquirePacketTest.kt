package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BigLogInquirePacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is BigLogInquirePacket) {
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
    fun encodeShouldGenerateValidPacketWithParameters() {
        // Given
        val start = 100
        val end = 200
        val delay = 5
        val packet = BigLogInquirePacket(packetInjector, start, end, delay)
        val msgSeq = 8

        // When
        val encoded = packet.encode(msgSeq)

        // Then
        assertNotNull(encoded)
        assertTrue(encoded.size > 0)
        // Check message type
        assertEquals(0x72.toByte(), encoded[1])
        // Check sequence
        assertEquals(msgSeq.toByte(), encoded[2])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleZeroValues() {
        // Given - All zero parameters
        val start = 0
        val end = 0
        val delay = 0
        val packet = BigLogInquirePacket(packetInjector, start, end, delay)

        // When
        val encoded = packet.encode(1)

        // Then
        assertEquals(0x72.toByte(), encoded[1])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleMaxValues() {
        // Given - Maximum log range
        val start = 1
        val end = 32767
        val delay = 255
        val packet = BigLogInquirePacket(packetInjector, start, end, delay)

        // When
        val encoded = packet.encode(5)

        // Then
        assertEquals(0x72.toByte(), encoded[1])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = BigLogInquirePacket(packetInjector, 0, 0, 0)

        // Then
        assertEquals("PUMP_BIG_LOG_INQUIRE", packet.friendlyName)
    }
}
