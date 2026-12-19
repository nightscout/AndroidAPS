package app.aaps.pump.omnipod.common.bledriver.comm

import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What happens when nobody waits for an operation any more. Rx interrupted the thread of the operation when the
 * subscriber went away, so a wait for the pod ended early, and it dropped the events that came after.
 */
class PodEventFlowCancelTest {

    @Test
    fun `a cancelled collection interrupts the operation and drops its later events`() {
        val stateGot = CopyOnWriteArrayList<PodEvent>()
        val operationEnded = CountDownLatch(1)
        var interrupted = false
        val flow = podEventFlow(onEvent = { stateGot.add(it) }) { sink ->
            try {
                sink.onNext(PodEvent.Scanning)
                try {
                    Thread.sleep(10_000)
                } catch (_: InterruptedException) {
                    interrupted = true
                }
                sink.onNext(PodEvent.Connected)
                sink.onComplete()
            } finally {
                operationEnded.countDown()
            }
        }.flowOn(Dispatchers.IO)

        val first = runBlocking { flow.first() }

        assertEquals(PodEvent.Scanning, first)
        assertTrue(operationEnded.await(5, TimeUnit.SECONDS), "the operation did not end")
        assertTrue(interrupted, "the operation was not interrupted")
        assertEquals(listOf<PodEvent>(PodEvent.Scanning), stateGot.toList())
    }
}
