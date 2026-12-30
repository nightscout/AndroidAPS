package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SoundInquirePacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is SoundInquirePacket) {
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
        val packet = SoundInquirePacket(packetInjector)
        val msgSeq = 7

        // When
        val encoded = packet.encode(msgSeq)

        // Then
        assertNotNull(encoded)
        assertTrue(encoded.size > 0)
        assertEquals(0x4D.toByte(), encoded[1])
        assertEquals(msgSeq.toByte(), encoded[2])
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = SoundInquirePacket(packetInjector)

        // Then
        assertEquals("PUMP_SOUND_INQUIRE", packet.friendlyName)
    }
}
