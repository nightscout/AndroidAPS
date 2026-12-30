package app.aaps.pump.danars.comm

import app.aaps.pump.dana.alerts.DanaAlertKind
import app.aaps.pump.danars.DanaRSTestBase
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

class DanaRsPacketNotifyAlarmTest : DanaRSTestBase() {

    @Test
    fun runTest() {
        val packet = DanaRSPacketNotifyAlarm(aapsLogger, danaAlerts)
        // test params
        Assertions.assertEquals(0, packet.getRequestParams().size)
        // test message decoding
        packet.handleMessage(createArray(17, 0x01.toByte()))
        Assertions.assertEquals(false, packet.failed)
        // no error
        packet.handleMessage(createArray(17, 0.toByte()))
        Assertions.assertEquals(true, packet.failed)
        Assertions.assertEquals("NOTIFY__ALARM", packet.friendlyName)
    }

    /** Alarm codes from the Dana-i protocol spec, Notify 0x03: each is an alert of its kind. */
    @ParameterizedTest
    @CsvSource("2, PUMP_ERROR", "3, OCCLUSION", "4, LOW_BATTERY", "5, SHUTDOWN", "9, EMPTY_RESERVOIR", "253, MISSED_BOLUS")
    fun alarmCodeIsAnAlertOfItsKind(code: Int, kind: DanaAlertKind) {
        DanaRSPacketNotifyAlarm(aapsLogger, danaAlerts).handleMessage(byteArrayOf(0xC3.toByte(), 0x03, code.toByte()))

        verify(danaAlerts).alarm(kind, null)
    }

    @Test
    fun aCodeThatIsNoAlarmRaisesNothing() {
        DanaRSPacketNotifyAlarm(aapsLogger, danaAlerts).handleMessage(byteArrayOf(0xC3.toByte(), 0x03, 0x00))

        verify(danaAlerts, never()).alarm(any(), anyOrNull())
    }
}
