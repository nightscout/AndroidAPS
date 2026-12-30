package app.aaps.pump.danars.comm

import app.aaps.pump.dana.alerts.DanaAlertKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Acceptance T4: every alarm cause of the Dana RS and Dana-i protocol has its kind. */
class DanaRSAlarmCodesTest {

    /** Every alarm code of the Dana-i protocol spec, Notify 0x03. */
    @Test
    fun everyNotifyCodeHasItsKind() {
        listOf(
            1 to DanaAlertKind.BATTERY_EMPTY, 2 to DanaAlertKind.PUMP_ERROR, 3 to DanaAlertKind.OCCLUSION,
            4 to DanaAlertKind.LOW_BATTERY, 5 to DanaAlertKind.SHUTDOWN, 6 to DanaAlertKind.BASAL_COMPARE,
            7 to DanaAlertKind.BG_CHECK, 255 to DanaAlertKind.BG_CHECK, 8 to DanaAlertKind.LOW_RESERVOIR,
            254 to DanaAlertKind.LOW_RESERVOIR, 9 to DanaAlertKind.EMPTY_RESERVOIR, 10 to DanaAlertKind.CHECK_SHAFT,
            11 to DanaAlertKind.BASAL_MAX, 12 to DanaAlertKind.DAILY_MAX, 253 to DanaAlertKind.MISSED_BOLUS
        ).forEach { (code, kind) -> assertEquals(kind, DanaRSAlarmCodes.ofNotify(code), "code $code") }
    }

    @Test
    fun aCodeOutsideTheSpecIsNoAlarm() {
        assertNull(DanaRSAlarmCodes.ofNotify(0))
        assertNull(DanaRSAlarmCodes.ofNotify(0x0D))
    }

    /** Error flags from the Dana-i2 "PUMP" reply, spec page "Encryption Response 0x02". */
    @Test
    fun eachErrorFlagHasItsKind() {
        listOf(
            1 to DanaAlertKind.LOW_BATTERY,
            2 to DanaAlertKind.OCCLUSION,
            4 to DanaAlertKind.PUMP_ERROR,      // System Error
            8 to DanaAlertKind.PUMP_ERROR,      // System Error (I2C)
            16 to DanaAlertKind.PUMP_CHECK_ERROR,
            32 to DanaAlertKind.SHUTDOWN,
            64 to DanaAlertKind.PUMP_ERROR,     // System Error (Internal Memory)
            0 to DanaAlertKind.PUMP_ERROR       // no flag set
        ).forEach { (flags, kind) -> assertEquals(listOf(kind), DanaRSAlarmCodes.ofPumpCheckFlags(flags).toList(), "flags $flags") }
    }

    /** Each flag that is set is an alarm. The first in the order of the flags names the error on the screens. */
    @Test
    fun moreFlagsAreMoreAlarmsInTheOrderOfTheFlags() {
        assertEquals(listOf(DanaAlertKind.OCCLUSION, DanaAlertKind.SHUTDOWN), DanaRSAlarmCodes.ofPumpCheckFlags(0x22).toList())
        // Three system errors are one pump error
        assertEquals(listOf(DanaAlertKind.PUMP_ERROR), DanaRSAlarmCodes.ofPumpCheckFlags(0x4C).toList())
    }

    @Test
    fun aReplyWithoutTheErrorByteIsAPumpError() {
        assertEquals(listOf(DanaAlertKind.PUMP_ERROR), DanaRSAlarmCodes.ofPumpCheckFlags(null).toList())
    }
}
