package app.aaps.pump.omnipod.omnipod5

import app.aaps.pump.omnipod.common.bledriver.comm.PodEventSink
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import io.reactivex.rxjava3.core.Observable
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.OngoingStubbing

/*
 * The tests write what the pod link reports as an Rx `Observable`, as they did when the BLE manager returned one. The
 * manager now reports to a [PodEventSink], its last argument. These helpers play the `Observable` into that sink when
 * the stubbed call runs, on the calling thread, as the `blockingAwait()` of the driver did before.
 */

/** Plays these events into [sink]: each event, then the error or the end. */
fun Observable<PodEvent>.playInto(sink: PodEventSink) {
    subscribe(sink::onNext, sink::onError, sink::onComplete)
}

/** Each call of the stubbed pod link operation reports [events]. */
infix fun OngoingStubbing<Unit>.thenPlay(events: Observable<PodEvent>): OngoingStubbing<Unit> =
    thenAnswer { events.playInto(it.getArgument(it.arguments.lastIndex)) }

/** Each call of the stubbed pod link operation reports what [answer] gives for that call. */
infix fun OngoingStubbing<Unit>.thenPlay(answer: (InvocationOnMock) -> Observable<PodEvent>): OngoingStubbing<Unit> =
    thenAnswer { answer(it).playInto(it.getArgument(it.arguments.lastIndex)) }
