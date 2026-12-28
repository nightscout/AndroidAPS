package app.aaps.plugins.dexcomg7.driver.parse

import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.warmup.G7WarmupClock
import kotlin.time.Clock

/**
 * Calibration / sensor state byte from EGV packets.
 *
 * Provenance: xDrip `CalibrationState` at pin `1e86d9a2a52577ed2c30fbf7b69d75fd56e6918f` (GPL-3.0).
 * The list is the whole xDrip list, with xDrip's names. Loop's `G7SensorKit` (`AlgorithmState` on
 * its branch `next-dev`, which has three more states than `main`: 27, 28 and 29) names the same
 * numbers in its own words, and the comments below quote it where it says more.
 * Both lists are readings of the protocol by others, not names from the maker of the sensor.
 *
 * Until now only 14 of these were known here, and the rest became [Other]. [Other] is shown as a
 * sensor that sends no value yet, so a failed sensor (xDrip "Sensor Failed 7" and "8" in the field
 * report on AAPS PR 5431) looked like a sensor that warms up, with no message at all.
 */
enum class G7CalibrationState(val value: Int) {
    Unknown(0x00),
    Stopped(0x01),
    WarmingUp(0x02),
    ExcessNoise(0x03),
    NeedsFirstCalibration(0x04),
    NeedsSecondCalibration(0x05),
    Ok(0x06),
    NeedsCalibration(0x07),

    /** Loop: calibrationError1. */
    CalibrationConfused1(0x08),

    /** Loop: calibrationError2. */
    CalibrationConfused2(0x09),

    /** Loop: calibrationLinearityFitFailure. xDrip counts it as "needs calibration". */
    NeedsDifferentCalibration(0x0a),

    /** Loop: sensorFailedDuetoCountsAberration. */
    SensorFailed(0x0b),

    /** Loop: sensorFailedDuetoResidualAberration. */
    SensorFailed2(0x0c),

    /** Loop: outOfCalibrationDueToOutlier. */
    UnusualCalibration(0x0d),

    /** Loop: outlierCalibrationRequest. */
    InsufficientCalibration(0x0e),
    Ended(0x0f),

    /** Loop: sessionFailedDueToUnrecoverableError. */
    SensorFailed3(0x10),

    /** Loop: sessionFailedDueToTransmitterError, a failure there. xDrip does not count it as one. */
    TransmitterProblem(0x11),

    /** Loop: temporarySensorIssue. Not a failure: the sensor can come back. */
    Errors(0x12),

    /** Loop: sensorFailedDueToProgressiveSensorDecline. */
    SensorFailed4(0x13),

    /** Loop: sensorFailedDueToHighCountsAberration. */
    SensorFailed5(0x14),

    /** Loop: sensorFailedDueToLowCountsAberration. */
    SensorFailed6(0x15),

    /** Loop: sensorFailedDueToRestart. */
    SensorFailedStart(0x16),
    SensorFailedStart2(0x17),
    SensorExpired(0x18),

    /** Loop: sensorFailed. */
    SensorFailed7(0x19),

    /** Loop: sessionEnded. */
    SensorStopped2(0x1a),

    /** Loop: transmitterFailed. The Dexcom app says "Transmitter Failed" for this one only. */
    SensorFailed8(0x1b),

    /** Loop: sivFailed. */
    SensorFailed9(0x1c),

    /** Loop: sessionFailedOutOfRange. */
    SensorFailed10(0x1d),
    SensorFailed11(0x1e),
    SensorStarted(0xC1),
    SensorStopped(0xC2),
    CalibrationSent(0xC3),
    Other(-1),
    ;

    fun usableGlucose(): Boolean = this == Ok || this == NeedsCalibration

    fun warmingUp(): Boolean = this == WarmingUp

    /**
     * The sensor is in its warm-up: it says so, or it was just started. The driver gives the phase
     * WARMING also to other states with no usable value (noise, a temporary problem, a calibration
     * request), so this tells the real warm-up from those.
     */
    fun inWarmup(): Boolean = this == WarmingUp || this == SensorStarted

    /**
     * The sensor says it has failed. The same set as xDrip's `failed`: `SensorFailed11` and
     * `SensorFailedStart2` are not in it there, so they are not here either (see [reportsProblem]).
     */
    fun sensorFailed(): Boolean = this in SENSOR_FAILED

    /** The session of the sensor is over without a failure: stopped, expired or ended. */
    fun sessionOver(): Boolean = this == Ended || this == SensorExpired || this == SensorStopped || this == SensorStopped2

    /**
     * The driver stops asking this sensor: it has failed, or its session is over.
     *
     * Kept to what xDrip also takes as final. A state that is wrongly taken as final makes the
     * driver give up on a sensor that could come back, and that costs more than asking a dead
     * sensor a few more times.
     */
    fun failed(): Boolean = sensorFailed() || sessionOver()

    /**
     * The sensor sends, but no usable value, and it is not a warm-up and not final: noise, a
     * calibration it wants or did not take, a problem it calls temporary, or a state this list
     * does not know. The driver keeps asking, and the user is told the state.
     */
    fun reportsProblem(): Boolean = this in PROBLEM

    companion object {
        fun parse(raw: Int): G7CalibrationState {
            val v = raw and 0xff
            return entries.firstOrNull { it.value == v } ?: Other
        }

        /**
         * The sensor state a driver line stands for, or null when it stands for none.
         *
         * While the link is up the line names the state. Between two radio windows the line is
         * about the link, and the driver keeps the last state byte the sensor sent.
         */
        fun of(state: G7WarmupState): G7CalibrationState? =
            state.message?.let { name -> entries.firstOrNull { it.name == name } }
                ?: state.sensorStateCode?.let { parse(it) }

        private val SENSOR_FAILED = setOf(
            SensorFailed, SensorFailed2, SensorFailed3, SensorFailed4, SensorFailed5, SensorFailed6,
            SensorFailed7, SensorFailed8, SensorFailed9, SensorFailed10, SensorFailedStart,
        )

        private val PROBLEM = setOf(
            Unknown, ExcessNoise, NeedsFirstCalibration, NeedsSecondCalibration,
            CalibrationConfused1, CalibrationConfused2, NeedsDifferentCalibration, UnusualCalibration,
            InsufficientCalibration, TransmitterProblem, Errors, SensorFailedStart2, SensorFailed11, Other,
        )
    }
}

object G7CalibrationMapper {

    /**
     * Maps calibration byte + optional session age (seconds from EGV2) into [G7WarmupState].
     * When warming up without a session age, uses [G7WarmupClock] fallback of [warmupMs] from [nowMs].
     * A session age past [warmupMs] gives no time left, not a new countdown.
     *
     * @param warmupMs warm-up length of this sensor: about 1 hour for a G7 15-day, read from its 0x52
     *   answer. The 30 min default fits a 10-day G7 and a ONE+.
     * @param stateCode the state byte as the sensor sent it, kept in the result. It is not always
     *   the value of [state]: [G7CalibrationState.Other] stands for every number without a name.
     */
    fun toWarmupState(
        state: G7CalibrationState,
        nowMs: Long = Clock.System.now().toEpochMilliseconds(),
        sessionAgeSeconds: Int? = null,
        warmupMs: Long = G7WarmupClock.DEFAULT_WARMUP_MS,
        stateCode: Int? = null,
    ): G7WarmupState =
        phaseState(state, nowMs, sessionAgeSeconds, warmupMs).copy(sensorStateCode = stateCode)

    private fun phaseState(
        state: G7CalibrationState,
        nowMs: Long,
        sessionAgeSeconds: Int?,
        warmupMs: Long,
    ): G7WarmupState {
        return when {
            state.inWarmup() -> {
                // A sensor can stay in its warm-up a little past the length it gave. Then no time is
                // left, and the sensor says it is ready in a later round. Before, the countdown started
                // again with the full warm-up, so the overview showed 27 min again near the end.
                if (sessionAgeSeconds != null && sessionAgeSeconds >= 0) {
                    val remaining = (warmupMs - sessionAgeSeconds * 1000L).coerceAtLeast(0L)
                    G7WarmupState(
                        phase = G7WarmupState.Phase.WARMING,
                        remainingMs = remaining,
                        endsAtEpochMs = nowMs + remaining,
                        message = state.name,
                    )
                } else {
                    G7WarmupClock.warmingFromStart(startEpochMs = nowMs, durationMs = warmupMs, nowMs = nowMs, message = state.name)
                }
            }
            state.usableGlucose() || state == G7CalibrationState.Ok ->
                G7WarmupState(phase = G7WarmupState.Phase.READY, remainingMs = 0L, message = state.name)
            state.failed() ->
                G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = state.name)
            else ->
                G7WarmupState(phase = G7WarmupState.Phase.WARMING, message = state.name)
        }
    }
}
