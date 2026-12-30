package app.aaps.pump.omnipod.omnipod5.bledriver.comm

import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device.BleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection

/**
 * The radio of the Omnipod 5 driver: all that [O5BleManagerImpl] needs from Bluetooth. `O5CentralRadio` gives it on
 * Bluetooth version 2, for a real pod and for the emulated one.
 */
interface O5Radio {

    /** The "is Bluetooth there" check, and the removal of a bond that an older version made. The driver makes no bond. */
    val deviceManager: BleDeviceManager

    /** Scans for one Omnipod 5 pod that is not paired yet, and returns its address. */
    fun scanForNewPod(): String

    /** Scans for the pod that is paired with the controller [controllerId], and returns its address on this phone. */
    fun scanForPairedPod(controllerId: Long): String

    /**
     * A connection to the pod at [podAddress]. [controllerId] is the id for the hello packet during a pairing, when
     * the pod state does not hold it yet; null for a pod that is already paired.
     */
    fun createConnection(podAddress: String, controllerId: Long?): BleConnection
}
