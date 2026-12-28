package app.aaps.pump.omnipod.common.bledriver.comm.central

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class PacketQueueTest {

    @Test
    fun packetsComeOutInTheOrderTheyWentIn() {
        val queue = PacketQueue()
        queue.add(byteArrayOf(1))
        queue.add(byteArrayOf(2))
        queue.add(byteArrayOf(3))

        assertContentEquals(byteArrayOf(1), queue.poll())
        assertContentEquals(byteArrayOf(2), queue.poll(1.seconds))
        assertContentEquals(byteArrayOf(3), queue.poll())
        assertNull(queue.poll())
    }

    @Test
    fun peekLeavesThePacketInTheQueue() {
        val queue = PacketQueue()
        assertNull(queue.peek())
        queue.add(byteArrayOf(7))

        assertContentEquals(byteArrayOf(7), queue.peek())
        assertContentEquals(byteArrayOf(7), queue.poll())
        assertNull(queue.peek())
    }

    @Test
    fun aWaitWithNoTimeLeftGivesWhatIsThere() {
        val queue = PacketQueue()
        assertNull(queue.poll(Duration.ZERO))
        queue.add(byteArrayOf(4))

        assertContentEquals(byteArrayOf(4), queue.poll(Duration.ZERO))
    }

    @Test
    fun aWaitEndsAfterItsTime() {
        val started = TimeSource.Monotonic.markNow()

        assertNull(PacketQueue().poll(100.milliseconds))
        assertTrue(started.elapsedNow() >= 100.milliseconds)
    }

    @Test
    fun aPacketFromAnotherThreadEndsTheWait() {
        val queue = PacketQueue()
        val job = CoroutineScope(Dispatchers.Default).launch {
            delay(50)
            queue.add(byteArrayOf(9))
        }
        val started = TimeSource.Monotonic.markNow()

        assertContentEquals(byteArrayOf(9), queue.poll(5.seconds))
        assertTrue(started.elapsedNow() < 5.seconds)
        runBlocking { job.join() }
    }

    @Test
    fun noPacketIsLostWhenWaitsEndByTheirTime() {
        val queue = PacketQueue()
        val count = 2000
        val job = CoroutineScope(Dispatchers.Default).launch {
            for (i in 0 until count) {
                queue.add(byteArrayOf(i.toByte(), (i shr 8).toByte()))
                if (i % 50 == 0) delay(1)
            }
        }
        val received = mutableListOf<Int>()
        val started = TimeSource.Monotonic.markNow()
        while (received.size < count && started.elapsedNow() < 30.seconds) {
            queue.poll(1.milliseconds)?.let { received += (it[0].toInt() and 0xFF) or ((it[1].toInt() and 0xFF) shl 8) }
        }
        runBlocking { job.join() }

        assertEquals((0 until count).toList(), received)
    }
}
