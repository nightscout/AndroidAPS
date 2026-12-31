package app.aaps.core.interfaces.alerts

import app.aaps.core.keys.interfaces.TextRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlertStageTest {

    private val low = AlertStage(AlertSeverity.CRITICAL, low = AlertStage.Depth(6000, 930))
    private val urgentLow = AlertStage(AlertSeverity.CRITICAL, low = AlertStage.Depth(7000, 1000))
    private val high = AlertStage(AlertSeverity.WARNING, high = AlertStage.Depth(2000, 180))

    /** The phones compare them with each other's, so a phone with an older AAPS must get the same numbers. */
    @Test
    fun theNumbersOfTheKindsStayAsTheyAre() {
        assertEquals(
            mapOf("URGENT_LOW" to 7, "LOW" to 6, "PREDICTED_LOW" to 5, "FALLING_FAST" to 4, "PERSISTENT_HIGH" to 3, "HIGH" to 2, "RISING_FAST" to 1, "STALE" to 0),
            BgAlert.entries.associate { it.name to it.seriousness }
        )
    }

    @Test
    fun anAnswerHoldsForWhatIsNotWorse() {
        assertTrue(low.covers(low))
        assertTrue(urgentLow.covers(low))
        assertFalse(low.covers(urgentLow))
        assertFalse(high.covers(high.copy(severity = AlertSeverity.CRITICAL)))
    }

    /** Persistent high over 180 is more serious than a high over 250, but the 250 is news to who answered it. */
    @Test
    fun furtherPastTheRangeIsWorseWhateverItsName() {
        val persistent = AlertStage(AlertSeverity.WARNING, high = AlertStage.Depth(3000, 180))
        val over250 = AlertStage(AlertSeverity.WARNING, high = AlertStage.Depth(2000, 250))
        assertFalse(persistent.covers(over250))
        assertFalse(over250.covers(persistent))
    }

    @Test
    fun theOtherSideOfTheRangeIsNotAnswered() {
        assertFalse(low.covers(high.copy(severity = AlertSeverity.CRITICAL)))
        assertFalse(high.copy(severity = AlertSeverity.CRITICAL).covers(low))
    }

    /** A high that comes down fast: the answer is for both, and it holds for the high when the fall is over. */
    @Test
    fun anAnswerToBothSidesHoldsForEach() {
        val fallingFromHigh = AlertStage(AlertSeverity.CRITICAL, low = AlertStage.Depth(4300, 0), high = AlertStage.Depth(2000, 180))
        assertTrue(fallingFromHigh.covers(high))
        assertFalse(high.covers(fallingFromHigh))
        assertEquals(high.high, fallingFromHigh.onSidesOf(high).high)
        assertEquals(null, fallingFromHigh.onSidesOf(high).low)
    }

    private val falling = AlertStage(AlertSeverity.WARNING, low = AlertStage.Depth(4150, 0))
    private val predictedLow = AlertStage(AlertSeverity.WARNING, low = AlertStage.Depth(5930, 0))

    /** The master has the prediction before a client has it: the user dismissed the fall there and saw no predicted low. */
    @Test
    fun aDismissedFallOnAnotherPhoneAnswersThePredictedLowHere() {
        assertEquals(predictedLow, falling.answerOn(predictedLow))
        assertEquals(falling, falling.answerOn(falling))
        // On one phone the predicted low is news: there the user sees it
        assertFalse(falling.covers(predictedLow))
        // The high that it comes down from stays as it was answered
        val from180 = falling.copy(high = AlertStage.Depth(2000, 180))
        assertEquals(from180.copy(low = predictedLow.low), from180.answerOn(predictedLow.copy(high = AlertStage.Depth(2000, 250))))
    }

    @Test
    fun aDismissedFallDoesNotAnswerALowThatIsThereNorAnAlarm() {
        assertEquals(null, falling.answerOn(low.copy(severity = AlertSeverity.WARNING)))
        assertEquals(null, falling.answerOn(urgentLow))
        assertEquals(null, falling.answerOn(predictedLow.copy(severity = AlertSeverity.CRITICAL)))
        // A faster fall and a prediction below a lower limit are worse
        assertEquals(null, falling.answerOn(falling.copy(low = AlertStage.Depth(4300, 0))))
        assertEquals(null, predictedLow.answerOn(predictedLow.copy(low = AlertStage.Depth(5940, 0))))
        // Rising fast is on the other side
        assertEquals(null, AlertStage(AlertSeverity.WARNING, high = AlertStage.Depth(1150, 0)).answerOn(predictedLow))
    }

    private fun alert(stage: AlertStage?, raisedAt: Long = 1_000L) =
        Alert(kind = BgAlert.LOW, key = "glucose", severity = AlertSeverity.CRITICAL, title = TextRef.Literal("Low"), raisedAt = raisedAt, stage = stage)

    @Test
    fun aDismissalOfAnotherPhoneIsForAnAlarmThatHadBegunAndIsNotWorse() {
        val silence = SharedSilence(BgAlert.SOURCE, "glucose", until = 60 * 60_000L, sentAt = 30 * 60_000L, stage = low)

        assertTrue(silence.isFor(alert(low)))
        assertFalse(silence.isFor(alert(urgentLow)))
        // The phones may raise it one reading apart, not more
        assertTrue(silence.isFor(alert(low, raisedAt = 35 * 60_000L)))
        assertFalse(silence.isFor(alert(low, raisedAt = 40 * 60_000L)))
        // From a phone that does not tell how bad it was, for an alarm that has a stage: not enough to quiet it
        assertFalse(silence.copy(stage = null).isFor(alert(low)))
        assertTrue(silence.copy(stage = null).isFor(alert(null)))
    }

    @Test
    fun theStageTravelsWithTheDismissal() {
        val silence = SharedSilence(BgAlert.SOURCE, "glucose", until = 2L, sentAt = 1L, stage = low.copy(high = AlertStage.Depth(1000, 0)))
        assertEquals(listOf(silence), SharedSilence.parse(SharedSilence.toJson(listOf(silence))))
    }

    private fun dismissedAt(minute: Int, key: String = "glucose") =
        SharedSilence(BgAlert.SOURCE, key, until = (minute + 60) * 60_000L, sentAt = minute * 60_000L, stage = low)

    /** A phone without network sends its Dismiss when it is back. By then the user may have dismissed again on another one. */
    @Test
    fun aDismissalThatComesLateDoesNotReplaceANewerOne() {
        val newer = dismissedAt(minute = 20)

        assertEquals(listOf(newer), SharedSilence.merge(listOf(newer), dismissedAt(minute = 0), now = 30 * 60_000L))
        // Another alarm has its own
        val missedReadings = dismissedAt(minute = 0, key = "stale")
        assertEquals(listOf(newer, missedReadings), SharedSilence.merge(listOf(newer), missedReadings, now = 30 * 60_000L))
    }

    /** The clocks of two phones may differ: a time a little earlier does not mean that it was given earlier. */
    @Test
    fun aDismissalFromAClockThatIsALittleBehindCounts() {
        val late = dismissedAt(minute = 0)

        assertEquals(listOf(late), SharedSilence.merge(listOf(dismissedAt(minute = 4)), late, now = 5 * 60_000L))
    }

    @Test
    fun aDismissalThatIsOverIsNotKept() {
        val over = dismissedAt(minute = 0)

        assertEquals(emptyList(), SharedSilence.merge(emptyList(), over, now = over.until))
    }

    @Test
    fun aDismissalIsSettledOnceTheMasterHasItOrANewerOne() {
        val mine = dismissedAt(minute = 0)

        assertTrue(mine.isSettledIn(listOf(mine)))
        assertTrue(mine.isSettledIn(listOf(dismissedAt(minute = 20))))
        assertFalse(mine.isSettledIn(emptyList()))
        assertFalse(mine.isSettledIn(listOf(dismissedAt(minute = -20))))
        assertFalse(mine.isSettledIn(listOf(dismissedAt(minute = 20, key = "stale"))))
    }
}
