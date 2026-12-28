package app.aaps.pump.omnipod.common.bledriver.comm.central

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * The packets of one characteristic, in the order the pod sent them, for code that waits on a thread. It was a
 * `LinkedBlockingQueue`.
 *
 * A packet leaves the queue only through [poll]. A wait that ends by its time limit takes nothing, so no packet is
 * lost. (A coroutine `Channel` can lose a packet there: a receive that is cancelled after it got the packet drops it.)
 */
class PacketQueue {

    private val lock = AapsLock()
    private val packets = ArrayDeque<ByteArray>()

    /** Counts the adds, so a waiting [poll] looks again after each one. */
    private val added = MutableStateFlow(0L)

    fun add(packet: ByteArray) {
        lock.withLock { packets.addLast(packet) }
        added.update { it + 1 }
    }

    /** The first packet, left in the queue. */
    fun peek(): ByteArray? = lock.withLock { packets.firstOrNull() }

    /** The first packet, or null at once when there is none. */
    fun poll(): ByteArray? = lock.withLock { packets.removeFirstOrNull() }

    /**
     * The first packet, waiting at most [timeout] for one; null when none came. Blocks the thread. On the JVM an
     * interrupted thread ends the wait with an `InterruptedException`, as the `LinkedBlockingQueue` did.
     */
    fun poll(timeout: Duration): ByteArray? {
        val end = TimeSource.Monotonic.markNow() + timeout
        while (true) {
            val seen = added.value
            poll()?.let { return it }
            val left = -end.elapsedNow()
            if (!left.isPositive()) return null
            runBlocking { withTimeoutOrNull(left) { added.first { it != seen } } }
        }
    }
}
