package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Counts the Nightscout work that runs now.
 *
 * Work is a websocket event while its listener runs, and the coroutines and database writes that the
 * event starts. On Android the NSClient service keeps the CPU awake while the count is more than zero,
 * and lets it sleep when the count is zero again. Before, the service kept the CPU awake for as long as
 * the websocket was open, which was all the time.
 *
 * Start the count before the work goes to another thread, not in that thread. If the count is zero
 * between the two, the CPU can sleep there and the work waits for the next wake-up.
 *
 * The other platforms count too, but nothing reads the count there.
 */
@SingleIn(AppScope::class)
@Inject
class NsWorkCounter {

    /** Gets a call when work starts and when no work is left. The calls come with a lock held, so return quickly. */
    interface Listener {

        /** Called for each start, also when other work runs already. */
        fun onStart()

        /** Called when the last running work ends. */
        fun onIdle()
    }

    /** One piece of work that runs. */
    inner class Work internal constructor() {

        private var ended = false

        /** Ends this work. A second call does nothing. */
        fun end() = lock.withLock {
            if (!ended) {
                ended = true
                running--
                if (running == 0) listener?.onIdle()
            }
        }
    }

    private val lock = AapsLock()
    private var running = 0
    private var listener: Listener? = null

    /** The number of pieces of work that run now. */
    val count: Int get() = lock.withLock { running }

    /** Starts the count for one piece of work. Call [Work.end] when the work is done. */
    fun start(): Work = lock.withLock {
        running++
        listener?.onStart()
        Work()
    }

    /** Runs [block] on this thread and counts it while it runs. */
    inline fun <T> counted(block: () -> T): T {
        val work = start()
        try {
            return block()
        } finally {
            work.end()
        }
    }

    /**
     * Launches [block] in [scope] and counts it until the coroutine ends.
     *
     * The count starts before the launch. It also ends when a cancel of the scope comes before the coroutine
     * starts. Such a coroutine never runs its block, so a `finally` in the block cannot end the count.
     */
    fun launch(scope: CoroutineScope, start: CoroutineStart = CoroutineStart.DEFAULT, block: suspend CoroutineScope.() -> Unit): Job {
        val work = start()
        return scope.launch(start = start, block = block).also { job -> job.invokeOnCompletion { work.end() } }
    }

    /**
     * Sets the listener, or removes it with null.
     *
     * A new listener gets [Listener.onStart] at once when work runs already.
     */
    fun setListener(listener: Listener?) = lock.withLock {
        this.listener = listener
        if (listener != null && running > 0) listener.onStart()
    }
}
