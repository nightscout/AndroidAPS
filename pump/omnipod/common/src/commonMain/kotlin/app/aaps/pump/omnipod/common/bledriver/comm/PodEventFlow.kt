package app.aaps.pump.omnipod.common.bledriver.comm

import app.aaps.pump.omnipod.common.bledriver.comm.central.runInterruptibly
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive

/**
 * A blocking operation on the pod link, such as [PodBleOperations.sendCommand], as a cold flow. Each collection runs
 * [operation] once, on the thread that collects (use `flowOn` for another one). The flow gives the events of the
 * operation in their order and ends as the operation ends: with its error, or complete.
 *
 * [onEvent] gets each event on the thread of the operation, before the operation goes on and before the flow gives the
 * event, as a `doOnNext` did on an `Observable.create`. When nobody collects the flow any more, the events are dropped
 * and [onEvent] does not get them. When [onEvent] fails, the flow ends with that error, and the operation runs to its
 * end without [onEvent].
 *
 * When the collection is cancelled, the thread of the operation is interrupted where the platform can (on the JVM, as
 * disposing an Rx `subscribeOn` did), so a wait for the pod ends early.
 */
fun podEventFlow(onEvent: (PodEvent) -> Unit = {}, operation: (PodEventSink) -> Unit): Flow<PodEvent> =
    channelFlow {
        val producer = this
        // Only the thread of the operation uses it.
        var ended = false
        val sink = object : PodEventSink {
            override fun onNext(event: PodEvent) {
                if (ended || !producer.isActive) return
                try {
                    onEvent(event)
                } catch (e: Exception) {
                    ended = true
                    producer.close(e)
                    return
                }
                producer.trySend(event)
            }

            override fun onError(error: Throwable) {
                ended = true
                producer.close(error)
            }

            override fun onComplete() {
                ended = true
                producer.close()
            }
        }
        runInterruptibly { operation(sink) }
    }.buffer(Channel.UNLIMITED)
