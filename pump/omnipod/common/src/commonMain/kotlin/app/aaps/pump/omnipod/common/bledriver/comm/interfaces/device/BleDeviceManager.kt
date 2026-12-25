package app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device

import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.scan.PodScanner

/**
 * Abstraction for BLE device access.
 * Implemented by Bluetooth library-specific adapters.
 */
interface BleDeviceManager {

    /**
     * Removes the bond of a pod that is gone. The driver makes no bonds: this is for a bond that an older version made.
     */
    fun removeBond(podAddress: String)

    /**
     * Check if Bluetooth adapter is available.
     */
    fun isBluetoothAvailable(): Boolean

    /**
     * Create a PodScanner for discovering pods.
     */
    fun createPodScanner(): PodScanner
}
