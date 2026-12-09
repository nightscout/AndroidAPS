package app.aaps.ui.compose.scenesSheet

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.scenes.SceneChange
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SceneDraftTest {

    private val now = T.hours(1000).msecs()
    private val sport = SceneValues(endsAt = now + T.hours(1).msecs(), percentage = 80, targetMgdl = 140.0, smb = true)

    @Test
    fun anUntouchedCardHasNothingToApply() {
        val draft = SceneDraft.running(sport)

        assertFalse(draft.canApply)
        assertTrue(draft.toChange().isEmpty)
    }

    /** Only what was changed goes to the master */
    @Test
    fun theChangeHasOnlyWhatChanged() {
        val draft = SceneDraft.running(sport).stepPercentage(1).toggleSmb()

        assertTrue(draft.canApply)
        assertEquals(SceneChange(profilePercentage = 85, smb = false), draft.toChange())
    }

    @Test
    fun aValueSteppedBackIsNotAChange() {
        val draft = SceneDraft.running(sport).stepPercentage(1).stepPercentage(-1)

        assertFalse(draft.canApply)
    }

    @Test
    fun thePercentageStaysInItsRange() {
        val top = SceneDraft.running(sport.copy(percentage = Constants.CPP_PERCENTAGE_RANGE.endInclusive.toInt()))
        val bottom = SceneDraft.running(sport.copy(percentage = Constants.CPP_PERCENTAGE_RANGE.start.toInt()))

        assertFalse(top.canStepPercentage(1))
        assertTrue(top.canStepPercentage(-1))
        assertFalse(bottom.canStepPercentage(-1))
    }

    /** A value between two grid points moves to the nearer one in that direction */
    @Test
    fun aTargetOffTheGridMovesToTheGrid() {
        val draft = SceneDraft.running(sport.copy(targetMgdl = 83.0))

        assertEquals(90.0, draft.stepTarget(1, GlucoseUnit.MGDL, 100.0).values.targetMgdl)
        assertEquals(80.0, draft.stepTarget(-1, GlucoseUnit.MGDL, 100.0).values.targetMgdl)
    }

    /** With no target, the first step starts from the target of the profile */
    @Test
    fun theFirstTargetStartsFromTheProfile() {
        val draft = SceneDraft.running(sport.copy(targetMgdl = null))

        assertTrue(draft.canStepTarget(1, GlucoseUnit.MGDL, 100.0))
        assertEquals(110.0, draft.stepTarget(1, GlucoseUnit.MGDL, 100.0).values.targetMgdl)
    }

    @Test
    fun inMmolTheTargetStepsHalfAMmol() {
        // 5.5 mmol/L
        val draft = SceneDraft.running(sport.copy(targetMgdl = 5.5 * Constants.MMOLL_TO_MGDL))

        val stepped = draft.stepTarget(1, GlucoseUnit.MMOL, 100.0).values.targetMgdl!!

        assertTrue(abs(stepped - 6.0 * Constants.MMOLL_TO_MGDL) < 0.01)
    }

    /** At the top of the range a step in mmol/L would only move the value a hair: there is no step */
    @Test
    fun theTargetStaysInItsRange() {
        val top = SceneDraft.running(sport.copy(targetMgdl = Constants.TT_RANGE_MGDL.endInclusive))

        assertFalse(top.canStepTarget(1, GlucoseUnit.MMOL, 100.0))
        assertFalse(top.canStepTarget(1, GlucoseUnit.MGDL, 100.0))
        // The top, 180.16 mg/dL, is a hair above a grid point: a step down goes a whole step, not that hair
        assertEquals(170.0, top.stepTarget(-1, GlucoseUnit.MGDL, 100.0).values.targetMgdl)
        assertTrue(abs(top.stepTarget(-1, GlucoseUnit.MMOL, 100.0).values.targetMgdl!! - 9.5 * Constants.MMOLL_TO_MGDL) < 0.01)
    }

    @Test
    fun theEndMovesByAQuarterHour() {
        val draft = SceneDraft.running(sport).stepEnd(1, now)

        assertEquals(SceneChange(endsAt = now + T.mins(75).msecs()), draft.toChange())
    }

    /** The end cannot come closer than five minutes from now: to end it now, there is End */
    @Test
    fun theEndStaysAfterNow() {
        val draft = SceneDraft.running(sport.copy(endsAt = now + T.mins(15).msecs()))

        assertFalse(draft.canStepEnd(-1, now))
        // Ten minutes earlier, the same end is fifteen minutes away again
        assertTrue(draft.canStepEnd(-1, now - T.mins(10).msecs()))
    }

    @Test
    fun aSceneWithoutAnEndKeepsNone() {
        val draft = SceneDraft.running(sport.copy(endsAt = null))

        assertFalse(draft.canStepEnd(1, now))
        assertEquals(draft, draft.stepEnd(1, now))
    }

    /** The Ongoing scene ends an hour after the card opened, at a whole five minutes */
    @Test
    fun theOngoingSceneEndsInAboutAnHour() {
        val opened = now + T.mins(2).msecs()

        val draft = SceneDraft.ongoing(sport.copy(endsAt = null), opened)

        assertEquals(now + T.mins(65).msecs(), draft.values.endsAt)
    }

    /** The Ongoing scene always sends its end, but its end alone starts nothing */
    @Test
    fun theOngoingSceneNeedsSomethingBesidesItsEnd() {
        val draft = SceneDraft.ongoing(sport.copy(endsAt = null), now)

        assertFalse(draft.canApply)
        assertFalse(draft.stepEnd(1, now).canApply)
        val withSmb = draft.toggleSmb()
        assertTrue(withSmb.canApply)
        assertEquals(SceneChange(endsAt = now + T.hours(1).msecs(), smb = false), withSmb.toChange())
    }
}
