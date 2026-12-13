package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BigMainInfoInquirePacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is BigMainInfoInquirePacket) {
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
    fun encodeShouldGenerateValidPacket() {
        // Given
        val packet = BigMainInfoInquirePacket(packetInjector)
        val msgSeq = 12

        // When
        val encoded = packet.encode(msgSeq)

        // Then
        assertNotNull(encoded)
        assertTrue(encoded.size > 0)
        // Check message type
        assertEquals(0x73.toByte(), encoded[1])
        // Check sequence
        assertEquals(msgSeq.toByte(), encoded[2])
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = BigMainInfoInquirePacket(packetInjector)

        // Then
        assertEquals("PUMP_BIG_MAIN_INFO_INQUIRE", packet.friendlyName)
    }
}
