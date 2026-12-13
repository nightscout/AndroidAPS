package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SerialNumInquirePacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is SerialNumInquirePacket) {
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
        val packet = SerialNumInquirePacket(packetInjector)
        val msgSeq = 5

        // When
        val encoded = packet.encode(msgSeq)

        // Then
        assertEquals(20, encoded.size) // Standard packet size
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x6E.toByte(), encoded[1]) // msgType
        assertEquals(msgSeq.toByte(), encoded[2]) // sequence
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(DiaconnG8Packet.getCRC(encoded, 19), encoded[19]) // CRC
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = SerialNumInquirePacket(packetInjector)

        // Then
        assertEquals(0x6E.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = SerialNumInquirePacket(packetInjector)

        // Then
        assertEquals("PUMP_SERIAL_NUM_INQUIRE", packet.friendlyName)
    }

    @Test
    fun encodedPacketShouldHaveValidCRC() {
        // Given
        val packet = SerialNumInquirePacket(packetInjector)
        val encoded = packet.encode(10)

        // When
        val defectResult = DiaconnG8Packet.defect(encoded)

        // Then
        assertEquals(0, defectResult) // No defect
    }
}
