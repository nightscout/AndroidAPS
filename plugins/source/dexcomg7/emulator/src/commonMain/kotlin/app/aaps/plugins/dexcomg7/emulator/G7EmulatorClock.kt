package app.aaps.plugins.dexcomg7.emulator

import kotlin.time.Clock

/**
 * The clocks of the phone. The emulated sensors have no clock of their own: their time is the phone's time, and they
 * never give readings faster than a real sensor.
 *
 * A parameter, because the Android clocks do nothing in a unit test.
 *
 * @param nowMs milliseconds since the epoch
 * @param elapsedMs a clock that nobody can set, for the times within one link. On Android that is
 *   `SystemClock.elapsedRealtime()`.
 */
class G7EmulatorClock(
    val elapsedMs: () -> Long,
    val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
)
