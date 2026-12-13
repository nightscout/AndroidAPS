package app.aaps.pump.diaconn.packet

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.shared.tests.CommonTestBase
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppConfirmSettingPacketTest : CommonTestBase() {

    private lateinit var diaconnG8Pump: DiaconnG8Pump

    private val packetInjector = MetroMemberInjector {
        if (it is AppConfirmSettingPacket) {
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
    fun encodeShouldGenerateValidPacketWithOTP() {
        // Given - Confirm temp basal setting with OTP
        val reqMsgType = 0x0A.toByte() // Temp basal setting
        val otp = 123456 // 6-digit OTP
        val packet = AppConfirmSettingPacket(packetInjector, reqMsgType, otp)

        // When
        val encoded = packet.encode(10)

        // Then
        assertEquals(20, encoded.size)
        assertEquals(0xef.toByte(), encoded[0]) // SOP
        assertEquals(0x37.toByte(), encoded[1]) // msgType
        assertEquals(10.toByte(), encoded[2]) // seq
        assertEquals(0x00.toByte(), encoded[3]) // MSG_CON_END
        assertEquals(reqMsgType, encoded[4])
        assertEquals(0, DiaconnG8Packet.defect(encoded))
    }

    @Test
    fun encodeShouldHandleDifferentRequestTypes() {
        // Test confirming different request types
        val requestTypes = listOf(
            0x0A.toByte(), // Temp basal
            0x06.toByte(), // Meal bolus
            0x07.toByte(), // Snack bolus
            0x08.toByte()  // Extended bolus
        )

        requestTypes.forEach { reqType ->
            val packet = AppConfirmSettingPacket(packetInjector, reqType, 999999)
            val encoded = packet.encode(1)

            assertEquals(reqType, encoded[4])
            assertEquals(0, DiaconnG8Packet.defect(encoded))
        }
    }

    @Test
    fun encodeShouldHandleVariousOTPValues() {
        // Given - Different OTP values
        val otpValues = listOf(100000, 123456, 999999)

        otpValues.forEach { otp ->
            val packet = AppConfirmSettingPacket(packetInjector, 0x0A.toByte(), otp)
            val encoded = packet.encode(1)

            assertEquals(0, DiaconnG8Packet.defect(encoded))
        }
    }

    @Test
    fun msgTypeShouldBeCorrect() {
        // Given
        val packet = AppConfirmSettingPacket(packetInjector, 0x0A.toByte(), 123456)

        // Then
        assertEquals(0x37.toByte(), packet.msgType)
    }

    @Test
    fun friendlyNameShouldBeCorrect() {
        // Given
        val packet = AppConfirmSettingPacket(packetInjector, 0x0A.toByte(), 123456)

        // Then
        assertEquals("PUMP_APP_CONFRIM_SETTING", packet.friendlyName)
    }
}
