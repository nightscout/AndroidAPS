package app.aaps.pump.omnipod.omnipod5

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * The clock of a running bolus: when the bolus command was sent, and the waits between two looks at the progress.
 *
 * The driver gets it from outside, so a test can run a bolus of many seconds without waiting for it, and the driver
 * keeps no test code (acceptance D3).
 */
interface O5BolusClock {

    fun markNow(): TimeMark

    /** Waits on the calling thread. */
    fun sleep(ms: Long)
}

/** The real clock of the phone. */
@ContributesBinding(AppScope::class, binding = binding<O5BolusClock>())
class SystemO5BolusClock @Inject constructor() : O5BolusClock {

    override fun markNow(): TimeMark = TimeSource.Monotonic.markNow()

    override fun sleep(ms: Long) = Thread.sleep(ms)
}
