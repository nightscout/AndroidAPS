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
}
