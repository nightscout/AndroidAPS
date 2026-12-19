package app.aaps.pump.omnipod.common.bledriver.comm.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

/**
 * Ends a connect that waits for a pod which may not come near: the driver calls [stop] when it does not want the link
 * any more. A stopped signal stays stopped. It was a `CountDownLatch(1)`.
 */
class StopConnecting {

    private val stopped = MutableStateFlow(false)

    val isStopped: Boolean get() = stopped.value

    fun stop() {
        stopped.value = true
    }

    /** Blocks the thread until [stop] is called or [timeout] has passed. True when stopped. */
    fun await(timeout: Duration): Boolean =
        isStopped || runBlocking { withTimeoutOrNull(timeout) { stopped.first { it } } } != null
}
