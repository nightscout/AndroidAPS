package app.aaps.pump.danars.comm

import app.aaps.pump.dana.alerts.DanaAlertKind
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** Acceptance T4: every alarm cause of the Dana RS and Dana-i protocol has its kind. */
class DanaRSAlarmCodesTest {

    /** Every alarm code of the Dana-i protocol spec, Notify 0x03. */
    @ParameterizedTest
    @CsvSource(
        "1, BATTERY_EMPTY", "2, PUMP_ERROR", "3, OCCLUSION", "4, LOW_BATTERY", "5, SHUTDOWN", "6, BASAL_COMPARE",
        "7, BG_CHECK", "255, BG_CHECK", "8, LOW_RESERVOIR", "254, LOW_RESERVOIR", "9, EMPTY_RESERVOIR", "10, CHECK_SHAFT",
        "11, BASAL_MAX", "12, DAILY_MAX", "253, MISSED_BOLUS"
    )
    fun everyNotifyCodeHasItsKind(code: Int, kind: DanaAlertKind) {
        assertThat(DanaRSAlarmCodes.ofNotify(code)).isEqualTo(kind)
    }

    @Test
    fun aCodeOutsideTheSpecIsNoAlarm() {
        assertThat(DanaRSAlarmCodes.ofNotify(0)).isNull()
        assertThat(DanaRSAlarmCodes.ofNotify(0x0D)).isNull()
    }

    /** Error flags from the Dana-i2 "PUMP" reply, spec page "Encryption Response 0x02". */
    @ParameterizedTest
    @CsvSource(
        "1, LOW_BATTERY",
        "2, OCCLUSION",
        "4, PUMP_ERROR",      // System Error
        "8, PUMP_ERROR",      // System Error (I2C)
        "16, PUMP_CHECK_ERROR",
        "32, SHUTDOWN",
        "64, PUMP_ERROR",     // System Error (Internal Memory)
        "0, PUMP_ERROR"       // no flag set
    )
    fun eachErrorFlagHasItsKind(flags: Int, kind: DanaAlertKind) {
        assertThat(DanaRSAlarmCodes.ofPumpCheckFlags(flags)).containsExactly(kind)
    }

    /** Each flag that is set is an alarm. The first in the order of the flags names the error on the screens. */
    @Test
    fun moreFlagsAreMoreAlarmsInTheOrderOfTheFlags() {
        assertThat(DanaRSAlarmCodes.ofPumpCheckFlags(0x22)).containsExactly(DanaAlertKind.OCCLUSION, DanaAlertKind.SHUTDOWN).inOrder()
        // Three system errors are one pump error
        assertThat(DanaRSAlarmCodes.ofPumpCheckFlags(0x4C)).containsExactly(DanaAlertKind.PUMP_ERROR)
    }

    @Test
    fun aReplyWithoutTheErrorByteIsAPumpError() {
        assertThat(DanaRSAlarmCodes.ofPumpCheckFlags(null)).containsExactly(DanaAlertKind.PUMP_ERROR)
    }
}
