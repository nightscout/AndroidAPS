package app.aaps.pump.omnipod.omnipod5.bledriver.comm

import app.aaps.pump.omnipod.common.bledriver.comm.PodBleOperations
import app.aaps.pump.omnipod.common.bledriver.comm.PodEventSink

/**
 * Omnipod 5 BLE manager with support for the O5-only AID setup command batch.
 */
interface O5BleManager : PodBleOperations {

    /**
     * True while the activation wizard runs a step (pairing, prime, cannula insertion). The wizard
     * talks to the pod outside the command queue, so the queue must not use or close the BLE link
     * during this time (see Dash #5219). Only the wizard sets it, and it must clear it in a `finally`.
     */
    var isActivationRunning: Boolean

    /** Pairs a new pod, or connects to the pod already paired, and reports each step to [events]. */
    fun pairNewPod(events: PodEventSink)

    /**
     * Sends the O5-only AID setup command batch (see
     * [app.aaps.pump.omnipod.omnipod5.bledriver.pod.command.aid.O5AidSetupCommands]) over the already-established
     * session. Must be called after [pairNewPod] completes and before any other activation command - see that object's
     * class doc for why. Throws when it fails.
     */
    fun sendAidSetupCommands()
}
