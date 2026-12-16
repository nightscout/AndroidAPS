package app.aaps.pump.equil.ble

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/**
 * Delayed work of the link, by kind. It does what an Android `Handler` did for the link before: [post] adds a piece of
 * work, and [remove] cancels each piece of that kind that has not started.
 */
internal interface LinkTimers {

    fun post(kind: Int, delayMs: Long, action: () -> Unit)
    fun remove(kind: Int)
}

/** [LinkTimers] on coroutines. The pieces of work run one at a time, as on the handler thread before. */
internal class CoroutineLinkTimers(aapsLogger: AAPSLogger) : LinkTimers {

    private val lock = AapsLock()
    private val pending = mutableMapOf<Int, MutableList<Job>>()
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default.limitedParallelism(1) +
            CoroutineExceptionHandler { _, e -> aapsLogger.error(LTag.PUMPBTCOMM, "Link timer failed", e) }
    )

    override fun post(kind: Int, delayMs: Long, action: () -> Unit) {
        lock.withLock {
            val job = scope.launch(start = CoroutineStart.LAZY) {
                delay(delayMs)
                // Started: a remove() from now on does not stop it, as a Handler did not stop a message it had sent.
                val self = coroutineContext.job
                lock.withLock { pending[kind]?.remove(self) }
                action()
            }
            pending.getOrPut(kind) { mutableListOf() } += job
            job.start()
        }
    }

    override fun remove(kind: Int) {
        lock.withLock { pending.remove(kind) }?.forEach { it.cancel() }
    }
}
