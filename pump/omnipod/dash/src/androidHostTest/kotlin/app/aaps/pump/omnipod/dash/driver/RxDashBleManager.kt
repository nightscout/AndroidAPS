package app.aaps.pump.omnipod.dash.driver

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.PodEventSink
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device.BleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.StopConnecting
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.ObservableEmitter
import kotlin.reflect.KClass

/**
 * [DashBleManager] with the Rx calls that the driver used before its manager moved to flows. Only for the tests of the
 * link, which check what each operation reports with a `TestObserver`. Each `Observable` runs its operation when it is
 * subscribed, on the subscribing thread, as before.
 */
class RxDashBleManager(
    aapsLogger: AAPSLogger,
    podState: OmnipodDashPodStateManager,
    config: Config,
    bleConnectionFactory: BleConnectionFactory,
    bleDeviceManager: BleDeviceManager,
) : DashBleManager(aapsLogger, podState, config, bleConnectionFactory, bleDeviceManager) {

    fun sendCommand(cmd: Command, responseType: KClass<out Response>): Observable<PodEvent> =
        Observable.create { sendCommand(cmd, responseType, it.asPodEventSink()) }

    fun connect(timeoutMs: Long = BleConnection.DEFAULT_CONNECT_TIMEOUT_MS): Observable<PodEvent> =
        observeConnect(ConnectionWaitCondition(timeoutMs = timeoutMs))

    fun connect(stop: StopConnecting): Observable<PodEvent> =
        observeConnect(ConnectionWaitCondition(stopConnection = stop))

    fun pairNewPod(): Observable<PodEvent> = Observable.create { pairNewPod(it.asPodEventSink()) }

    private fun observeConnect(condition: ConnectionWaitCondition): Observable<PodEvent> =
        Observable.create { connect(condition, it.asPodEventSink()) }
}

/** The Rx emitter as a [PodEventSink]. An error after the subscriber has gone is dropped, as `tryOnError` does. */
private fun ObservableEmitter<PodEvent>.asPodEventSink(): PodEventSink = object : PodEventSink {
    override fun onNext(event: PodEvent) = this@asPodEventSink.onNext(event)

    override fun onError(error: Throwable) {
        this@asPodEventSink.tryOnError(error)
    }

    override fun onComplete() = this@asPodEventSink.onComplete()
}
