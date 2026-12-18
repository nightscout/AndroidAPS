package app.aaps.pump.omnipod.common.bledriver.comm

import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionState
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import kotlin.reflect.KClass

/**
 * The link to a pod, for code that waits on a thread. An operation runs on the thread that calls it and reports to its
 * [PodEventSink]. [OmnipodBleManager] puts Rx around it for the drivers that use Rx.
 */
interface PodBleOperations {

    fun sendCommand(cmd: Command, responseType: KClass<out Response>, events: PodEventSink)

    fun connect(connectionWaitCond: ConnectionWaitCondition, events: PodEventSink)

    fun getStatus(): ConnectionState

    fun disconnect(closeGatt: Boolean = false)

    /**
     * Closes the link and forgets it, with its session. The next connect makes a new link, as the first connect after
     * a start of the app does. For a driver that stops.
     */
    fun closeLink()

    fun removeBond()
}
