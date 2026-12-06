package app.aaps.pump.diaconn.emulator

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.pump.ble.BleAdapter
import app.aaps.core.interfaces.pump.ble.BleGatt
import app.aaps.core.interfaces.pump.ble.BleScanner
import app.aaps.core.interfaces.pump.ble.BleTransport
import app.aaps.core.interfaces.pump.ble.BleTransportListener
import app.aaps.core.interfaces.pump.ble.PairingState
import app.aaps.core.interfaces.pump.ble.ScannedDevice
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * The version 1 Bluetooth front of the emulated Diaconn G8: the driver writes its 20-byte requests here and gets the
 * answers and the reports of [pumpSide] as notifications, one packet (20 or 182 bytes) each. The version 2 front is
 * [DiaconnEmulatorPeripheral]; this one goes when the driver has moved to version 2.
 *
 * Threads, as on a real radio: the connect comes up a moment after `connect` returned, on its own thread. Service
 * discovery and notifications answer at once, on the thread that asks. What the pump sends goes out on the sender of
 * [pumpSide].
 */
class DiaconnEmulatorBleTransport(
    val pumpSide: DiaconnPumpSide
) : BleTransport, PumpEmulatorControl by pumpSide {

    constructor(emulator: DiaconnPumpEmulator = DiaconnPumpEmulator(), aapsLogger: AAPSLogger? = null) : this(DiaconnPumpSide(emulator, aapsLogger))

    val emulator: DiaconnPumpEmulator get() = pumpSide.emulator
    val pumpState: DiaconnPumpState get() = pumpSide.pumpState

    @Volatile private var listener: BleTransportListener? = null

    private val pendingThreads = mutableListOf<Thread>()

    // --- BleTransport ---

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

    /** The pump is always bonded. */
    private inner class EmulatorAdapter : BleAdapter {

        override fun enable() {}
        override fun getDeviceName(address: String): String = pumpSide.deviceName
        override fun isDeviceBonded(address: String): Boolean = true
        override fun createBond(address: String): Boolean = true
        override fun removeBond(address: String) {}
    }

    /**
     * As a real scanner: a listener sees only what the pump advertises after it started to listen. The pump advertises
     * again and again while a scan runs. UNVERIFIED: how often a real G8 advertises.
     */
    private inner class EmulatorScanner : BleScanner {

        private val _scannedDevices = MutableSharedFlow<ScannedDevice>(extraBufferCapacity = 10)
        override val scannedDevices: SharedFlow<ScannedDevice> = _scannedDevices

        @Volatile private var advertising: ScheduledFuture<*>? = null

        @Synchronized
        override fun startScan() {
            advertising?.cancel(false)
            val real = speed == EmulatorSpeed.REAL
            advertising = DiaconnPumpEmulator.timer.scheduleWithFixedDelay(
                { _scannedDevices.tryEmit(ScannedDevice(name = pumpSide.deviceName, address = DiaconnPumpSide.ADDRESS)) },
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

        /**
         * The link comes up on another thread, a moment after this returned, as on a real radio. The driver marks itself
         * "connecting, not connected" after this call; a link that came up inside the call was then never seen as up.
         * Out of range: the connect starts and never comes up.
         */
        override fun connect(address: String): Boolean {
            log("connect($address)")
            val number = pumpSide.linkUp(
                send = { packet ->
                    listener?.onCharacteristicChanged(packet)
                    true
                },
                drop = { listener?.onConnectionStateChanged(false) }
            ) ?: return true
            launch {
                @Suppress("SleepInsteadOfDelay")
                Thread.sleep(DiaconnPumpSide.connectMs(speed))
                if (pumpSide.isLink(number)) listener?.onConnectionStateChanged(true)
            }
            return true
        }

        /**
         * No callback, as in the Equil and Dana RS emulators. A real radio calls back; here a callback that came after the
         * driver connected again would close the new link.
         */
        override fun disconnect() {
            pumpSide.linkDown()
        }

        override fun close() {
            pumpSide.linkDown()
        }

        override fun discoverServices() {
            if (pumpSide.linkIsUp) listener?.onServicesDiscovered(true)
        }

        override fun findCharacteristics(): Boolean = pumpSide.linkIsUp

        override fun enableNotifications() {
            if (!pumpSide.linkIsUp) return
            pumpSide.notificationsOn()
            listener?.onDescriptorWritten()
        }

        /** The driver writes without response; a real radio still reports the write as done. */
        override fun writeCharacteristic(data: ByteArray) {
            pumpSide.received(data, written = { listener?.onCharacteristicWritten() })
        }
    }

    private fun launch(block: () -> Unit) {
        val thread = Thread(block, "DiaconnEmulatorLink").apply { isDaemon = true }
        synchronized(pendingThreads) {
            pendingThreads.removeAll { !it.isAlive }
            pendingThreads.add(thread)
        }
        thread.start()
    }

    /** For tests: waits until the link threads and the packets queued so far are done. */
    fun awaitPendingCallbacks(timeoutMs: Long = 5000) {
        synchronized(pendingThreads) { pendingThreads.toList() }.forEach { it.join(timeoutMs) }
        pumpSide.awaitPendingPackets(timeoutMs)
    }

    private fun log(message: String) = pumpSide.log(message)

    private companion object {

        const val REAL_FIRST_ADVERTISEMENT_MS = 200L
        const val REAL_ADVERTISEMENT_MS = 500L
        const val FAST_ADVERTISEMENT_MS = 20L
    }
}
