package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.source.CgmWarmupStatus
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.driver.warmup.G7WarmupClock

/**
 * Pure mapping of the native [G7WarmupState] onto the generic [CgmWarmupStatus] consumed by the
 * warm-up ring.
 *
 * Active phases (WARMING / CONNECTING / RECONNECTING / PAIRING) → an active status carrying the
 * countdown/message; terminal or idle phases (READY / IDLE / FAILED) → `null` (nothing to show).
 *
 * The driver also says WARMING when the sensor sends no usable value for another reason (noise, a
 * temporary sensor issue, a calibration request). That is not a warm-up ([G7CalibrationState.inWarmup]),
 * so it also maps to `null`: the overview showed "Warm-up: Waiting" for a sensor with a problem. The
 * status screen of the plugin and the "Sensor issue" alert tell the user about the problem. A
 * WARMING line that names no sensor state stays a warm-up, as on the status screen.
 *
 * Extracted from [DexcomG7Plugin] so it is unit-testable without the DI graph.
 */
internal object DexcomG7WarmupMapper {

    fun toCgmWarmupStatus(state: G7WarmupState): CgmWarmupStatus? {
        val mappedPhase = when (state.phase) {
            G7WarmupState.Phase.WARMING      ->
                if (G7CalibrationState.of(state)?.inWarmup() == false) return null
                else CgmWarmupStatus.Phase.WARMING
            G7WarmupState.Phase.CONNECTING   -> CgmWarmupStatus.Phase.CONNECTING
            G7WarmupState.Phase.RECONNECTING -> CgmWarmupStatus.Phase.RECONNECTING
            G7WarmupState.Phase.PAIRING      -> CgmWarmupStatus.Phase.PAIRING
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.FAILED       -> return null
        }
        return CgmWarmupStatus(
            active = true,
            phase = mappedPhase,
            remainingMs = state.remainingMs,
            endsAtEpochMs = state.endsAtEpochMs,
            // Nominal ONE+/G7 warm-up length (~30 min) so the warm-up ring fills. Supplied while
            // warming, and also when a connection phase still carries the sticky warm-up deadline
            // (a duty-cycle reconnect during warm-up must not blank the ring). Phases without any
            // deadline have no countdown total → indeterminate ring.
            totalMs = if (mappedPhase == CgmWarmupStatus.Phase.WARMING || state.endsAtEpochMs != null) {
                G7WarmupClock.DEFAULT_WARMUP_MS
            } else {
                null
            },
        )
    }
}
