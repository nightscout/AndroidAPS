package app.aaps.implementation.notifications

import app.aaps.implementation.notifications.AlarmVolumeRamp.Companion.STEPS
import kotlin.math.ln
import kotlin.math.pow

/**
 * The rising volume of an AAPS alarm, as plain arithmetic. The sound players of Android and iOS use it.
 *
 * It is separate from the players, so a test can check it without an audio device. The two platforms share it, because
 * an alarm must not become loud at a different rate on one of them.
 *
 * The volume starts at [START_VOLUME] and is full after two minutes. It rises slowly at first and fast at the end, and
 * the time between the steps becomes shorter. So the alarm does not start with a shock, and an alarm that nobody
 * answers becomes hard to miss.
 *
 * Before #5705 the volume started at zero. After one minute it was only at 6 %, so the phone rang and the user could
 * not hear it. The start at a quarter was decided on 2026-12-12.
 */
internal class AlarmVolumeRamp {

    /** 0 after [start], then 1..[STEPS] after each [next]. */
    var level: Int = 0
        private set

    /** Goes back to the start. Returns the volume for the start of the sound. Call [next] after [FIRST_STEP_MS]. */
    fun start(): Float {
        level = 0
        return START_VOLUME
    }

    /** Goes one step up. Returns the volume of that step, in [START_VOLUME]..1f. */
    fun next(): Float {
        level++
        val percentage = 100.0.coerceAtMost(level / STEPS.toDouble() * 100)
        val rise = 1 - (ln(1.0.coerceAtLeast(100.0 - percentage)) / ln(100.0))
        return (START_VOLUME + (1 - START_VOLUME) * rise).toFloat()
    }

    /** True while there are more steps. When it is false, the alarm is at full volume. */
    fun hasMore(): Boolean = level < STEPS

    /**
     * The time before the next step, in milliseconds.
     *
     * It becomes shorter with the square of the level. It has a minimum, so the last steps are not a stutter.
     */
    fun delayMillis(): Long =
        MIN_DELAY_MS.coerceAtLeast(
            BASE_DELAY_MS - ((level - 1).toDouble().pow(DELAY_DECREMENT_EXPONENT) * 1000).toLong()
        )

    companion object {

        /** A quarter of the full volume. The user can hear the alarm immediately, and it is not a shock. */
        const val START_VOLUME = 0.25f

        /** The time that the sound stays at [START_VOLUME], before the first step. */
        const val FIRST_STEP_MS = 3_000L

        private const val STEPS = 40
        private const val BASE_DELAY_MS = 15_000L
        private const val MIN_DELAY_MS = 2_000L
        private const val DELAY_DECREMENT_EXPONENT = 2.0
    }
}
