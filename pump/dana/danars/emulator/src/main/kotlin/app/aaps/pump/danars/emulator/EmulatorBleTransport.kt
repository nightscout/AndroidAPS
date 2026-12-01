package app.aaps.pump.danars.emulator

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleAdapter
import app.aaps.core.interfaces.pump.ble.BleBonding
import app.aaps.core.interfaces.pump.ble.BleGatt
import app.aaps.core.interfaces.pump.ble.BleScanner
import app.aaps.core.interfaces.pump.ble.BleTransport
import app.aaps.core.interfaces.pump.ble.BleTransportListener
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.PairingState
import app.aaps.core.interfaces.pump.ble.ScannedDevice
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import app.aaps.pump.danars.encryption.BleEncryption
import app.aaps.pump.danars.encryption.EncryptionType
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.time.Duration.Companion.seconds

/**
 * The version 1 Bluetooth front of the emulated Dana RS (`BleTransport`): the pump itself is [DanaRsPumpSide], which
 * [DanaRsEmulatorPeripheral] (version 2) shares. This class only turns the version 1 calls into the pump side's link
 * and back into the listener's callbacks. It goes when the driver talks version 2.
 *
 * Threading: all operations are synchronous (no BLE delays), which makes tests fast and deterministic.
 */
class EmulatorBleTransport(
    val pumpSide: DanaRsPumpSide,
    /**
     * The bonds of the version 2 central the pump is on, when there is one: a phone has one bond store, which both
     * Bluetooth versions see, and so has the emulator then. Null: this transport keeps its own bond, as before.
     */
    private val bonding: BleBonding? = null
) : BleTransport, PumpEmulatorControl by pumpSide {

    /** A transport with a pump side of its own, as before the version 2 front: see [DanaRsPumpSide] for the arguments. */
    constructor(
        emulator: PumpEmulator = PumpEmulator(),
        deviceName: String = "UHH00002TI",
        encryptionType: EncryptionType = EncryptionType.ENCRYPTION_DEFAULT,
        pumpDisplay: PumpDisplay = NoOpPumpDisplay,
        aapsLogger: AAPSLogger? = null,
        deviceNameProvider: (() -> String)? = null
    ) : this(DanaRsPumpSide(emulator, deviceName, encryptionType, pumpDisplay, aapsLogger, deviceNameProvider)) {
        this.aapsLogger = aapsLogger
    }

    private var aapsLogger: AAPSLogger? = null

    val emulator: PumpEmulator get() = pumpSide.emulator
    val pumpState: PumpState get() = pumpSide.pumpState
    val pumpEncryption: BleEncryption get() = pumpSide.pumpEncryption

    /** Current emulated device name. Changes when the name provider gives a new one on scan. */
    val currentDeviceName: String get() = pumpSide.currentDeviceName

    /** Delay before onCharacteristicWritten callback (simulates BLE write latency). Tests can set to 0. */
    var writeLatencyMs: Long = 1L

    /** Delay before sending deferred PASSKEY_RETURN during v1 pairing. Tests can set to 0. */
    var pairingDelayMs: Long
        get() = pumpSide.pairingDelayMs
        set(value) {
            pumpSide.pairingDelayMs = value
        }

    fun awaitPendingCallbacks(timeoutMs: Long = 2000) = pumpSide.awaitPendingCallbacks(timeoutMs)

    private var listener: BleTransportListener? = null
    // Set by findCharacteristics(); gates enableNotifications() so a pre-discovery registration is a no-op, as on hardware.
    private var characteristicsFound = false

    init {
        pumpSide.attach(send = { listener?.onCharacteristicChanged(it) }, drop = ::linkDropped)
    }

    /** The pump dropped the link, as when it went out of range. */
    private fun linkDropped() {
        characteristicsFound = false
        listener?.onConnectionStateChanged(false)
    }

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

    // --- BleAdapter ---

    private inner class EmulatorAdapter : BleAdapter {

        /** Bonded from the start, as before. A removed bond stays removed until it is made again, as on a phone. */
        @Volatile private var bonded = true

        override fun enable() {} // no-op
        override fun getDeviceName(address: String): String = currentDeviceName
        override fun isDeviceBonded(address: String): Boolean = bondState(address) == BondState.BONDED

        override fun bondState(address: String): BondState =
            bonding?.let { runBlocking { it.bondState(DeviceId(address)).first() } }
                ?: if (bonded) BondState.BONDED else BondState.NONE

        override fun createBond(address: String): Boolean {
            bonding?.let { runBlocking { it.createBond(DeviceId(address), BOND_TIMEOUT) } } ?: run { bonded = true }
            return true
        }

        override fun removeBond(address: String) {
            bonding?.let { runBlocking { it.removeBond(DeviceId(address)) } } ?: run { bonded = false }
        }
    }

    // --- BleScanner ---

    private inner class EmulatorScanner : BleScanner {

        private val _scannedDevices = MutableSharedFlow<ScannedDevice>(replay = 1, extraBufferCapacity = 10)
        override val scannedDevices: SharedFlow<ScannedDevice> = _scannedDevices

        override fun startScan() {
            val name = pumpSide.nameForScan()
            // Immediately report the emulated device
            aapsLogger?.debug(LTag.PUMPEMULATOR, "EmulatorScanner: startScan emitting device=$name")
            val emitted = _scannedDevices.tryEmit(ScannedDevice(name = name, address = DanaRsEmulatorPeripheral.ADDRESS))
            aapsLogger?.debug(LTag.PUMPEMULATOR, "EmulatorScanner: tryEmit result=$emitted subscribers=${_scannedDevices.subscriptionCount.value}")
        }

        override fun stopScan() {} // no-op
    }

    // --- BleGatt ---

    private inner class EmulatorGatt : BleGatt {

        override fun connect(address: String): Boolean {
            characteristicsFound = false
            // The radio takes the connect, and the pump never answers it.
            if (!pumpSide.linkUp(send = { listener?.onCharacteristicChanged(it) }, drop = ::linkDropped)) return true
            listener?.onConnectionStateChanged(true)
            return true
        }

        // Both end the current connection generation, so anything still queued for it is dropped
        // rather than delivered into a BLEComm that has already torn down.
        override fun disconnect() {
            characteristicsFound = false
            pumpSide.linkDown()
        }

        override fun close() {
            characteristicsFound = false
            pumpSide.linkDown()
        }

        override fun discoverServices() {
            listener?.onServicesDiscovered(true)
        }

        override fun findCharacteristics(): Boolean {
            characteristicsFound = true
            return true
        }

        /**
         * Only registers once the characteristics exist — mirroring the real transport.
         *
         * `BLEComm.connect` enables notifications eagerly, before service discovery. On hardware `uartRead` is still
         * null then, so `BleTransportImpl` fabricates a bare characteristic whose `getDescriptor(CCCD)` returns null,
         * no `writeDescriptor` is issued and NO callback arrives; only the post-discovery registration completes.
         * Firing unconditionally here made the emulator deliver two `onDescriptorWritten` per connection where a pump
         * delivers one — which drove the pair wizard back off its PIN step and hung RSv3 pairing.
         */
        override fun enableNotifications() {
            if (!characteristicsFound) return
            listener?.onDescriptorWritten()
        }

        override fun writeCharacteristic(data: ByteArray) {
            // Accumulate the chunk into the pump's buffer first, THEN notify write completed: firing it before
            // would let BLEComm send the next chunk before this one is queued.
            pumpSide.received(data) {
                // Notify write completed asynchronously — triggers BLEComm to send the next chunk.
                // In real BLE, this callback fires on the GATT callback thread after the write
                // completes, so there's always latency. We must mimic this because BLEComm adds
                // remaining chunks to mSendQueue AFTER writeCharacteristic returns — a synchronous
                // callback would find an empty queue.
                pumpSide.launchAsync {
                    @Suppress("SleepInsteadOfDelay")
                    if (writeLatencyMs > 0) Thread.sleep(writeLatencyMs) // Simulate BLE write latency — ensures sendMessage finishes queuing
                    listener?.onCharacteristicWritten()
                }
            }
        }
    }

    private companion object {

        /** An emulated bond takes milliseconds; this only keeps a stuck one from blocking for ever. */
        val BOND_TIMEOUT = 10.seconds
    }
}
