package app.aaps.plugins.dexcomg7.compose

import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.source.compose.CgmUiState
import app.aaps.plugins.source.compose.CgmWarmupInfo
import app.aaps.plugins.source.compose.CgmWarmupPhase
import app.aaps.plugins.source.compose.toUiState

// Maps the Dexcom ONE+ driver warm-up state onto the vendor-neutral CgmWarmupInfo. The mapping is
// one to one on every phase, so the screens and the notifications see exactly what the driver said.

/** Dexcom ONE+ driver phase as the vendor-neutral phase. */
fun G7WarmupState.Phase.toCgmWarmupPhase(): CgmWarmupPhase = when (this) {
    G7WarmupState.Phase.IDLE         -> CgmWarmupPhase.IDLE
    G7WarmupState.Phase.PAIRING      -> CgmWarmupPhase.PAIRING
    G7WarmupState.Phase.CONNECTING   -> CgmWarmupPhase.CONNECTING
    G7WarmupState.Phase.RECONNECTING -> CgmWarmupPhase.RECONNECTING
    G7WarmupState.Phase.WARMING      -> CgmWarmupPhase.WARMING
    G7WarmupState.Phase.READY        -> CgmWarmupPhase.READY
    G7WarmupState.Phase.FAILED       -> CgmWarmupPhase.FAILED
}

/** Dexcom ONE+ driver state as the three facts the countdown rules read. */
fun G7WarmupState.toCgmWarmupInfo(): CgmWarmupInfo = CgmWarmupInfo(
    phase = phase.toCgmWarmupPhase(),
    remainingMs = remainingMs,
    endsAtEpochMs = endsAtEpochMs,
)

/** Short form for the screens: a Dexcom ONE+ phase straight to what it means for the user. */
fun G7WarmupState.Phase.toUiState(): CgmUiState = toCgmWarmupPhase().toUiState()
