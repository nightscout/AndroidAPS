package app.aaps.pump.danar.comm

import app.aaps.pump.dana.alerts.DanaAlertKind
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

class MsgErrorTest : DanaRTestBase() {

    @Test fun runTest() {
        val packet = MsgError(injector)

        // test message decoding
        val array = ByteArray(100)

        putByteToArray(array, 0, 1)
        packet.handleMessage(array)
        Assertions.assertEquals(true, packet.failed)
        // bigger than 8 - no error
        putByteToArray(array, 0, 10)
        packet.handleMessage(array)
        Assertions.assertEquals(false, packet.failed)
    }

    /** Acceptance T4: each error code of the DanaR is an alarm of its kind; a code below 8 also stops a bolus. */
    @ParameterizedTest
    @CsvSource("1, PUMP_ERROR", "2, PUMP_ERROR", "3, PUMP_ERROR", "4, SHUTDOWN", "5, OCCLUSION", "6, PUMP_ERROR", "7, LOW_BATTERY", "8, BATTERY_EMPTY")
    fun eachErrorCodeHasItsKind(code: Int, kind: DanaAlertKind) {
        assertThat(MsgError.kindOf(code)).isEqualTo(kind)
    }

    @Test fun aCodeAbove8IsNoAlarm() {
        assertThat(MsgError.kindOf(9)).isNull()
        val array = ByteArray(100)
        putByteToArray(array, 0, 10)

        MsgError(injector).handleMessage(array)

        verify(danaAlerts, never()).alarm(any(), anyOrNull())
    }

    /** The core writes the announcement of the alert, under the active pump: the driver's own type (as DanaR). */
    @Test fun anOcclusionIsAnAlarm() {
        val array = ByteArray(100)
        putByteToArray(array, 0, 5)

        MsgError(injector).handleMessage(array)

        verify(danaAlerts).alarm(DanaAlertKind.OCCLUSION, null)
        assertThat(danaPump.bolusStoppedByPump).isTrue()
    }

    /** A pump error names its number, as the pump shows it. */
    @Test fun aPumpErrorKeepsItsCode() {
        val array = ByteArray(100)
        putByteToArray(array, 0, 2)

        MsgError(injector).handleMessage(array)

        verify(danaAlerts).alarm(DanaAlertKind.PUMP_ERROR, 2)
    }
}
