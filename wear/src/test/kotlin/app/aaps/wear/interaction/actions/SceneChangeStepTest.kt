package app.aaps.wear.interaction.actions

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.scenes.SceneDraft
import app.aaps.core.interfaces.scenes.SceneValues
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The steps of the scene dialog: a value that cannot move leaves the draft as it was, so the dialog has nothing to
 * send. The step rules themselves are tested with `SceneDraft`.
 */
class SceneChangeStepTest {

    private val now = 1_000_000_000L
    private val startTargetMgdl = 100.0

    private fun running(targetMgdl: Double? = null, percentage: Int = 100, endsAt: Long? = now + T.hours(1).msecs()) =
        SceneDraft.running(SceneValues(endsAt = endsAt, percentage = percentage, targetMgdl = targetMgdl, smb = true))

    @Test
    fun `a step up of the highest target in mg per dL changes nothing`() {
        val draft = running(targetMgdl = 180.0)

        val stepped = draft.withTargetStep(1, GlucoseUnit.MGDL, startTargetMgdl)

        assertThat(stepped).isEqualTo(draft)
        assertThat(stepped.canApply).isFalse()
    }

    @Test
    fun `a step up of the highest target in mmol per L changes nothing`() {
        val draft = running(targetMgdl = 10.0 * Constants.MMOLL_TO_MGDL)

        val stepped = draft.withTargetStep(1, GlucoseUnit.MMOL, startTargetMgdl)

        assertThat(stepped).isEqualTo(draft)
        assertThat(stepped.canApply).isFalse()
    }

    /** 4.0 mmol/L is 72.06 mg/dL, a hair above the end of the range at 72 mg/dL */
    @Test
    fun `a step down of the lowest target in mmol per L changes nothing`() {
        val draft = running(targetMgdl = 4.0 * Constants.MMOLL_TO_MGDL)

        val stepped = draft.withTargetStep(-1, GlucoseUnit.MMOL, startTargetMgdl)

        assertThat(stepped).isEqualTo(draft)
        assertThat(stepped.canApply).isFalse()
    }

    @Test
    fun `steps down in mmol per L stop at the lowest value that the watch shows`() {
        var draft = running(targetMgdl = 5.0 * Constants.MMOLL_TO_MGDL)
        repeat(5) { draft = draft.withTargetStep(-1, GlucoseUnit.MMOL, startTargetMgdl) }

        assertThat(draft.values.targetMgdl!!).isWithin(0.001).of(4.0 * Constants.MMOLL_TO_MGDL)
    }

    @Test
    fun `steps up from a lower target stop at the highest value that the watch shows`() {
        var draft = running(targetMgdl = 160.0)
        repeat(5) { draft = draft.withTargetStep(1, GlucoseUnit.MGDL, startTargetMgdl) }

        assertThat(draft.values.targetMgdl).isEqualTo(180.0)
    }

    @Test
    fun `a target inside the range still steps`() {
        val draft = running(targetMgdl = 120.0)

        assertThat(draft.withTargetStep(1, GlucoseUnit.MGDL, startTargetMgdl).values.targetMgdl).isEqualTo(130.0)
        assertThat(draft.withTargetStep(-1, GlucoseUnit.MGDL, startTargetMgdl).values.targetMgdl).isEqualTo(110.0)
    }

    @Test
    fun `the first step with no target starts at the target of the profile`() {
        val draft = running(targetMgdl = null)

        assertThat(draft.withTargetStep(1, GlucoseUnit.MGDL, startTargetMgdl).values.targetMgdl).isNotNull()
    }

    @Test
    fun `the percentage steps inside its range and stops at the end of it`() {
        val top = running(percentage = Constants.CPP_PERCENTAGE_RANGE.endInclusive.toInt())

        assertThat(top.withPercentageStep(1)).isEqualTo(top)
        assertThat(running(percentage = 100).withPercentageStep(1).values.percentage).isEqualTo(105)
    }

    @Test
    fun `the end steps by 15 minutes and stops when too little time would be left`() {
        val draft = running(endsAt = now + T.mins(30).msecs())
        val soon = running(endsAt = now + T.mins(10).msecs())

        assertThat(draft.withEndStep(-1, now).values.endsAt).isEqualTo(now + T.mins(15).msecs())
        assertThat(soon.withEndStep(-1, now)).isEqualTo(soon)
    }
}
