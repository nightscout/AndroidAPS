package app.aaps.plugins.source.sibionics

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.ArrayDeque
import java.util.UUID

/**
 * Self-contained GATT link for one Sibionics transmitter.
 *
 * Replaces JugglucoNG's `SuperGattCallback` base: it owns the Android handles, the connection
 * generation guard and the single-in-flight write queue, but knows nothing about the Sibionics
 * protocol. Packet decoding, auth and the phase machine belong to [SibionicsBleManager].
 *
 * All state transitions flow through [onEvent], which the real Android callbacks and the unit
 * tests both call. That keeps the interesting logic (stale generation, write ordering, CCCD
 * sequencing) testable without a physical transmitter.
 */
internal class SibionicsGattClient(
    private val serial: String,
    private val ops: Ops,
    @Volatile var listener: Listener,
    private val scheduler: (Long, () -> Unit) -> Unit = { delay, block -> Handler(Looper.getMainLooper()).postDelayed(block, delay) },
) {

    interface Ops {
        fun connect(): Boolean
        fun disconnect()
        fun discoverServices(): Boolean
        fun enableNotifications(): Boolean
        fun write(bytes: ByteArray): Boolean
        fun readBattery(): Boolean
        fun close()
    }

    interface Listener {
        fun onConnected()
        fun onServicesReady()
        fun onPacket(bytes: ByteArray)
        fun onWriteResult(ok: Boolean)
        fun onBattery(percent: Int?)
        fun onDisconnected(status: Int)

        /** A transport failure that produces no disconnect callback (e.g. connectGatt returned null). */
        fun onError(message: String) = Unit
    }

    sealed class Event {
        data class ConnectionState(val generation: Long, val state: Int) : Event()
        data class Services(val status: Int) : Event()
        data class NotificationsEnabled(val status: Int) : Event()
        data class Packet(val generation: Long, val bytes: ByteArray) : Event()
        data class WriteResult(val status: Int) : Event()
        data class Battery(val generation: Long, val percent: Int?) : Event()
    }

    @Volatile
    var generation: Long = 0L
        private set

    val isConnected: Boolean
        get() = connected

    private var connected = false
    private var servicesReady = false
    private var inFlight = false
    private var inFlightBytes: ByteArray? = null
    private var writeAttempts = 0
    private var retryScheduled = false
    private val writeQueue = ArrayDeque<ByteArray>()

    fun connect(delayMillis: Long) {
        generation++
        connected = false
        servicesReady = false
        inFlight = false
        inFlightBytes = null
        writeAttempts = 0
        retryScheduled = false
        writeQueue.clear()
        if (delayMillis <= 0) {
            if (!ops.connect()) listener.onError("Sibionics connect failed")
        } else {
            val requested = generation
            scheduler(delayMillis) {
                if (generation == requested && !connected && !ops.connect()) listener.onError("Sibionics connect failed")
            }
        }
    }

    fun disconnect() {
        generation++
        connected = false
        servicesReady = false
        writeQueue.clear()
        inFlight = false
        inFlightBytes = null
        writeAttempts = 0
        retryScheduled = false
        ops.disconnect()
        listener.onDisconnected(0)
    }

    fun close() {
        generation++
        connected = false
        servicesReady = false
        writeQueue.clear()
        inFlight = false
        inFlightBytes = null
        writeAttempts = 0
        retryScheduled = false
        ops.close()
    }

    /**
     * Queues a command for the single-in-flight writer. A refusal from the GATT stack is retried
     * at [WRITE_RETRY_DELAY_MS] instead of being dropped: the stack answers BUSY while the link is
     * still settling, and the sensor drives the handshake, so the command must not be lost.
     */
    fun write(bytes: ByteArray): Boolean {
        if (!servicesReady) return false
        if (inFlight) {
            writeQueue.addLast(bytes)
            return true
        }
        startWrite(bytes)
        return true
    }

    fun readBattery(): Boolean = if (connected) ops.readBattery() else false

    fun onEvent(event: Event) {
        when (event) {
            is Event.ConnectionState -> {
                if (event.generation != generation) return
                if (event.state == BluetoothProfile.STATE_CONNECTED) {
                    connected = true
                    listener.onConnected()
                    ops.discoverServices()
                } else if (event.state == BluetoothProfile.STATE_DISCONNECTED) {
                    connected = false
                    servicesReady = false
                    listener.onDisconnected(event.generation.toInt())
                }
            }

            is Event.Services -> {
                if (connected && event.status == BluetoothGatt.GATT_SUCCESS) ops.enableNotifications()
            }

            is Event.NotificationsEnabled -> {
                if (connected && event.status == BluetoothGatt.GATT_SUCCESS) {
                    servicesReady = true
                    listener.onServicesReady()
                }
            }

            is Event.Packet -> {
                if (event.generation == generation && connected) listener.onPacket(event.bytes)
            }

            is Event.WriteResult -> {
                if (!inFlight) return
                if (event.status == BluetoothGatt.GATT_SUCCESS) {
                    completeWrite()
                } else {
                    scheduleWriteRetry()
                }
            }

            is Event.Battery -> {
                if (event.generation == generation && connected) listener.onBattery(event.percent)
            }
        }
    }

    private fun startWrite(bytes: ByteArray) {
        inFlight = true
        inFlightBytes = bytes
        writeAttempts = 0
        if (!ops.write(bytes)) scheduleWriteRetry()
    }

    private fun completeWrite() {
        inFlight = false
        inFlightBytes = null
        writeAttempts = 0
        listener.onWriteResult(true)
        if (writeQueue.isNotEmpty()) startWrite(writeQueue.removeFirst())
    }

    /**
     * Re-issues the pending command after a refusal or a failed write. [WRITE_RETRY_MAX_ATTEMPTS]
     * retries mirror the reference driver; only afterwards is the queue dropped and the failure
     * reported, because a lost handshake command stalls the session until the next reconnect.
     */
    private fun scheduleWriteRetry() {
        if (retryScheduled) return
        if (writeAttempts >= WRITE_RETRY_MAX_ATTEMPTS) {
            inFlight = false
            inFlightBytes = null
            writeAttempts = 0
            writeQueue.clear()
            listener.onWriteResult(false)
            return
        }
        retryScheduled = true
        val requested = generation
        scheduler(WRITE_RETRY_DELAY_MS) {
            if (requested != generation) return@scheduler
            retryScheduled = false
            if (!inFlight) return@scheduler
            val bytes = inFlightBytes ?: return@scheduler
            writeAttempts++
            if (!ops.write(bytes)) scheduleWriteRetry()
        }
    }

    companion object {

        /** Delay between write retries while the GATT stack answers BUSY. */
        const val WRITE_RETRY_DELAY_MS = 150L

        /** Retries before a command is abandoned and the failure is reported. */
        const val WRITE_RETRY_MAX_ATTEMPTS = 12

        /**
         * The KMP/Android binding exposes `BluetoothGattCharacteristic.value` as a String here,
         * while the platform's `getValue()` is the raw ByteArray we need for protocol frames.
         * Reflecting the platform getter keeps one behaviour across compileSdk levels.
         */
        private fun BluetoothGattCharacteristic.bytesValue(): ByteArray =
            javaClass.getMethod("getValue").invoke(this) as? ByteArray ?: ByteArray(0)

        fun create(
            context: Context,
            serial: String,
            address: String,
            listener: Listener,
        ): SibionicsGattClient {
            lateinit var client: SibionicsGattClient
            val ops = AndroidOps(context, address, { client.generation }) { client.onEvent(it) }
            client = SibionicsGattClient(serial, ops, listener)
            return client
        }
    }

    /** Android BLE implementation of [Ops], kept behind the interface so tests need no radio. */
    @SuppressLint("MissingPermission")
    private class AndroidOps(
        private val appContext: Context,
        address: String,
        generation: () -> Long,
        onEvent: (Event) -> Unit,
    ) : Ops {

        private val device: BluetoothDevice? = runCatching {
            (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)
                ?.adapter?.getRemoteDevice(address)
        }.getOrNull()

        private var gatt: BluetoothGatt? = null
        private var notifyChar: BluetoothGattCharacteristic? = null
        private var writeChar: BluetoothGattCharacteristic? = null

        private val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                onEvent(Event.ConnectionState(generation(), newState))
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val service = g.getService(SibionicsConstants.SERVICE_FF30)
                notifyChar = service?.getCharacteristic(SibionicsConstants.CHAR_NOTIFY_FF31)
                writeChar = service?.getCharacteristic(SibionicsConstants.CHAR_WRITE_FF32)
                onEvent(Event.Services(status))
            }

            override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                onEvent(Event.NotificationsEnabled(status))
            }

            override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                val bytes = characteristic.bytesValue()
                onEvent(Event.Packet(generation(), bytes))
            }

            override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                onEvent(Event.WriteResult(status))
            }

            override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                if (characteristic.uuid != SibionicsBattery.LEVEL_CHARACTERISTIC) return
                val percent = if (status == BluetoothGatt.GATT_SUCCESS) {
                    SibionicsBattery.parsePercent(characteristic.bytesValue())
                } else {
                    null
                }
                onEvent(Event.Battery(generation(), percent))
            }
        }

        override fun connect(): Boolean {
            gatt?.close()
            gatt = device?.connectGatt(appContext, false, callback)
            return gatt != null
        }

        override fun disconnect() { gatt?.disconnect() }

        override fun discoverServices(): Boolean = gatt?.discoverServices() != null

        override fun enableNotifications(): Boolean {
            val gatt = gatt ?: return false
            val characteristic = notifyChar ?: return false
            if (!gatt.setCharacteristicNotification(characteristic, true)) return false
            val descriptor = characteristic.getDescriptor(SibionicsConstants.CCCD) ?: return false
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            return gatt.writeDescriptor(descriptor)
        }

        override fun write(bytes: ByteArray): Boolean {
            val characteristic = writeChar ?: return false
            @Suppress("DEPRECATION")
            characteristic.value = bytes
            @Suppress("DEPRECATION")
            return gatt?.writeCharacteristic(characteristic) == true
        }

        override fun readBattery(): Boolean {
            val characteristic = gatt?.getService(UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb"))
                ?.getCharacteristic(UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")) ?: return false
            @Suppress("DEPRECATION")
            return gatt?.readCharacteristic(characteristic) == true
        }

        override fun close() {
            gatt?.close()
            gatt = null
        }
    }
}
