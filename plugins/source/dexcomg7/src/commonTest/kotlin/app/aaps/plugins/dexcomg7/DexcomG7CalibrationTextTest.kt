package app.aaps.plugins.dexcomg7

import app.aaps.plugins.dexcomg7.driver.G7CalibrationOutcome
import app.aaps.plugins.dexcomg7.driver.session.G7CalibrationGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

/**
 * The user text for each calibration result. "Not sent" and "unknown" ask the user for opposite
 * things (enter it again / do not send it again), so they must never share a text.
 */
class DexcomG7CalibrationTextTest {

    @Test
    fun `a value dropped before the write says it was not sent and may be entered again`() {
        val notSent = G7CalibrationOutcome.NotSent(G7CalibrationOutcome.NotSent.Reason.NOT_READY)

        assertEquals(DexcomG7Strings.dexcom_g7_calibration_dropped, DexcomG7CalibrationText.status(notSent, waiting = false))
    }

    @Test
    fun `a written value with no clear answer stays unknown`() {
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_unknown, DexcomG7CalibrationText.status(G7CalibrationOutcome.Unknown("no answer"), waiting = false))
    }

    @Test
    fun `an unclear answer says the app asks again while it still does`() {
        val unknown = G7CalibrationOutcome.Unknown("no answer")

        assertEquals(DexcomG7Strings.dexcom_g7_calibration_unknown_asking, DexcomG7CalibrationText.status(unknown, waiting = false, askingAgain = true))
        // Asking again only changes the text of an unclear answer.
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_refused, DexcomG7CalibrationText.status(G7CalibrationOutcome.Refused("Rejected"), waiting = false, askingAgain = true))
    }

    @Test
    fun `a value the sensor took says how far the sensor is with it in one line`() {
        fun text(progress: G7CalibrationOutcome.Progress) =
            DexcomG7CalibrationText.status(G7CalibrationOutcome.Accepted("Accepted", progress), waiting = false)

        assertEquals(DexcomG7Strings.dexcom_g7_calibration_accepted, text(G7CalibrationOutcome.Progress.NOT_KNOWN))
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_accepted_working, text(G7CalibrationOutcome.Progress.WORKING))
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_accepted_done, text(G7CalibrationOutcome.Progress.DONE))
    }

    @Test
    fun `a value that did not reach the sensor has its own text and not the unknown one`() {
        val text = DexcomG7CalibrationText.status(G7CalibrationOutcome.NotArrived, waiting = false)

        assertEquals(DexcomG7Strings.dexcom_g7_calibration_not_arrived, text)
        assertNotEquals(DexcomG7Strings.dexcom_g7_calibration_unknown, text)
    }

    @Test
    fun `not sent and unknown never share a text`() {
        val notSentTexts = G7CalibrationOutcome.NotSent.Reason.entries.map {
            DexcomG7CalibrationText.status(G7CalibrationOutcome.NotSent(it), waiting = false)
        }.toSet()

        assertEquals(setOf(DexcomG7Strings.dexcom_g7_calibration_dropped), notSentTexts)
        assertFalse(DexcomG7Strings.dexcom_g7_calibration_unknown in notSentTexts)
    }

    @Test
    fun `the reason of a dropped value reads like the refusal before the confirmation`() {
        G7CalibrationGate.Refusal.entries.forEach { refusal ->
            assertEquals(DexcomG7CalibrationText.refusal(refusal), DexcomG7CalibrationText.notSentReason(G7CalibrationOutcome.NotSent.Reason.of(refusal)))
        }
        assertEquals(DexcomG7Strings.dexcom_g7_calibration_dropped_sensor_changed, DexcomG7CalibrationText.notSentReason(G7CalibrationOutcome.NotSent.Reason.SENSOR_CHANGED))
    }
}
