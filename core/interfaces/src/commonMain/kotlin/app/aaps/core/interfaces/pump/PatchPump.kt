package app.aaps.core.interfaces.pump

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * A pump driver whose user changes a patch or a pod: the old one is removed and a new one is put on. Equil is one too:
 * its pump is kept, and its reservoir, and sometimes its base plate and cannula, are changed.
 *
 * The pump type says the same with [app.aaps.core.data.pump.defs.PumpDescription.isPatchPump]. The type stays
 * the fact for labels, automation and setup, because a client and the virtual pump have it with no driver behind it.
 * This interface says that the driver can open its own change. `PatchPumpInterfaceTest` keeps the two in step.
 */
interface PatchPump {

    /**
     * The user asked for a patch change outside the pump's screen, as on the patch status light, and has passed the
     * Bolus protection there. The pump's screen opens next and starts the change: it removes the old patch or pod when
     * there is one, and goes on to the new one. It does not ask for the protection again.
     */
    fun requestPatchChange()
}

/**
 * The request of [PatchPump.requestPatchChange] until the pump's screen takes it. A driver keeps one and gives it to its
 * screen, so a request that comes while the screen is closed starts the change when the screen opens.
 */
class PendingPatchChange {

    private val pending = MutableStateFlow(false)

    fun request() {
        pending.value = true
    }

    /** Waits for a request and takes it: one request starts one change, also when two screens wait. */
    suspend fun take() {
        pending.first { it && pending.compareAndSet(expect = true, update = false) }
    }
}
