package app.aaps.plugins.dexcomg7

import app.aaps.plugins.dexcomoneplus.OnePlusCalibrationOutcome
import app.aaps.plugins.dexcomoneplus.session.OnePlusCalibrationGate
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The user text for each calibration result. "Not sent" and "unknown" ask the user for opposite
 * things (enter it again / do not send it again), so they must never share a text.
 */
class DexcomOnePlusCalibrationTextTest {

    @Test
    fun `a value dropped before the write says it was not sent and may be entered again`() {
        val notSent = OnePlusCalibrationOutcome.NotSent(OnePlusCalibrationOutcome.NotSent.Reason.NOT_READY)

        assertThat(DexcomOnePlusCalibrationText.status(notSent, waiting = false))
            .isEqualTo(DexcomG7Strings.dexcom_oneplus_calibration_dropped)
    }

    @Test
    fun `a written value with no clear answer stays unknown`() {
        assertThat(DexcomOnePlusCalibrationText.status(OnePlusCalibrationOutcome.Unknown("no answer"), waiting = false))
            .isEqualTo(DexcomG7Strings.dexcom_oneplus_calibration_unknown)
    }

    @Test
    fun `an unclear answer says the app asks again, while it still does`() {
        val unknown = OnePlusCalibrationOutcome.Unknown("no answer")

        assertThat(DexcomOnePlusCalibrationText.status(unknown, waiting = false, askingAgain = true))
            .isEqualTo(DexcomG7Strings.dexcom_oneplus_calibration_unknown_asking)
        // Asking again only changes the text of an unclear answer.
        assertThat(DexcomOnePlusCalibrationText.status(OnePlusCalibrationOutcome.Refused("Rejected"), waiting = false, askingAgain = true))
            .isEqualTo(DexcomG7Strings.dexcom_oneplus_calibration_refused)
    }

    @Test
    fun `a value the sensor took says how far the sensor is with it, in one line`() {
        fun text(progress: OnePlusCalibrationOutcome.Progress) =
            DexcomOnePlusCalibrationText.status(OnePlusCalibrationOutcome.Accepted("Accepted", progress), waiting = false)

        assertThat(text(OnePlusCalibrationOutcome.Progress.NOT_KNOWN)).isEqualTo(DexcomG7Strings.dexcom_oneplus_calibration_accepted)
        assertThat(text(OnePlusCalibrationOutcome.Progress.WORKING)).isEqualTo(DexcomG7Strings.dexcom_oneplus_calibration_accepted_working)
        assertThat(text(OnePlusCalibrationOutcome.Progress.DONE)).isEqualTo(DexcomG7Strings.dexcom_oneplus_calibration_accepted_done)
    }

    @Test
    fun `a value that did not reach the sensor has its own text, not the unknown one`() {
        val text = DexcomOnePlusCalibrationText.status(OnePlusCalibrationOutcome.NotArrived, waiting = false)

        assertThat(text).isEqualTo(DexcomG7Strings.dexcom_oneplus_calibration_not_arrived)
        assertThat(text).isNotEqualTo(DexcomG7Strings.dexcom_oneplus_calibration_unknown)
    }

    @Test
    fun `not sent and unknown never share a text`() {
        val notSentTexts = OnePlusCalibrationOutcome.NotSent.Reason.entries.map {
            DexcomOnePlusCalibrationText.status(OnePlusCalibrationOutcome.NotSent(it), waiting = false)
        }.toSet()

        assertThat(notSentTexts).containsExactly(DexcomG7Strings.dexcom_oneplus_calibration_dropped)
        assertThat(notSentTexts).doesNotContain(DexcomG7Strings.dexcom_oneplus_calibration_unknown)
    }

    @Test
    fun `the reason of a dropped value reads like the refusal before the confirmation`() {
        OnePlusCalibrationGate.Refusal.entries.forEach { refusal ->
            assertThat(DexcomOnePlusCalibrationText.notSentReason(OnePlusCalibrationOutcome.NotSent.Reason.of(refusal)))
                .isEqualTo(DexcomOnePlusCalibrationText.refusal(refusal))
        }
        assertThat(DexcomOnePlusCalibrationText.notSentReason(OnePlusCalibrationOutcome.NotSent.Reason.SENSOR_CHANGED))
            .isEqualTo(DexcomG7Strings.dexcom_oneplus_calibration_dropped_sensor_changed)
    }
}
