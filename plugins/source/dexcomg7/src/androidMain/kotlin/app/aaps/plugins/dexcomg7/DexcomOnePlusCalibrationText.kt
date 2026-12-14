package app.aaps.plugins.dexcomg7

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.dexcomoneplus.OnePlusCalibrationOutcome
import app.aaps.plugins.dexcomoneplus.session.OnePlusCalibrationGate

/**
 * Which user text goes with a sensor calibration result. One place for the plugin and the status
 * screen, so a refusal before the confirmation and a value dropped at send time read the same.
 *
 * [OnePlusCalibrationOutcome.NotSent] and [OnePlusCalibrationOutcome.Unknown] must never share a
 * text: after NotSent nothing reached the sensor and the user may enter the value again, after
 * Unknown the value was written and must not be sent again. The same holds for
 * [OnePlusCalibrationOutcome.NotArrived], which also lets the user enter the value again.
 */
object DexcomOnePlusCalibrationText {

    /** Why the value may not go to the sensor now. */
    fun refusal(refusal: OnePlusCalibrationGate.Refusal): TextRef = when (refusal) {
        OnePlusCalibrationGate.Refusal.OUT_OF_RANGE      -> DexcomG7Strings.dexcom_oneplus_calibration_refused_range
        OnePlusCalibrationGate.Refusal.TOO_OLD           -> DexcomG7Strings.dexcom_oneplus_calibration_refused_too_old
        OnePlusCalibrationGate.Refusal.NOT_READY         -> DexcomG7Strings.dexcom_oneplus_calibration_refused_not_ready
        OnePlusCalibrationGate.Refusal.NO_RECENT_READING -> DexcomG7Strings.dexcom_oneplus_calibration_refused_no_reading
        OnePlusCalibrationGate.Refusal.RATE_UNKNOWN      -> DexcomG7Strings.dexcom_oneplus_calibration_refused_rate_unknown
        OnePlusCalibrationGate.Refusal.CHANGING_TOO_FAST -> DexcomG7Strings.dexcom_oneplus_calibration_refused_too_fast
    }

    /**
     * The main line of the status card.
     *
     * @param askingAgain the sensor's calibration state is still read again for the last value
     *   that was written. An unclear answer is then not final: the card says the app asks again.
     */
    fun status(outcome: OnePlusCalibrationOutcome?, waiting: Boolean, askingAgain: Boolean = false): TextRef = when {
        waiting || outcome is OnePlusCalibrationOutcome.Pending -> DexcomG7Strings.dexcom_oneplus_calibration_waiting
        outcome is OnePlusCalibrationOutcome.Accepted           -> accepted(outcome.progress)
        outcome is OnePlusCalibrationOutcome.Refused            -> DexcomG7Strings.dexcom_oneplus_calibration_refused
        outcome is OnePlusCalibrationOutcome.Unknown            ->
            if (askingAgain) DexcomG7Strings.dexcom_oneplus_calibration_unknown_asking else DexcomG7Strings.dexcom_oneplus_calibration_unknown

        outcome is OnePlusCalibrationOutcome.NotArrived         -> DexcomG7Strings.dexcom_oneplus_calibration_not_arrived
        outcome is OnePlusCalibrationOutcome.NotSent            -> DexcomG7Strings.dexcom_oneplus_calibration_dropped
        else                                                    -> DexcomG7Strings.dexcom_oneplus_calibration_none
    }

    /** A value the sensor took, with how far the sensor is with it when it said so. */
    private fun accepted(progress: OnePlusCalibrationOutcome.Progress): TextRef = when (progress) {
        OnePlusCalibrationOutcome.Progress.WORKING   -> DexcomG7Strings.dexcom_oneplus_calibration_accepted_working
        OnePlusCalibrationOutcome.Progress.DONE      -> DexcomG7Strings.dexcom_oneplus_calibration_accepted_done
        OnePlusCalibrationOutcome.Progress.NOT_KNOWN -> DexcomG7Strings.dexcom_oneplus_calibration_accepted
    }

    /** Why a value was dropped before it was written. */
    fun notSentReason(reason: OnePlusCalibrationOutcome.NotSent.Reason): TextRef =
        reason.gateRefusal?.let { refusal(it) } ?: DexcomG7Strings.dexcom_oneplus_calibration_dropped_sensor_changed
}
