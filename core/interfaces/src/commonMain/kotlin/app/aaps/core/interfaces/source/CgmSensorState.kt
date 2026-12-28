package app.aaps.core.interfaces.source

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/**
 * What a [BgSource] tells about its sensors, for every screen that shows it: the warm-up or the problem of the sensor
 * in use, and a second sensor next to it. Null for each part there is nothing to tell about.
 *
 * It is one value, so its parts are always from the same moment. It holds points in time, never a time left or an age:
 * those change every minute, and a screen works them out from its own clock.
 *
 * The master sends it to its clients as JSON, so the names of the fields, the phases and the switch offers are part of
 * that message. A client that cannot read the message shows no sensor state.
 */
@Serializable
data class CgmSensorState(
    val warmup: CgmWarmup? = null,
    /**
     * Since when the sensor in use is linked but gives no usable glucose value (for example too much noise). It has not
     * failed and has not ended, and it often passes by itself. The UI shows it at once, so the user sees why no glucose
     * comes. An alert of the source may come later.
     */
    val problemSinceMs: Long? = null,
    val secondSensor: CgmSecondSensor? = null,
) {

    companion object {

        /** For a source that has nothing to tell about its sensors. */
        val NONE: StateFlow<CgmSensorState> = MutableStateFlow(CgmSensorState()).asStateFlow()
    }
}

/**
 * The sensor in use is in its warm-up and gives no glucose yet.
 *
 * @param endsAtMs when it ends, or null when the sensor has not said it.
 * @param totalMs its whole length, or null when it is not known. It lets the UI draw a bar.
 * @param saidBySensor true when the sensor itself said in its last message that it warms up. It then lasts until the
 *   sensor says that it is over, also past [endsAtMs]. False when the source only remembers the end, for example while
 *   it connects again. It is then over at [endsAtMs].
 */
@Serializable
data class CgmWarmup(
    val endsAtMs: Long?,
    val totalMs: Long?,
    val saidBySensor: Boolean,
) {

    fun isOver(nowMs: Long): Boolean = !saidBySensor && (endsAtMs == null || endsAtMs <= nowMs)
}

/**
 * A second sensor next to the one in use (a pre-soak). Its readings do not go to the loop.
 *
 * @param startedAtMs when it was put on, or null when the source does not know it.
 * @param readyAtMs when the time is over that the source lets it settle, or null when the source has no such time. The
 *   source owns that rule, so the UI has no copy of it. It is not enough alone: [phase] says when the sensor can be used.
 * @param readings how many valid values it has sent, or null when the source does not count them. For the user it is the
 *   sign that the sensor really works.
 * @param lastValueMgdl its last valid value, taken at [lastValueAtMs].
 * @param switchedByUser true when the user takes it into use (see [CgmSecondSensorSwitch]). False when the source does it
 *   by itself, for example when the sensor in use ends: then there is no button.
 * @param switchOffer how the user can switch to it right now, or null when a switch would be refused now. The source works
 *   it out by its own rules, so no screen and no client has a copy of them.
 */
@Serializable
data class CgmSecondSensor(
    val phase: Phase,
    val startedAtMs: Long? = null,
    val readyAtMs: Long? = null,
    val readings: Int? = null,
    val lastValueMgdl: Double? = null,
    val lastValueAtMs: Long? = null,
    val switchedByUser: Boolean,
    val switchOffer: SwitchOffer? = null,
) {

    /** The kinds of a switch by the user. Each has its own text to confirm, see [CgmSecondSensorSwitch.previewSwitch]. */
    @Serializable
    enum class SwitchOffer {

        /** The sensor is ready. */
        NORMAL,

        /** The sensor gives glucose, but it has not settled yet. The user is warned. */
        EARLY,

        /**
         * The sensor in use has failed or ended, so it gives the loop nothing. This one can take over at once, also while
         * it warms up or has few readings. The user is warned.
         */
        SENSOR_OUT
    }

    @Serializable
    enum class Phase {

        /** It warms up, or the phone has not reached it yet: no glucose. */
        WARMUP,

        /** It gives glucose, but not long enough or not enough yet to be used. */
        SETTLING,

        /** It can be used: the user may switch to it, or the source takes it into use when it is needed. */
        READY
    }
}
