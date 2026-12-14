package app.aaps.plugins.dexcomg7

import app.aaps.plugins.dexcomg7.driver.G7CalibrationOutcome
import app.aaps.plugins.dexcomg7.driver.session.G7CalibrationGate
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The user text for each calibration result. "Not sent" and "unknown" ask the user for opposite
 * things (enter it again / do not send it again), so they must never share a text.
 */
class DexcomG7CalibrationTextTest {

    @Test
    fun `a value dropped before the write says it was not sent and may be entered again`() {
        val notSent = G7CalibrationOutcome.NotSent(G7CalibrationOutcome.NotSent.Reason.NOT_READY)

        assertThat(DexcomG7CalibrationText.status(notSent, waiting = false))
            .isEqualTo(DexcomG7Strings.dexcom_g7_calibration_dropped)
    }

    @Test
    fun `a written value with no clear answer stays unknown`() {
        assertThat(DexcomG7CalibrationText.status(G7CalibrationOutcome.Unknown("no answer"), waiting = false))
            .isEqualTo(DexcomG7Strings.dexcom_g7_calibration_unknown)
    }

    @Test
    fun `an unclear answer says the app asks again, while it still does`() {
        val unknown = G7CalibrationOutcome.Unknown("no answer")

        assertThat(DexcomG7CalibrationText.status(unknown, waiting = false, askingAgain = true))
            .isEqualTo(DexcomG7Strings.dexcom_g7_calibration_unknown_asking)
        // Asking again only changes the text of an unclear answer.
        assertThat(DexcomG7CalibrationText.status(G7CalibrationOutcome.Refused("Rejected"), waiting = false, askingAgain = true))
            .isEqualTo(DexcomG7Strings.dexcom_g7_calibration_refused)
    }

    @Test
    fun `a value the sensor took says how far the sensor is with it, in one line`() {
        fun text(progress: G7CalibrationOutcome.Progress) =
            DexcomG7CalibrationText.status(G7CalibrationOutcome.Accepted("Accepted", progress), waiting = false)

        assertThat(text(G7CalibrationOutcome.Progress.NOT_KNOWN)).isEqualTo(DexcomG7Strings.dexcom_g7_calibration_accepted)
        assertThat(text(G7CalibrationOutcome.Progress.WORKING)).isEqualTo(DexcomG7Strings.dexcom_g7_calibration_accepted_working)
        assertThat(text(G7CalibrationOutcome.Progress.DONE)).isEqualTo(DexcomG7Strings.dexcom_g7_calibration_accepted_done)
    }

    @Test
    fun `a value that did not reach the sensor has its own text, not the unknown one`() {
        val text = DexcomG7CalibrationText.status(G7CalibrationOutcome.NotArrived, waiting = false)

        assertThat(text).isEqualTo(DexcomG7Strings.dexcom_g7_calibration_not_arrived)
        assertThat(text).isNotEqualTo(DexcomG7Strings.dexcom_g7_calibration_unknown)
    }

    @Test
    fun `not sent and unknown never share a text`() {
        val notSentTexts = G7CalibrationOutcome.NotSent.Reason.entries.map {
            DexcomG7CalibrationText.status(G7CalibrationOutcome.NotSent(it), waiting = false)
        }.toSet()

        assertThat(notSentTexts).containsExactly(DexcomG7Strings.dexcom_g7_calibration_dropped)
        assertThat(notSentTexts).doesNotContain(DexcomG7Strings.dexcom_g7_calibration_unknown)
    }

    @Test
    fun `the reason of a dropped value reads like the refusal before the confirmation`() {
        G7CalibrationGate.Refusal.entries.forEach { refusal ->
            assertThat(DexcomG7CalibrationText.notSentReason(G7CalibrationOutcome.NotSent.Reason.of(refusal)))
                .isEqualTo(DexcomG7CalibrationText.refusal(refusal))
        }
        assertThat(DexcomG7CalibrationText.notSentReason(G7CalibrationOutcome.NotSent.Reason.SENSOR_CHANGED))
            .isEqualTo(DexcomG7Strings.dexcom_g7_calibration_dropped_sensor_changed)
    }
}
