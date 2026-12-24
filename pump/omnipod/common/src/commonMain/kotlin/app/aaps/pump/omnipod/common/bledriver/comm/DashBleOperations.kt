package app.aaps.pump.omnipod.common.bledriver.comm

/** The operations on the link of an Omnipod Dash: those of every pod, and the pairing of a new pod. */
interface DashBleOperations : PodBleOperations {

    /** Pairs a new pod and reports the steps in [events]. Blocks the thread until the pairing ends. */
    fun pairNewPod(events: PodEventSink)
}
