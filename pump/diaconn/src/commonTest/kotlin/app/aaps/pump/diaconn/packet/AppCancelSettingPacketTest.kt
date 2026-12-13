package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppCancelSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is AppCancelSettingPacket) {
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
        // Given - Cancel temp basal command
        val reqMsgType = 0x0A.toByte() // Temp basal
        val packet = AppCancelSettingPacket(packetInjector, reqMsgType)

        // When
        val encoded = packet.encode(10)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0])
        assertEquals(0x29.toByte(), encoded[1]) // msgType
        assertEquals(10.toByte(), encoded[2])
        assertEquals(0x00.toByte(), encoded[3])
        assertEquals(reqMsgType, encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleDifferentRequestTypes() {
        // Test canceling different command types
        val requestTypes = listOf(
            0x0A.toByte(), // Temp basal
            0x06.toByte(), // Meal bolus
            0x07.toByte(), // Snack bolus
            0x0B.toByte()  // Basal setting
        )

        requestTypes.forEach { reqType ->
            val packet = AppCancelSettingPacket(packetInjector, reqType)
            val encoded = packet.encode(1)

            assertEquals(reqType, encoded[4])
            assertEquals(0, DiaconnG8Packet.defect(encoded))
        }
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = AppCancelSettingPacket(packetInjector, 0x0A.toByte())

        // Then
        assertEquals(0x29.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = AppCancelSettingPacket(packetInjector, 0x0A.toByte())

        // Then
        assertEquals("PUMP_APP_CANCEL_SETTING", packet.friendlyName)
    }
}
