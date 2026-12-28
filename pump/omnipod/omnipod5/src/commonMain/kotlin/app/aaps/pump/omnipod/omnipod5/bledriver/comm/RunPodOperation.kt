package app.aaps.pump.omnipod.omnipod5.bledriver.comm

import app.aaps.pump.omnipod.common.bledriver.comm.PodEventSink
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent

/**
 * Runs [operation] on this thread to its end, then throws its error. This is what the Rx chains of this driver did:
 * they had no `subscribeOn`, so `blockingAwait()` and `await()` ran the operation on the calling thread.
 *
 * [onEvent] gets each event on the thread of the operation, as `doOnNext` did. When it throws, the later events are
 * dropped and its exception is thrown once the operation has ended. An error after the end is dropped, as
 * `tryOnError` did. No call on the sink throws: the error of [PodEventSink.onError] is thrown after the operation.
 */
internal fun runPodOperation(onEvent: (PodEvent) -> Unit = {}, operation: (PodEventSink) -> Unit) {
    var failure: Throwable? = null
    var ended = false
    val sink = object : PodEventSink {
        override fun onNext(event: PodEvent) {
            if (ended) return
            try {
                onEvent(event)
            } catch (e: Exception) {
                ended = true
                failure = e
            }
        }

        override fun onError(error: Throwable) {
            if (ended) return
            ended = true
            failure = error
        }

        override fun onComplete() {
            ended = true
        }
    }
    try {
        operation(sink)
    } catch (e: Exception) {
        if (!ended) {
            ended = true
            failure = e
        }
    }
    failure?.let { throw it }
}
