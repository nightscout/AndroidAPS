package app.aaps.core.interfaces.scenes

import androidx.compose.runtime.Immutable
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.time.T
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** The values of the scene card: what the running scene sets now, or with no scene running what the phone has now */
@Immutable
data class SceneValues(
    /** When the scene ends; null: it has no end (only a scene from the list can have none) */
    val endsAt: Long?,
    val percentage: Int,
    /** The temp target in mg/dL; null: there is none */
    val targetMgdl: Double?,
    val smb: Boolean
)

/**
 * What the user set with −/+ on the scene card of the scenes sheet, starting from [base]. Only what differs from [base]
 * goes into the change. The Ongoing scene ([ongoing]: no scene runs, Apply starts one) always sends its end, because it
 * always has one, but needs at least one other value to start.
 *
 * The scene dialog of the watch uses it too, so the phone and the watch step the values by the same rules.
 */
@Immutable
data class SceneDraft(val base: SceneValues, val values: SceneValues, val ongoing: Boolean) {

    /** Something to apply */
    val canApply: Boolean get() = if (ongoing) values.copy(endsAt = base.endsAt) != base else values != base

    fun toChange(): SceneChange = SceneChange(
        endsAt = values.endsAt?.takeIf { ongoing || it != base.endsAt },
        profilePercentage = values.percentage.takeIf { it != base.percentage },
        targetMgdl = values.targetMgdl?.takeIf { it != base.targetMgdl },
        smb = values.smb.takeIf { it != base.smb }
    )

    fun canStepPercentage(direction: Int): Boolean = steppedPercentage(direction) != values.percentage
    fun stepPercentage(direction: Int): SceneDraft = copy(values = values.copy(percentage = steppedPercentage(direction)))
    private fun steppedPercentage(direction: Int): Int =
        stepOnGrid(values.percentage.toDouble(), direction, PERCENTAGE_STEP, Constants.CPP_PERCENTAGE_RANGE).toInt()

    /** With no target yet, the first step starts at [startMgdl], the target of the profile */
    fun canStepTarget(direction: Int, units: GlucoseUnit, startMgdl: Double): Boolean {
        val target = values.targetMgdl ?: return true
        // Not equality: at the end of the range a step in mmol/L comes back a hair off the value it started from
        return abs(steppedTarget(direction, units, startMgdl) - target) > TARGET_SAME_MGDL
    }

    fun stepTarget(direction: Int, units: GlucoseUnit, startMgdl: Double): SceneDraft =
        copy(values = values.copy(targetMgdl = steppedTarget(direction, units, startMgdl)))

    /** One step in the user's units, on their grid: 10 mg/dL or 0.5 mmol/L */
    private fun steppedTarget(direction: Int, units: GlucoseUnit, startMgdl: Double): Double {
        val from = values.targetMgdl ?: startMgdl
        return if (units == GlucoseUnit.MMOL) {
            val range = Constants.TT_RANGE_MGDL.start * Constants.MGDL_TO_MMOLL..Constants.TT_RANGE_MGDL.endInclusive * Constants.MGDL_TO_MMOLL
            stepOnGrid(from * Constants.MGDL_TO_MMOLL, direction, MMOL_STEP, range) * Constants.MMOLL_TO_MGDL
        } else stepOnGrid(from, direction, MGDL_STEP, Constants.TT_RANGE_MGDL)
    }

    /** A step of the end keeps it at least [MIN_LEFT_MS] after [now], and within the longest duration of an action */
    fun canStepEnd(direction: Int, now: Long): Boolean = steppedEnd(direction, now) != null
    fun stepEnd(direction: Int, now: Long): SceneDraft = steppedEnd(direction, now)?.let { copy(values = values.copy(endsAt = it)) } ?: this
    private fun steppedEnd(direction: Int, now: Long): Long? {
        val endsAt = values.endsAt ?: return null
        val stepped = endsAt + direction * END_STEP_MS
        return stepped.takeIf { it >= now + MIN_LEFT_MS && it <= now + T.mins(Constants.ACTION_DURATION.endInclusive.toLong()).msecs() }
    }

    fun toggleSmb(): SceneDraft = copy(values = values.copy(smb = !values.smb))

    companion object {

        const val PERCENTAGE_STEP = 5.0
        const val MGDL_STEP = 10.0
        const val MMOL_STEP = 0.5
        val END_STEP_MS = T.mins(15).msecs()
        val MIN_LEFT_MS = T.mins(5).msecs()

        /** Two targets closer than this are the same: less than any unit shows */
        private const val TARGET_SAME_MGDL = 0.5

        /** The card of the running scene */
        fun running(base: SceneValues): SceneDraft = SceneDraft(base, base, ongoing = false)

        /** The card that starts the Ongoing scene: it ends in an hour, at a whole five minutes, until the user moves it */
        fun ongoing(base: SceneValues, now: Long): SceneDraft {
            val fiveMinutes = T.mins(5).msecs()
            val end = (now + T.hours(1).msecs() + fiveMinutes - 1) / fiveMinutes * fiveMinutes
            return SceneDraft(base, base.copy(endsAt = end), ongoing = true)
        }
    }
}

/**
 * [value] moved one [step] up ([direction] 1) or down (-1) to the next value on the grid of [step], kept in [range].
 * A value between two grid points moves to the nearer one in that direction, so 83 goes to 90 and 80, not to 93 and 73.
 */
internal fun stepOnGrid(value: Double, direction: Int, step: Double, range: ClosedFloatingPointRange<Double>): Double {
    val position = value / step
    var next = if (direction > 0) floor(position) + 1 else ceil(position) - 1
    // A value a hair off a grid point (from a unit conversion, or the end of a range) would move only that hair
    if (abs(next * step - value) < step * MIN_MOVE) next += direction
    return (next * step).coerceIn(range)
}

/** The smallest move of a step, as a part of the step */
private const val MIN_MOVE = 0.05
