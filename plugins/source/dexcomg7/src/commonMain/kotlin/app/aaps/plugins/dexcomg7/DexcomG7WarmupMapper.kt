package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.source.CgmWarmup
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.driver.warmup.G7WarmupClock

/**
 * Pure mapping of the native [G7WarmupState] onto the generic [CgmWarmup] that the overview shows.
 *
 * WARMING is what the sensor says itself. The phases of the phone (CONNECTING / RECONNECTING / PAIRING) are a warm-up
 * only when they still carry its end from an earlier message: the sensor talks every few minutes, and between two
 * messages the row must stay. Without an end they are a plain radio reconnect. The other phases (READY / IDLE / FAILED)
 * → `null` (nothing to show).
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

    fun toCgmWarmup(state: G7WarmupState): CgmWarmup? = when (state.phase) {
        G7WarmupState.Phase.WARMING ->
            if (G7CalibrationState.of(state)?.inWarmup() == false) null
            else CgmWarmup(endsAtMs = state.endsAtEpochMs, totalMs = G7WarmupClock.DEFAULT_WARMUP_MS, saidBySensor = true)

        G7WarmupState.Phase.CONNECTING,
        G7WarmupState.Phase.RECONNECTING,
        G7WarmupState.Phase.PAIRING ->
            state.endsAtEpochMs?.let { CgmWarmup(endsAtMs = it, totalMs = G7WarmupClock.DEFAULT_WARMUP_MS, saidBySensor = false) }

        G7WarmupState.Phase.READY,
        G7WarmupState.Phase.IDLE,
        G7WarmupState.Phase.FAILED  -> null
    }
}
