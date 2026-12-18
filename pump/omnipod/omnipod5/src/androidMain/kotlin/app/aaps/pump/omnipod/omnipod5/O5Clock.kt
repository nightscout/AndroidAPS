package app.aaps.pump.omnipod.omnipod5

import app.aaps.core.interfaces.concurrent.sleepBlocking
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * The clock of the driver for its waits: the waits of a running bolus (when the bolus command was sent, and the
 * time between two looks at the progress), and the waits for the priming and the cannula of an activation.
 *
 * The driver gets it from outside, so a test can run a bolus or an activation of many seconds without waiting for
 * it, and the driver keeps no test code (acceptance D3).
 */
interface O5Clock {

    fun markNow(): TimeMark

    /** Waits on the calling thread. */
    fun sleep(ms: Long)
}

/** The real clock of the phone. */
@ContributesBinding(AppScope::class, binding = binding<O5Clock>())
class SystemO5Clock @Inject constructor() : O5Clock {

    override fun markNow(): TimeMark = TimeSource.Monotonic.markNow()

    override fun sleep(ms: Long) = sleepBlocking(ms)
}
