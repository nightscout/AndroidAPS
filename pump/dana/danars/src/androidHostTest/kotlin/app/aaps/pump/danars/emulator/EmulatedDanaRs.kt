package app.aaps.pump.danars.emulator

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.pump.danars.awaitUntil
import app.aaps.pump.danars.encryption.EncryptionType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * The emulated Dana RS for a test of `BLEComm`: the pump, bonded, on an emulated Bluetooth central, with no waits of its
 * own. `BLEComm` runs its link in [scope], as in the app scope, on threads of [dispatcher]. So a test waits for what the
 * link does, see [awaitUntil].
 */
class EmulatedDanaRs(
    aapsLogger: AAPSLogger,
    deviceName: String,
    encryptionType: EncryptionType = EncryptionType.ENCRYPTION_DEFAULT,
    dispatcher: CoroutineDispatcher = Dispatchers.Default
) {

    val pumpSide = DanaRsPumpSide(deviceName = deviceName, encryptionType = encryptionType, aapsLogger = aapsLogger).apply {
        pumpState.bolusDeliveryIntervalMs = 0
        pairingDelayMs = 0
        emulator.historyEventDelayMs = 0
    }
    val central = EmulatedBleCentral(aapsLogger).also { it.add(DanaRsEmulatorPeripheral(pumpSide), bonded = true) }
    val scope = CoroutineScope(SupervisorJob() + dispatcher)

    val pumpState: PumpState get() = pumpSide.pumpState

    fun awaitPendingCallbacks() = pumpSide.awaitPendingCallbacks()

    /** Ends a link that `BLEComm` still runs, and waits for the pump's own threads. */
    fun close() {
        scope.cancel()
        pumpSide.awaitPendingCallbacks()
    }

    companion object {

        /** The address `BLEComm` connects to. */
        const val ADDRESS = DanaRsEmulatorPeripheral.ADDRESS
    }
}
