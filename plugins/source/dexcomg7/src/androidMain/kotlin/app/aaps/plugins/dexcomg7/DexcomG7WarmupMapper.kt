package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.source.CgmWarmupStatus
import app.aaps.plugins.dexcomg7.compose.DexcomG7WarmupCountdown
import app.aaps.plugins.dexcomg7.driver.G7WarmupState

/**
 * Pure mapping of the native [G7WarmupState] onto the generic [CgmWarmupStatus] consumed by the
 * warm-up ring and the ongoing notification.
 *
 * Active phases (WARMING / CONNECTING / RECONNECTING / PAIRING) → an active status carrying the
 * countdown/message; terminal or idle phases (READY / IDLE / FAILED) → `null` (nothing to show).
 *
 * Extracted from [DexcomG7Plugin] so it is unit-testable without the DI graph.
 */
internal object DexcomG7WarmupMapper {

    fun toCgmWarmupStatus(state: G7WarmupState): CgmWarmupStatus? {
        val mappedPhase = when (state.phase) {
            G7WarmupState.Phase.WARMING      -> CgmWarmupStatus.Phase.WARMING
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
                DexcomG7WarmupCountdown.LOCAL_FALLBACK_DURATION_MS
            } else {
                null
            },
        )
    }
}
