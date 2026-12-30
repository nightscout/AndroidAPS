package app.aaps.pump.omnipod.common.bledriver.comm.central

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.sleepBlocking
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.comm.Ids
import app.aaps.pump.omnipod.common.bledriver.comm.endecrypt.EnDecrypt
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.UnknownPodAddressException
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.CharacteristicType
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageIO
import app.aaps.pump.omnipod.common.bledriver.comm.session.Connected
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionState
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapSqn
import app.aaps.pump.omnipod.common.bledriver.comm.session.NotConnected
import app.aaps.pump.omnipod.common.bledriver.comm.session.STOP_CONNECTING_CHECK_INTERVAL_MS
import app.aaps.pump.omnipod.common.bledriver.comm.session.Session
import app.aaps.pump.omnipod.common.bledriver.comm.session.SessionEstablisher
import app.aaps.pump.omnipod.common.bledriver.comm.session.SessionKeys
import app.aaps.pump.omnipod.common.bledriver.comm.session.SessionNegotiationResynchronization
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.common.bledriver.pod.util.BluetoothServiceUuids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The connection to a pod on Bluetooth version 2: a [BleLink] from the [BleCentral].
 *
 * Only how the driver reaches the radio is here. What it sends is as before: the hello packet on CMD, then the
 * subscription to CMD and to DATA, and then the messages of `MessageIO`.
 *
 * A link is one connection. Each [connect] makes a new one, and [disconnect] closes it for good, with `closeGatt` or
 * without. The old code could keep the Android GATT object after a disconnect and connect it again; that is gone.
 *
 * The functions wait, as the code above them expects ([BleConnection] is called from threads of the driver).
 */
abstract class CentralBleConnection(
    private val central: BleCentral,
    protected val device: DeviceId,
    protected val aapsLogger: AAPSLogger,
    protected val config: Config
) : BleConnection {

    /** One lock for the whole object, as its monitor was for `@Synchronized` and `synchronized(this)`. */
    private val lock = AapsLock()

    protected abstract val podType: PodType

    /** The readers of a link run here. They end with their link. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The link that is up now. What an older link still reports must not touch it. */
    @Volatile private var link: BleLink? = null
    @Volatile private var connectionWaitCondition: ConnectionWaitCondition? = null

    @Volatile
    final override var session: Session? = null
        private set

    @Volatile
    final override var msgIO: MessageIO? = null
        private set

    protected abstract fun recordConnectionAttempt()
    protected abstract fun updateConnectionState(state: LifecycleState)

    /** What a pod type does on a new link before the hello packet. Omnipod 5 asks for a larger MTU here. */
    protected open fun prepareLink(link: BleLink) = Unit
    protected abstract fun hello(cmdIO: LinkCmdIO)
    protected abstract fun createSession(messageIO: MessageIO, ids: Ids, keys: SessionKeys, enDecrypt: EnDecrypt): Session

    final override fun connect(connectionWaitCond: ConnectionWaitCondition) {
        lock.withLock {
            aapsLogger.debug(LTag.PUMPBTCOMM, "Connecting $podType connectionWaitCond=$connectionWaitCond")
            connectionWaitCondition = connectionWaitCond
            recordConnectionAttempt()
            updateConnectionState(LifecycleState.CONNECTING)
            closeLink()
            val cmd = CharacteristicId(SERVICE, BleUuid.of(CharacteristicType.CMD.value))
            val dataType = if (podType == PodType.OMNIPOD_5) CharacteristicType.DATA_O5 else CharacteristicType.DATA
            val data = CharacteristicId(SERVICE, BleUuid.of(dataType.value))
            val newLink = try {
                openLinkToThePod(connectionWaitCond, listOf(cmd to CharacteristicType.CMD.value, data to dataType.value))
            } catch (e: Exception) {
                updateConnectionState(LifecycleState.DISCONNECTED)
                connectionWaitCondition = null
                throw e
            }
            link = newLink
            updateConnectionState(LifecycleState.CONNECTED)

            // New queues for each link, so nothing of an old link is read on a new one.
            val cmdPackets = PacketQueue()
            val dataPackets = PacketQueue()
            read(newLink, cmd, cmdPackets, data, dataPackets)

            prepareLink(newLink)
            val cmdIO = LinkCmdIO(aapsLogger, newLink, cmd, cmdPackets)
            val dataIO = LinkDataIO(aapsLogger, newLink, data, dataPackets, dataType)
            msgIO = MessageIO(aapsLogger, cmdIO, dataIO, podType)
            hello(cmdIO)
            cmdIO.readyToRead()
            dataIO.readyToRead()
            connectionWaitCondition = null
        }
    }

    /**
     * Opens a link that has the characteristics of the pod. On some phones the first link to a new pod comes up with
     * no services, and a second connect right after it has them (a OnePlus 15 with Android 16,
     * nightscout/AndroidAPS#5219: the activation failed until the user pressed Retry). So a link without them is
     * closed and the connect is made once more. A second link without them ends the connect, and that link is closed
     * too.
     */
    private fun openLinkToThePod(condition: ConnectionWaitCondition, needed: List<Pair<CharacteristicId, String>>): BleLink {
        var missing = ""
        for (attempt in 1..LINK_TRIES) {
            val opened = openLink(condition)
            missing = needed.firstOrNull { !opened.services.has(it.first) }?.second ?: return opened
            aapsLogger.warn(LTag.PUMPBTCOMM, "The $podType link has no characteristic $missing (try $attempt of $LINK_TRIES), closing it")
            runBlocking { opened.close() }
        }
        throw ConnectException("Characteristic not found: $missing")
    }

    /**
     * Waits for the link. A pod that is not near does not answer: the wait ends after the time of the condition, or
     * after [CONNECT_TIMEOUT] for a condition with a stop signal. That is how long Android itself tried in the old code.
     * A stop ends the wait within [STOP_CONNECTING_CHECK_INTERVAL_MS].
     */
    private fun openLink(condition: ConnectionWaitCondition): BleLink {
        val stop = condition.stopConnection
        val options = ConnectOptions(timeout = condition.timeoutMs?.milliseconds ?: CONNECT_TIMEOUT, services = listOf(SERVICE))
        val result = runBlocking {
            val connecting = async(Dispatchers.IO) { central.connect(device, options) }
            val stopCheck = stop?.let {
                launch {
                    while (!it.isStopped) delay(STOP_CONNECTING_CHECK_INTERVAL_MS)
                    connecting.cancel()
                }
            }
            try {
                connecting.await()
            } catch (_: CancellationException) {
                null
            } finally {
                stopCheck?.cancel()
            }
        }
        when (result) {
            null                -> throw ConnectException("stopConnecting called")
            is BleResult.Ok     -> return result.value

            is BleResult.Failed -> {
                aapsLogger.debug(LTag.PUMPBTCOMM, "Connecting $podType failed: ${result.failure}")
                if (result.failure.kind == BleFailure.Kind.UNKNOWN_DEVICE) throw UnknownPodAddressException(device.value)
                // Bluetooth cannot be used at all. The old code waited here too, so the queue does not ask again at once.
                if (result.failure.kind in CANNOT_CONNECT_NOW) {
                    if (stop != null) stop.await(SLEEP_WHEN_FAILING_TO_CONNECT_MS.milliseconds) else sleepBlocking(SLEEP_WHEN_FAILING_TO_CONNECT_MS)
                }
                // The user reads this message, so it has the address only, as with the old link. The failure is logged above.
                throw FailedToConnectException(device.value)
            }
        }
    }

    /** One reader of what the pod sends, sorted by characteristic, and one watcher of the end of the link. */
    private fun read(link: BleLink, cmd: CharacteristicId, cmdPackets: PacketQueue, data: CharacteristicId, dataPackets: PacketQueue) {
        scope.launch {
            link.incoming.collect { incoming ->
                when (incoming.characteristic) {
                    cmd  -> cmdPackets.add(incoming.data)
                    data -> dataPackets.add(incoming.data)
                    // The heartbeat of an Omnipod 5 pod comes on a characteristic of its own. The driver does not use it.
                    else -> aapsLogger.debug(LTag.PUMPBTCOMM, "Received on ${incoming.characteristic.characteristic.value}: ${incoming.data.toHex()}")
                }
            }
        }
        scope.launch {
            val end = link.state.first { it != LinkState.Up }
            linkEnded(link, end)
        }
    }

    /**
     * A link went down by itself. Checked under the lock of [connect] and [disconnect]: when a new link is up by then,
     * the end of the old one must not close it.
     */
    private fun linkEnded(ended: BleLink, end: LinkState) {
        lock.withLock {
            if (link !== ended) return
            aapsLogger.info(LTag.PUMPBTCOMM, "Lost $podType connection: $end")
            disconnect(true)
        }
    }

    private fun closeLink() {
        val old = link ?: return
        link = null
        runBlocking { old.close() }
    }

    final override fun disconnect(closeGatt: Boolean) {
        lock.withLock {
            aapsLogger.debug(LTag.PUMPBTCOMM, "Disconnecting $podType closeGatt=$closeGatt")
            closeLink()
            session = null
            msgIO = null
            updateConnectionState(LifecycleState.DISCONNECTED)
        }
    }

    final override fun connectionState(): ConnectionState = if (link?.state?.value == LinkState.Up) Connected else NotConnected

    final override fun establishSession(ltk: ByteArray, msgSeq: Byte, ids: Ids, eapSqn: ByteArray): EapSqn? {
        val messageIO = msgIO ?: throw ConnectException("Connection lost")
        return when (val keys = SessionEstablisher(aapsLogger, config, messageIO, ltk, eapSqn, ids, msgSeq).negotiateSessionKeys()) {
            is SessionNegotiationResynchronization -> {
                if (config.DEBUG) aapsLogger.info(LTag.PUMPCOMM, "EAP AKA resynchronization: ${keys.synchronizedEapSqn}")
                keys.synchronizedEapSqn
            }

            is SessionKeys                         -> {
                if (config.DEBUG) {
                    aapsLogger.info(LTag.PUMPCOMM, "CK: ${keys.ck.toHex()}")
                    aapsLogger.info(LTag.PUMPCOMM, "msgSequenceNumber: ${keys.msgSequenceNumber}")
                    aapsLogger.info(LTag.PUMPCOMM, "Nonce: ${keys.nonce}")
                }
                session = createSession(messageIO, ids, keys, EnDecrypt(aapsLogger, keys.nonce, keys.ck))
                null
            }
        }
    }

    /**
     * For a caller that knows the link is lost. This class finds the end of its link by itself (`linkEnded`), so
     * nothing in the driver calls it today. A connect that still waits on a stop signal is ended, as the old code did.
     */
    final override fun onConnectionLost(status: Int) {
        aapsLogger.info(LTag.PUMPBTCOMM, "Lost $podType connection with status: $status")
        connectionWaitCondition?.stopConnection?.stop()
        disconnect(true)
    }

    protected enum class LifecycleState {
        CONNECTING,
        CONNECTED,
        DISCONNECTED
    }

    companion object {

        /** The service of a pod, the same for Dash and Omnipod 5. */
        val SERVICE: BleUuid = BleUuid.of(BluetoothServiceUuids.SERVICE_UUID)

        /** How long Android tried a direct connect by itself, which was the limit of the old code. */
        private val CONNECT_TIMEOUT = 30.seconds
        private const val SLEEP_WHEN_FAILING_TO_CONNECT_MS = 10_000L

        /** A link whose service list has no pod characteristics is tried once more. */
        private const val LINK_TRIES = 2
        private val CANNOT_CONNECT_NOW = setOf(BleFailure.Kind.BLUETOOTH_OFF, BleFailure.Kind.NOT_AUTHORIZED, BleFailure.Kind.NOT_SUPPORTED)
    }
}
