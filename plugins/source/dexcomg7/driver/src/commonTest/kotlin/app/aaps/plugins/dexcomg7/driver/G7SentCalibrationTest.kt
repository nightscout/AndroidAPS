package app.aaps.plugins.dexcomg7.driver

import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationBoundsRx.Processing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What the sensor's calibration state does to the last value that was sent: when it is read again,
 * when the reads stop, and what the card may say.
 *
 * Test names here carry no comma: Kotlin/Native rejects one inside a backtick quoted name.
 */
class G7SentCalibrationTest {

    private val accepted = G7SentCalibration.written(glucoseMgdl = 150, bloodAtMs = 1_000L, dexTimeSeconds = 9_970)
        .copy(outcome = G7CalibrationOutcome.Accepted("Accepted (34000100)"))

    private fun progressOf(sent: G7SentCalibration) = (sent.outcome as G7CalibrationOutcome.Accepted).progress

    @Test
    fun `a value just written is unknown until the sensor answers`() {
        val written = G7SentCalibration.written(glucoseMgdl = 150, bloodAtMs = 1_000L, dexTimeSeconds = 9_970)
        assertEquals(G7CalibrationOutcome.Unknown(G7SentCalibration.NO_ANSWER), written.outcome)
        assertEquals(G7CalibrationOutcome.Unknown(G7SentCalibration.NO_ANSWER), written.answered(null).outcome)
        // The sensor is asked in the next connections: its state can still settle it.
        assertTrue(written.answered(null).wantsStateRead())
    }

    @Test
    fun `in progress means working and the state is read again`() {
        val working = accepted.withState(Processing.IN_PROGRESS, matchesSent = true)
        assertEquals(G7CalibrationOutcome.Progress.WORKING, progressOf(working))
        assertTrue(working.wantsStateRead())
        // The raw answer is kept as it came.
        assertEquals("Accepted (34000100)", (working.outcome as G7CalibrationOutcome.Accepted).detail)
    }

    @Test
    fun `both complete states mean done and end the reads`() {
        for (state in listOf(Processing.COMPLETE_HIGH, Processing.COMPLETE_LOW)) {
            val done = accepted.withState(Processing.IN_PROGRESS, matchesSent = true).withState(state, matchesSent = true)
            assertEquals(G7CalibrationOutcome.Progress.DONE, progressOf(done))
            assertFalse(done.wantsStateRead())
        }
    }

    @Test
    fun `a sensor that stays in progress is read three times and then only accepted`() {
        var sent = accepted.withState(Processing.IN_PROGRESS, matchesSent = true)
        var reads = 0
        while (sent.wantsStateRead()) {
            sent = sent.stateReadStarted().withState(Processing.IN_PROGRESS, matchesSent = true)
            reads++
        }
        assertEquals(G7SentCalibration.STATE_READS, reads)
        assertEquals(G7CalibrationOutcome.Progress.NOT_KNOWN, progressOf(sent))
    }

    @Test
    fun `a sensor that stays silent is asked three times and then only accepted`() {
        var sent = accepted.withState(Processing.IN_PROGRESS, matchesSent = true)
        var reads = 0
        while (sent.wantsStateRead()) {
            // No answer comes back: only the try is counted.
            sent = sent.stateReadStarted()
            reads++
        }
        assertEquals(G7SentCalibration.STATE_READS, reads)
        assertEquals(G7CalibrationOutcome.Progress.NOT_KNOWN, progressOf(sent))
    }

    @Test
    fun `a lost answer is settled by a state that holds the value`() {
        val lost = accepted.answered(null)
        val settled = lost.withState(Processing.IN_PROGRESS, matchesSent = true)
        assertEquals(
            G7CalibrationOutcome.Accepted(G7SentCalibration.FOUND_IN_STATE, G7CalibrationOutcome.Progress.WORKING),
            settled.outcome,
        )
    }

    @Test
    fun `a lost answer is settled in a later connection by a state that holds the value`() {
        val settled = accepted.answered(null).stateReadStarted().withState(Processing.COMPLETE_HIGH, matchesSent = true)
        assertEquals(
            G7CalibrationOutcome.Accepted(G7SentCalibration.FOUND_IN_STATE, G7CalibrationOutcome.Progress.DONE),
            settled.outcome,
        )
        assertFalse(settled.wantsStateRead())
    }

    @Test
    fun `a lost answer ends as not arrived when a later state holds another value`() {
        val notArrived = accepted.answered(null).stateReadStarted().withState(Processing.COMPLETE_HIGH, matchesSent = false)
        assertEquals(G7CalibrationOutcome.NotArrived, notArrived.outcome)
        assertFalse(notArrived.wantsStateRead())
    }

    @Test
    fun `a state about another value right after the write does not settle a lost answer`() {
        // The sensor may not show a value it has just received. Wait for the next connection.
        val lost = accepted.answered(null).withState(Processing.COMPLETE_HIGH, matchesSent = false)
        assertEquals(G7CalibrationOutcome.Unknown(G7SentCalibration.NO_ANSWER), lost.outcome)
        assertTrue(lost.wantsStateRead())
    }

    @Test
    fun `a lost answer the sensor never settles stays unknown after three tries`() {
        var sent = accepted.answered(null)
        var reads = 0
        while (sent.wantsStateRead()) {
            sent = sent.stateReadStarted()
            reads++
        }
        assertEquals(G7SentCalibration.STATE_READS, reads)
        assertEquals(G7CalibrationOutcome.Unknown(G7SentCalibration.NO_ANSWER), sent.outcome)
    }

    @Test
    fun `a state about another value only ends the reads for a value the sensor took`() {
        val other = accepted.withState(Processing.IN_PROGRESS, matchesSent = true).withState(Processing.COMPLETE_HIGH, matchesSent = false)
        assertEquals(G7CalibrationOutcome.Progress.NOT_KNOWN, progressOf(other))
        assertFalse(other.wantsStateRead())
    }

    @Test
    fun `a refusal stays a refusal whatever the state says`() {
        val refused = accepted.copy(outcome = G7CalibrationOutcome.Refused("Rejected"))
        val after = refused.withState(Processing.COMPLETE_HIGH, matchesSent = true)
        assertEquals(G7CalibrationOutcome.Refused("Rejected"), after.outcome)
        assertFalse(after.wantsStateRead())
    }
}
