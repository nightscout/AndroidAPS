package app.aaps.pump.omnipod.omnipod5

import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * A bolus clock that a test can change after the plugin is built: by default the real clock, and a test that runs a
 * bolus sets [timeSource] and [onSleep] so the waits move a test clock instead of the thread.
 */
class TestO5BolusClock : O5BolusClock {

    var timeSource: TimeSource = TimeSource.Monotonic
    var onSleep: (Long) -> Unit = { Thread.sleep(it) }

    override fun markNow(): TimeMark = timeSource.markNow()

    override fun sleep(ms: Long) = onSleep(ms)
}
