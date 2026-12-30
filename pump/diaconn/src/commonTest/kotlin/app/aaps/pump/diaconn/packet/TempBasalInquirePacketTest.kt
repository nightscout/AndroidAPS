package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class TempBasalInquirePacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is TempBasalInquirePacket) {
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
    fun encodeShouldGenerateValidPacket() {
        // Given
        val packet = TempBasalInquirePacket(packetInjector)
        val msgSeq = 5

        // When
        val encoded = packet.encode(msgSeq)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x4A.toByte(), encoded[1]) // msgType
        assertEquals(msgSeq.toByte(), encoded[2])
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = TempBasalInquirePacket(packetInjector)

        // Then
        assertEquals(0x4A.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = TempBasalInquirePacket(packetInjector)

        // Then
        assertEquals("PUMP_TEMP_BASAL_INQUIRE_REQUEST", packet.friendlyName)
    }
}
