package app.aaps.plugins.dexcomg7

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.dexcomg7.driver.G7CalibrationOutcome
import app.aaps.plugins.dexcomg7.driver.session.G7CalibrationGate

/**
 * Which user text goes with a sensor calibration result. One place for the plugin and the status
 * screen, so a refusal before the confirmation and a value dropped at send time read the same.
 *
 * [G7CalibrationOutcome.NotSent] and [G7CalibrationOutcome.Unknown] must never share a
 * text: after NotSent nothing reached the sensor and the user may enter the value again, after
 * Unknown the value was written and must not be sent again. The same holds for
 * [G7CalibrationOutcome.NotArrived], which also lets the user enter the value again.
 */
object DexcomG7CalibrationText {

    /** Why the value may not go to the sensor now. */
    fun refusal(refusal: G7CalibrationGate.Refusal): TextRef = when (refusal) {
        G7CalibrationGate.Refusal.OUT_OF_RANGE      -> DexcomG7Strings.dexcom_g7_calibration_refused_range
        G7CalibrationGate.Refusal.TOO_OLD           -> DexcomG7Strings.dexcom_g7_calibration_refused_too_old
        G7CalibrationGate.Refusal.NOT_READY         -> DexcomG7Strings.dexcom_g7_calibration_refused_not_ready
        G7CalibrationGate.Refusal.NO_RECENT_READING -> DexcomG7Strings.dexcom_g7_calibration_refused_no_reading
        G7CalibrationGate.Refusal.RATE_UNKNOWN      -> DexcomG7Strings.dexcom_g7_calibration_refused_rate_unknown
        G7CalibrationGate.Refusal.CHANGING_TOO_FAST -> DexcomG7Strings.dexcom_g7_calibration_refused_too_fast
    }

    /**
     * The main line of the status card.
     *
     * @param askingAgain the sensor's calibration state is still read again for the last value
     *   that was written. An unclear answer is then not final: the card says the app asks again.
     */
    fun status(outcome: G7CalibrationOutcome?, waiting: Boolean, askingAgain: Boolean = false): TextRef = when {
        waiting || outcome is G7CalibrationOutcome.Pending -> DexcomG7Strings.dexcom_g7_calibration_waiting
        outcome is G7CalibrationOutcome.Accepted           -> accepted(outcome.progress)
        outcome is G7CalibrationOutcome.Refused            -> DexcomG7Strings.dexcom_g7_calibration_refused
        outcome is G7CalibrationOutcome.Unknown            ->
            if (askingAgain) DexcomG7Strings.dexcom_g7_calibration_unknown_asking else DexcomG7Strings.dexcom_g7_calibration_unknown

        outcome is G7CalibrationOutcome.NotArrived         -> DexcomG7Strings.dexcom_g7_calibration_not_arrived
        outcome is G7CalibrationOutcome.NotSent            -> DexcomG7Strings.dexcom_g7_calibration_dropped
        else                                               -> DexcomG7Strings.dexcom_g7_calibration_none
    }

    /** A value the sensor took, with how far the sensor is with it when it said so. */
    private fun accepted(progress: G7CalibrationOutcome.Progress): TextRef = when (progress) {
        G7CalibrationOutcome.Progress.WORKING   -> DexcomG7Strings.dexcom_g7_calibration_accepted_working
        G7CalibrationOutcome.Progress.DONE      -> DexcomG7Strings.dexcom_g7_calibration_accepted_done
        G7CalibrationOutcome.Progress.NOT_KNOWN -> DexcomG7Strings.dexcom_g7_calibration_accepted
    }

    /** Why a value was dropped before it was written. */
    fun notSentReason(reason: G7CalibrationOutcome.NotSent.Reason): TextRef =
        reason.gateRefusal?.let { refusal(it) } ?: DexcomG7Strings.dexcom_g7_calibration_dropped_sensor_changed
}
