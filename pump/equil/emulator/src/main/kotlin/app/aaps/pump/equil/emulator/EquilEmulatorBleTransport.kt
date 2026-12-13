package app.aaps.pump.equil.emulator

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleAdapter
import app.aaps.core.interfaces.pump.ble.BleGatt
import app.aaps.core.interfaces.pump.ble.BleScanner
import app.aaps.core.interfaces.pump.ble.BleTransportListener
import app.aaps.core.interfaces.pump.ble.PairingState
import app.aaps.core.interfaces.pump.ble.ScannedDevice
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import app.aaps.pump.equil.ble.EquilBleTransport
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * The Bluetooth version 1 radio of the emulated Equil: a [EquilBleTransport] that hands what the driver writes to
 * [pumpSide] and gives the driver what the pump side sends, through the [BleTransportListener] callbacks.
 *
 * The pump itself is [pumpSide]; the version 2 radio is [EquilEmulatorPeripheral]. This one goes when the driver has
 * moved to `BleCentral`.
 */
class EquilEmulatorBleTransport(
    val pumpSide: EquilPumpSide,
    private val aapsLogger: AAPSLogger? = null
) : EquilBleTransport, PumpEmulatorControl by pumpSide {

    private var listener: BleTransportListener? = null

    val emulator: EquilPumpEmulator get() = pumpSide.emulator
    val pumpState: EquilPumpState get() = pumpSide.pumpState

    /** See [EquilPumpSide.awaitPendingCallbacks]. */
    fun awaitPendingCallbacks(timeoutMs: Long = 2000) = pumpSide.awaitPendingCallbacks(timeoutMs)

    override var scanAddress: String? = null
    override var onGattError133: (() -> Unit)? = null
    override var onDescriptorWriteFailed: (() -> Unit)? = null

    override val adapter: BleAdapter = EmulatorAdapter()
    override val scanner: BleScanner = EmulatorScanner()
    override val gatt: BleGatt = EmulatorGatt()

    private val _pairingState = MutableStateFlow(PairingState())
    override val pairingState: StateFlow<PairingState> = _pairingState

    override fun updatePairingState(state: PairingState) {
        _pairingState.value = state
    }

    override fun setListener(listener: BleTransportListener?) {
        this.listener = listener
    }

    private inner class EmulatorAdapter : BleAdapter {

        override fun enable() {}
        override fun getDeviceName(address: String): String = pumpState.serialNumber
        override fun isDeviceBonded(address: String): Boolean = true
        override fun createBond(address: String): Boolean = true
        override fun removeBond(address: String) {}
    }

    /**
     * As the real scanner: a listener sees only what the pump advertises after it started to listen, never an older
     * advertisement. The pump advertises all the time, so while a scan runs it is found again and again, each time with
     * what it holds now. An older advertisement kept for new listeners had the serial of before a discovery scan gave the
     * pump a new one, so the wizard paired with a serial the pump no longer had, and with an old log index.
     */
    private inner class EmulatorScanner : BleScanner {

        private val _scannedDevices = MutableSharedFlow<ScannedDevice>(extraBufferCapacity = 10)
        override val scannedDevices: SharedFlow<ScannedDevice> = _scannedDevices

        @Volatile private var advertising: ScheduledFuture<*>? = null

        @Synchronized
        override fun startScan() {
            // A new serial only for a discovery scan (the pairing), not for a reconnection.
            if (scanAddress.isNullOrEmpty()) pumpSide.newSerialForDiscovery()
            advertising?.cancel(false)
            // Seen on a real pump (2026-11-08): found 0.2 to 1 s after the scan started. UNVERIFIED: how often it advertises.
            val real = speed == EmulatorSpeed.REAL
            advertising = EquilPumpSide.timer.scheduleWithFixedDelay(
                {
                    _scannedDevices.tryEmit(
                        ScannedDevice(name = pumpSide.advertisedName(), address = EquilPumpSide.ADDRESS, scanRecordBytes = pumpSide.scanRecord())
                    )
                },
                if (real) REAL_FIRST_ADVERTISEMENT_MS else FAST_ADVERTISEMENT_MS,
                if (real) REAL_ADVERTISEMENT_MS else FAST_ADVERTISEMENT_MS,
                TimeUnit.MILLISECONDS
            )
        }

        @Synchronized
        override fun stopScan() {
            advertising?.cancel(false)
            advertising = null
        }
    }

    private inner class EmulatorGatt : BleGatt {

        /** The number of the pump side's link this radio holds, or null. */
        @Volatile private var link: Int? = null

        override fun connect(address: String): Boolean {
            aapsLogger?.debug(LTag.PUMPEMULATOR, "EmulatorGatt: connect($address)")
            // Out of range: the connect is started and never comes up, as with a real pump.
            val number = pumpSide.linkUp(
                send = { data -> listener?.onCharacteristicChanged(data) },
                drop = {
                    link = null
                    listener?.onConnectionStateChanged(false)
                }
            ) ?: return true
            link = number
            listener?.onConnectionStateChanged(true)
            return true
        }

        override fun disconnect() = linkDown()

        override fun close() = linkDown()

        private fun linkDown() {
            val number = link ?: return
            link = null
            pumpSide.linkDown(number)
        }

        override fun discoverServices() {
            listener?.onServicesDiscovered(true)
        }

        override fun findCharacteristics(): Boolean = true

        override fun enableNotifications() {
            listener?.onDescriptorWritten()
        }

        /**
         * The write's callback comes a moment later, from another thread, as on Android: it must not come before
         * `EquilBLE.writeData()` has counted the packet, or the driver writes the same packet again.
         */
        @Suppress("SleepInsteadOfDelay")
        override fun writeCharacteristic(data: ByteArray) {
            val number = link
            // Real Android BLE callbacks arrive on binder threads ~10-30ms after the write.
            // EquilBLE.onCharacteristicWritten() then sleeps 20ms (EQUIL_BLE_WRITE_TIME_OUT) before calling writeData().
            pumpSide.launchAsync {
                Thread.sleep(WRITTEN_CALLBACK_MS)
                if (number != null && link == number) listener?.onCharacteristicWritten()
            }
            pumpSide.received(data)
        }

        override fun requestConnectionPriority(priority: Int) {} // no-op
    }

    private companion object {

        /** See EmulatorGatt.writeCharacteristic. */
        const val WRITTEN_CALLBACK_MS = 25L

        /** See EmulatorScanner. */
        const val REAL_FIRST_ADVERTISEMENT_MS = 200L
        const val REAL_ADVERTISEMENT_MS = 500L
        const val FAST_ADVERTISEMENT_MS = 20L
    }
}
