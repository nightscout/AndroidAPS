package app.aaps.pump.omnipod.common.bledriver.comm

import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.StopConnecting
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.ObservableEmitter
import kotlin.reflect.KClass

/**
 * The pod link with Rx around it, for the drivers that still use Rx. Each Observable runs its operation of
 * [PodBleOperations] when it is subscribed, on the subscribing thread, as `Observable.create` did before.
 */
interface OmnipodBleManager : PodBleOperations {

    fun sendCommand(cmd: Command, responseType: KClass<out Response>): Observable<PodEvent> =
        Observable.create { sendCommand(cmd, responseType, it.asPodEventSink()) }

    // used for sync connections
    fun connect(timeoutMs: Long = BleConnection.DEFAULT_CONNECT_TIMEOUT_MS): Observable<PodEvent> =
        observeConnect(ConnectionWaitCondition(timeoutMs = timeoutMs))

    // used for async connections
    fun connect(stop: StopConnecting): Observable<PodEvent> =
        observeConnect(ConnectionWaitCondition(stopConnection = stop))

    fun pairNewPod(): Observable<PodEvent>

    private fun observeConnect(condition: ConnectionWaitCondition): Observable<PodEvent> =
        Observable.create { connect(condition, it.asPodEventSink()) }
}

/** The Rx emitter as a [PodEventSink]. An error after the subscriber has gone is dropped, as `tryOnError` does. */
fun ObservableEmitter<PodEvent>.asPodEventSink(): PodEventSink = object : PodEventSink {
    override fun onNext(event: PodEvent) = this@asPodEventSink.onNext(event)

    override fun onError(error: Throwable) {
        this@asPodEventSink.tryOnError(error)
    }

    override fun onComplete() = this@asPodEventSink.onComplete()
}
