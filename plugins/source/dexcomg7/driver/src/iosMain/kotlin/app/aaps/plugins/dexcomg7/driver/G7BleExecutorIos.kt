package app.aaps.plugins.dexcomg7.driver

import platform.Foundation.NSCondition
import platform.Foundation.NSThread
import kotlin.concurrent.Volatile

internal actual fun g7BleExecutor(): G7BleExecutor = G7IosBleExecutor()

/**
 * One thread with a queue.
 *
 * Not a Kotlin `Worker` and not a coroutine dispatcher: a blocking call on a `Worker` can run the next block of its
 * queue inside the one that waits, and that would put two sessions on one link.
 */
private class G7IosBleExecutor : G7BleExecutor {

    /** Guards [queue] and [stopped], and wakes the thread. */
    private val condition = NSCondition()
    private val queue = ArrayDeque<() -> Unit>()

    @Volatile private var stopped = false

    init {
        NSThread { runBlocks() }.apply {
            name = "G7BleExecutor"
            stackSize = STACK_BYTES
            start()
        }
    }

    override fun execute(block: () -> Unit) = locked {
        check(!stopped) { "The executor is stopped" }
        queue.addLast(block)
        condition.signal()
    }

    /** The block that runs now is not cut short: iOS cannot interrupt a thread. The session's own stop ends it. */
    override fun shutdownNow() = locked {
        stopped = true
        queue.clear()
        condition.signal()
    }

    private fun runBlocks() {
        while (true) (next() ?: return)()
    }

    /** Waits for the next block. Null when the executor was stopped. */
    private fun next(): (() -> Unit)? = locked {
        while (queue.isEmpty() && !stopped) condition.wait()
        queue.removeFirstOrNull()
    }

    private inline fun <T> locked(block: () -> T): T {
        condition.lock()
        try {
            return block()
        } finally {
            condition.unlock()
        }
    }

    private companion object {

        /** As much as a thread has on Android. iOS gives a new thread half of it. */
        const val STACK_BYTES: ULong = 1_048_576u
    }
}
