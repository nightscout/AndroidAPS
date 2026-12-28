package app.aaps.pump.omnipod.common.bledriver.comm

import app.aaps.pump.omnipod.common.bledriver.event.PodEvent

/**
 * Where an operation on the pod link reports what happens: the events in order, then one end, an error or the
 * completion. All of it on the thread that runs the operation.
 */
interface PodEventSink {

    fun onNext(event: PodEvent)

    /** Ends the operation with [error]. When nobody waits for the result any more, the error is dropped. */
    fun onError(error: Throwable)

    fun onComplete()
}
