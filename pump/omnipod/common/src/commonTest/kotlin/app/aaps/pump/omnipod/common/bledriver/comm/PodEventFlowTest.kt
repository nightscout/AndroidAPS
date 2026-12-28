package app.aaps.pump.omnipod.common.bledriver.comm

import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PodEventFlowTest {

    private val log = mutableListOf<String>()

    private fun name(event: PodEvent): String = event::class.simpleName.orEmpty()

    @Test
    fun `the events come in their order and the flow ends when the operation completes`() = runBlocking {
        val flow = podEventFlow { sink ->
            sink.onNext(PodEvent.Scanning)
            sink.onNext(PodEvent.Connected)
            sink.onComplete()
        }

        assertEquals(listOf("Scanning", "Connected"), flow.toList().map(::name))
    }

    @Test
    fun `each collection runs the operation again`() = runBlocking {
        var runs = 0
        val flow = podEventFlow { sink ->
            runs++
            sink.onComplete()
        }

        flow.collect()
        flow.collect()

        assertEquals(2, runs)
    }

    @Test
    fun `the pod state gets an event before the operation goes on`() = runBlocking {
        val flow = podEventFlow(onEvent = { log.add("state " + name(it)) }) { sink ->
            sink.onNext(PodEvent.Scanning)
            log.add("operation goes on")
            sink.onNext(PodEvent.Connected)
            sink.onComplete()
        }

        flow.collect()

        assertEquals(listOf("state Scanning", "operation goes on", "state Connected"), log)
    }

    @Test
    fun `an error of the operation ends the flow after the events before it`() = runBlocking {
        val error = IllegalStateException("no answer")
        val flow = podEventFlow { sink ->
            sink.onNext(PodEvent.Scanning)
            sink.onError(error)
        }
        val seen = mutableListOf<String>()

        val thrown = assertFailsWith<IllegalStateException> { flow.collect { seen.add(name(it)) } }

        assertEquals("no answer", thrown.message)
        assertEquals(listOf("Scanning"), seen)
    }

    @Test
    fun `an exception thrown by the operation ends the flow with it`() = runBlocking {
        val flow = podEventFlow { throw IllegalStateException("busy") }

        val thrown = assertFailsWith<IllegalStateException> { flow.collect() }

        assertEquals("busy", thrown.message)
    }

    @Test
    fun `a failure of the pod state ends the flow with that error and the operation runs to its end without it`() = runBlocking {
        val error = IllegalArgumentException("bad response")
        var operationEnded = false
        val flow = podEventFlow(
            onEvent = {
                log.add("state " + name(it))
                if (it === PodEvent.Scanning) throw error
            }
        ) { sink ->
            sink.onNext(PodEvent.Scanning)
            sink.onNext(PodEvent.Connected)
            sink.onComplete()
            operationEnded = true
        }

        val thrown = assertFailsWith<IllegalArgumentException> { flow.collect() }

        assertEquals("bad response", thrown.message)
        assertEquals(listOf("state Scanning"), log)
        assertEquals(true, operationEnded)
    }

    @Test
    fun `nothing the operation reports after its end reaches the pod state`() = runBlocking {
        val flow = podEventFlow(onEvent = { log.add("state " + name(it)) }) { sink ->
            sink.onComplete()
            sink.onNext(PodEvent.Connected)
        }

        assertEquals(emptyList(), flow.toList())
        assertEquals(emptyList<String>(), log)
    }
}
