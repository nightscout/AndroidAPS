package app.aaps.plugins.dexcomg7

/**
 * State of the sensor, for its alerts ([DexcomOnePlusAlertRaiser]). Times are wall-clock epoch ms.
 *
 * Each timestamp also names the episode: the same state with the same timestamp is the same
 * episode, and its alert is raised only once for it.
 */
internal sealed interface CgmSensorAlertState {

    /** Nothing to report. */
    data object Ok : CgmSensorAlertState

    /** The first usable reading after a warm-up arrived at [atEpochMs]. */
    data class WarmupDone(val atEpochMs: Long) : CgmSensorAlertState

    /** The usable time of the sensor ends at [endsAtEpochMs], including any grace period. */
    data class Expiring(val endsAtEpochMs: Long) : CgmSensorAlertState

    /**
     * The usable time of the sensor ended at [atEpochMs], including any grace period.
     *
     * [atEpochMs] must stay the same for the whole episode: the end of the usable time when the
     * source knows it, also when the sensor reports its end by itself and after an app restart.
     * Never the moment a message happened to be seen, because each new value is a new episode and
     * sounds the alarm again.
     */
    data class Expired(val atEpochMs: Long) : CgmSensorAlertState

    /** The sensor cannot be used. No free text, so the user always sees a translated message. */
    data class Failed(val reason: CgmSensorFailure) : CgmSensorAlertState

    /**
     * There has been no link to the sensor, or no reading from it, since [sinceEpochMs]. It raises
     * no alert: the missed-readings alarm of AAPS is the one for it.
     */
    data class SignalLost(val sinceEpochMs: Long) : CgmSensorAlertState

    /**
     * The sensor is linked and sends, but without a usable glucose value (for example too much
     * noise), since [sinceEpochMs]. It has not failed and has not ended.
     */
    data class SensorIssue(val sinceEpochMs: Long) : CgmSensorAlertState
}

/** Why a sensor cannot be used, see [CgmSensorAlertState.Failed]. */
internal enum class CgmSensorFailure {

    /** The sensor itself reports a fault. */
    SENSOR_ERROR,

    /** The sensor stopped before the end of its life. */
    ENDED_EARLY,

    /** Any other final failure, for example the sensor cannot be paired. */
    OTHER
}

/**
 * The most important state of the sensor. One state at a time, in this order:
 * [CgmSensorAlertState.Failed] > [CgmSensorAlertState.Expired] > [CgmSensorAlertState.SignalLost] >
 * [CgmSensorAlertState.SensorIssue] > [CgmSensorAlertState.Expiring] > [CgmSensorAlertState.WarmupDone] >
 * [CgmSensorAlertState.Ok]. A pre-soak sensor is not part of it: it has an alert of its own.
 *
 * Pure: no clock of its own, no platform code.
 */
internal object CgmSensorAlertRules {

    /** No reading for this long, while a reading is expected, is a lost signal. */
    const val SILENCE_MS: Long = 5L * 60L * 1000L

    /**
     * Everything the order needs. Times are wall-clock epoch ms.
     *
     * @param stopped the source is stopped: no state at all.
     * @param sensorStored a sensor is set up in the main slot. Without one there is
     *   nothing to report.
     * @param failure the sensor cannot be used, null when it can.
     * @param endedBySensor the sensor itself says its session has ended. It is [CgmSensorAlertState.Expired]
     *   when the usable time is over, else [CgmSensorFailure.ENDED_EARLY].
     * @param expiresAtMs end of the usable time including any grace period, null when not known.
     * @param linkLostSinceMs the link is down since then, null while it is up.
     * @param lastReadingAtMs the last usable reading, null when none yet.
     * @param readingExpected false while no reading comes on purpose (warm-up, pairing), so silence
     *   is not a lost signal then.
     * @param issueSinceMs the sensor sends without a usable value since then, null when it does not.
     * @param warmupDoneAtMs the first usable reading after a warm-up, null when none or too old.
     * @param expiringLeadMs how long before the end [CgmSensorAlertState.Expiring] begins.
     */
    data class Input(
        val stopped: Boolean,
        val sensorStored: Boolean,
        val failure: CgmSensorFailure?,
        val endedBySensor: Boolean,
        val expiresAtMs: Long?,
        val linkLostSinceMs: Long?,
        val lastReadingAtMs: Long?,
        val readingExpected: Boolean,
        val issueSinceMs: Long?,
        val warmupDoneAtMs: Long?,
        val expiringLeadMs: Long,
        val nowMs: Long,
    )

    fun map(input: Input): CgmSensorAlertState {
        if (input.stopped || !input.sensorStored) return CgmSensorAlertState.Ok
        val now = input.nowMs
        val expiresAt = input.expiresAtMs
        // The end, once it has come. Null before it, or when the end is not known.
        val endedAt = expiresAt?.takeIf { now >= it }
        input.failure?.let { return CgmSensorAlertState.Failed(it) }
        if (input.endedBySensor) {
            return if (endedAt != null) CgmSensorAlertState.Expired(endedAt)
            else CgmSensorAlertState.Failed(CgmSensorFailure.ENDED_EARLY)
        }
        if (endedAt != null) return CgmSensorAlertState.Expired(endedAt)
        input.linkLostSinceMs?.let { return CgmSensorAlertState.SignalLost(it) }
        val last = input.lastReadingAtMs
        if (last != null && input.readingExpected && now - last >= SILENCE_MS) return CgmSensorAlertState.SignalLost(last)
        input.issueSinceMs?.let { return CgmSensorAlertState.SensorIssue(it) }
        if (expiresAt != null && expiresAt - now <= input.expiringLeadMs) return CgmSensorAlertState.Expiring(expiresAt)
        input.warmupDoneAtMs?.let { return CgmSensorAlertState.WarmupDone(it) }
        return CgmSensorAlertState.Ok
    }
}
