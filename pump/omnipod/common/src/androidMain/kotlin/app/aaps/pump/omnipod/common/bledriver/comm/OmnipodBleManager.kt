package app.aaps.pump.omnipod.common.bledriver.comm

import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionState
import app.aaps.pump.omnipod.common.bledriver.comm.session.StopConnecting
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import io.reactivex.rxjava3.core.Observable
import kotlin.reflect.KClass

interface OmnipodBleManager {

    fun sendCommand(cmd: Command, responseType: KClass<out Response>): Observable<PodEvent>

    fun getStatus(): ConnectionState

    // used for sync connections
    fun connect(timeoutMs: Long = BleConnection.DEFAULT_CONNECT_TIMEOUT_MS): Observable<PodEvent>

    // used for async connections
    fun connect(stop: StopConnecting): Observable<PodEvent>

    fun pairNewPod(): Observable<PodEvent>

    fun disconnect(closeGatt: Boolean = false)

    /**
     * Closes the link and forgets it, with its session. The next connect makes a new link, as the first connect after
     * a start of the app does. For a driver that stops.
     */
    fun closeLink()
    fun removeBond()
}
