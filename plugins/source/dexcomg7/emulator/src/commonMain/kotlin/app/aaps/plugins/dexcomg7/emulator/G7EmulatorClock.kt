package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.concurrent.sleepBlocking
import kotlin.time.Clock

/**
 * The clocks of the phone. The emulated sensors have no clock of their own: their time is the phone's time, and they
 * never give readings faster than a real sensor.
 *
 * A parameter, because the Android clocks do nothing in a unit test.
 *
 * @param nowMs milliseconds since the epoch
 * @param elapsedMs the clock the driver reads for the age of an advertisement (`G7ScanResult.seenElapsedMs`). On
 *   Android that is `SystemClock.elapsedRealtime()`.
 * @param sleep blocks the thread for some milliseconds
 */
class G7EmulatorClock(
    val elapsedMs: () -> Long,
    val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    val sleep: (Long) -> Unit = ::sleepBlocking,
)
