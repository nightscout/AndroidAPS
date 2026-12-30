package app.aaps.pump.omnipod.common.bledriver.comm

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.BusyException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.CouldNotSendCommandException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.MessageIOException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.NotConnectedException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.SessionEstablishmentException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.UnknownPodAddressException
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device.BleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.session.CommandAckError
import app.aaps.pump.omnipod.common.bledriver.comm.session.CommandReceiveError
import app.aaps.pump.omnipod.common.bledriver.comm.session.CommandReceiveSuccess
import app.aaps.pump.omnipod.common.bledriver.comm.session.CommandSendErrorConfirming
import app.aaps.pump.omnipod.common.bledriver.comm.session.CommandSendErrorSending
import app.aaps.pump.omnipod.common.bledriver.comm.session.CommandSendSuccess
import app.aaps.pump.omnipod.common.bledriver.comm.session.Connected
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionState
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.NotConnected
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.reflect.KClass

@OptIn(ExperimentalAtomicApi::class)
abstract class SharedBleManager(
    protected val aapsLogger: AAPSLogger,
    protected val bleDeviceManager: BleDeviceManager
) : PodBleOperations {

    private val busy = AtomicBoolean(false)
    @Volatile protected var connection: BleConnection? = null

    protected abstract val bluetoothAddress: String?
    protected abstract val ltk: ByteArray?
    protected abstract val ids: Ids
    protected abstract fun createConnection(podAddress: String): BleConnection
    protected abstract fun increaseEapAkaSequenceNumber(): ByteArray
    protected abstract fun updateEapAkaSequenceNumber(sequenceNumber: Long)
    protected abstract fun commitEapAkaSequenceNumber()
    protected abstract fun recordSuccessfulConnection()

    /**
     * Scans for the pod that AAPS has now, and returns its address on this phone. The stored address does not work when
     * a settings import brought it from another phone.
     */
    protected abstract fun findPairedPod(): String

    /** Stores the address that [findPairedPod] gave. Called only when the pod at this address has proved that it has our key. */
    protected abstract fun storeAddressFoundAgain(address: String)

    /**
     * Called on the thread of the operation after a command write succeeds or its confirmation fails.
     * It is not called if sending the command fails.
     *
     * Exceptions are handled by the enclosing operation: the connection is disconnected and the
     * operation ends with the error.
     */
    protected open fun onCommandWriteCompleted() {
        onCommandSent()
    }

    protected open fun onCommandSent() = Unit

    /**
     * Called on the thread of the operation before [PodEvent.ResponseReceived] is reported.
     *
     * Exceptions are handled by the enclosing operation: the connection is disconnected and the
     * operation ends with the error.
     */
    protected open fun onResponse(response: Response) = Unit

    /**
     * Called on the thread of the operation after [PodEvent.ResponseReceived] is reported.
     *
     * Exceptions are handled by the enclosing operation: the connection is disconnected and the
     * operation ends with the error.
     */
    protected open fun onResponseRead() = Unit
    protected open val releaseBusyBeforeCompletion = false
    protected open val connectionName = "pod"

    final override fun sendCommand(cmd: Command, responseType: KClass<out Response>, events: PodEventSink) {
        acquireBusy()
        var busyReleasedBeforeCompletion = false
        try {
            val session = assertSessionEstablished()
            events.onNext(PodEvent.CommandSending(cmd))
            when (session.sendCommand(cmd)) {
                is CommandSendErrorSending    -> {
                    events.onError(CouldNotSendCommandException())
                    return
                }

                is CommandSendSuccess         -> {
                    events.onNext(PodEvent.CommandSent(cmd))
                    onCommandWriteCompleted()
                }

                is CommandSendErrorConfirming -> {
                    events.onNext(PodEvent.CommandSendNotConfirmed(cmd))
                    onCommandWriteCompleted()
                }
            }
            when (val readResult = session.readAndAckResponse()) {
                is CommandReceiveSuccess -> {
                    onResponse(readResult.result)
                    events.onNext(PodEvent.ResponseReceived(cmd, readResult.result))
                    onResponseRead()
                }

                is CommandAckError       -> {
                    onResponse(readResult.result)
                    events.onNext(PodEvent.ResponseReceived(cmd, readResult.result))
                    onResponseRead()
                }

                is CommandReceiveError   -> {
                    readResult.result?.let(::onResponse)
                    events.onError(MessageIOException("Could not read response: $readResult"))
                    return
                }
            }
            complete(events::onComplete) { busyReleasedBeforeCompletion = true }
        } catch (ex: Exception) {
            disconnect(false)
            events.onError(ex)
        } finally {
            if (!busyReleasedBeforeCompletion) busy.store(false)
        }
    }

    final override fun getStatus(): ConnectionState = connection?.connectionState() ?: NotConnected

    final override fun connect(connectionWaitCond: ConnectionWaitCondition, events: PodEventSink) {
        acquireBusy()
        var busyReleasedBeforeCompletion = false
        var addressFoundAgain: String? = null
        try {
            events.onNext(PodEvent.BluetoothConnecting)
            val address = bluetoothAddress
                ?: throw FailedToConnectException("Missing bluetoothAddress, activate the pod first")
            if (!bleDeviceManager.isBluetoothAvailable()) throw ConnectException("Bluetooth not available")
            val conn = connection ?: createConnection(address).also { connection = it }
            if (conn.connectionState() is Connected && conn.session != null) {
                events.onNext(PodEvent.AlreadyConnected(address))
                complete(events::onComplete) { busyReleasedBeforeCompletion = true }
                return
            }
            try {
                conn.connect(connectionWaitCond)
            } catch (_: UnknownPodAddressException) {
                if (connectionWaitCond.stopConnection?.isStopped == true) throw ConnectException("stopConnecting called")
                aapsLogger.info(LTag.PUMPBTCOMM, "This phone does not know the stored address of the $connectionName, scanning for it")
                val found = findPairedPod()
                addressFoundAgain = found
                createConnection(found).also { connection = it }.connect(connectionWaitCond)
            }
            events.onNext(PodEvent.BluetoothConnected(addressFoundAgain ?: address))
            events.onNext(PodEvent.EstablishingSession)
            establishSession(1.toByte())
            // Only our pod can make a session with our key. So another pod in range never becomes the stored one.
            addressFoundAgain?.let {
                storeAddressFoundAgain(it)
                aapsLogger.info(LTag.PUMPBTCOMM, "Found the $connectionName again, its address on this phone is stored")
            }
            addressFoundAgain = null
            events.onNext(PodEvent.Connected)
            complete(events::onComplete) { busyReleasedBeforeCompletion = true }
        } catch (ex: Exception) {
            aapsLogger.error(LTag.PUMPBTCOMM, "$connectionName connection failed", ex)
            disconnect(false)
            // The next connect starts from the stored address again.
            if (addressFoundAgain != null) connection = null
            events.onError(ex)
        } finally {
            if (!busyReleasedBeforeCompletion) busy.store(false)
        }
    }

    protected fun establishSession(msgSeq: Byte) {
        val conn = assertConnected()
        val pairedLtk = ltk ?: throw FailedToConnectException("Missing LTK, activate the $connectionName first")
        var newSequenceNumber = conn.establishSession(pairedLtk, msgSeq, ids, increaseEapAkaSequenceNumber())
        if (newSequenceNumber != null) {
            aapsLogger.info(LTag.PUMPBTCOMM, "Updating $connectionName EAP SQN to: $newSequenceNumber")
            updateEapAkaSequenceNumber(newSequenceNumber.toLong())
            newSequenceNumber = conn.establishSession(pairedLtk, msgSeq, ids, increaseEapAkaSequenceNumber())
            if (newSequenceNumber != null) {
                throw SessionEstablishmentException("Received resynchronization SQN for the second time")
            }
        }
        recordSuccessfulConnection()
        commitEapAkaSequenceNumber()
    }

    protected fun acquireBusy() {
        if (!busy.compareAndSet(false, true)) throw BusyException()
    }

    protected fun releaseBusy() {
        busy.store(false)
    }

    private fun complete(onComplete: () -> Unit, onBusyReleased: () -> Unit) {
        if (releaseBusyBeforeCompletion) {
            busy.store(false)
            onBusyReleased()
        }
        onComplete()
    }

    protected fun assertSessionEstablished() =
        assertConnected().session ?: throw NotConnectedException("Missing session")

    protected fun assertConnected(): BleConnection =
        connection ?: throw FailedToConnectException("connection lost")

    final override fun disconnect(closeGatt: Boolean) {
        connection?.disconnect(closeGatt)
            ?: aapsLogger.info(LTag.PUMPBTCOMM, "Trying to disconnect a null $connectionName connection")
    }

    final override fun closeLink() {
        connection?.disconnect(true)
        connection = null
    }

    final override fun removeBond() {
        val address = bluetoothAddress
        if (address == null) {
            aapsLogger.error(LTag.PUMPBTCOMM, "removeBond ($connectionName): MAC address not found")
            return
        }
        bleDeviceManager.removeBond(address)
    }
}
