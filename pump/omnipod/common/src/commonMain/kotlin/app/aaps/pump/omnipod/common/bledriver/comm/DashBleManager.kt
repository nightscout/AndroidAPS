package app.aaps.pump.omnipod.common.bledriver.comm

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device.BleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.scan.PodScanner
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.comm.pair.LTKExchanger
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager

/** The pod link of Omnipod Dash: the pairing of a new pod on top of [SharedBleManager]. */
open class DashBleManager(
    aapsLogger: AAPSLogger,
    private val podState: OmnipodDashPodStateManager,
    private val config: Config,
    private val bleConnectionFactory: BleConnectionFactory,
    bleDeviceManager: BleDeviceManager,
) : SharedBleManager(aapsLogger, bleDeviceManager), DashBleOperations {

    override val bluetoothAddress: String?
        get() = podState.bluetoothAddress
    override val ltk: ByteArray?
        get() = podState.ltk
    // Read each time: the pod can be another one after a settings import.
    override val ids get() = Ids(podState)

    override fun createConnection(podAddress: String): BleConnection =
        bleConnectionFactory.createConnection(podAddress)

    override fun increaseEapAkaSequenceNumber(): ByteArray = podState.increaseEapAkaSequenceNumber()

    override fun updateEapAkaSequenceNumber(sequenceNumber: Long) {
        podState.eapAkaSequenceNumber = sequenceNumber
    }

    override fun commitEapAkaSequenceNumber() {
        podState.commitEapAkaSequenceNumber()
    }

    override fun recordSuccessfulConnection() {
        podState.successfulConnections++
    }

    /** A paired pod advertises its own id. */
    override fun findPairedPod(): String =
        bleDeviceManager.createPodScanner().scanForPod(PodScanner.SCAN_FOR_SERVICE_UUID, ids.podId.toLong()).address

    override fun storeAddressFoundAgain(address: String) = podState.replaceBluetoothAddress(address)

    override fun pairNewPod(events: PodEventSink) {
        acquireBusy()
        try {
            if (podState.ltk != null) {
                events.onNext(PodEvent.AlreadyPaired)
                events.onComplete()
                return
            }
            aapsLogger.info(LTag.PUMPBTCOMM, "Starting new pod activation")
            events.onNext(PodEvent.Scanning)
            val podAddress = bleDeviceManager.createPodScanner().scanForPod(
                PodScanner.SCAN_FOR_SERVICE_UUID,
                PodScanner.POD_ID_NOT_ACTIVATED
            ).address
            podState.bluetoothAddress = podAddress

            events.onNext(PodEvent.BluetoothConnecting)
            val conn = createConnection(podAddress)
            connection = conn
            conn.connect(ConnectionWaitCondition(timeoutMs = BleConnection.DEFAULT_CONNECT_TIMEOUT_MS))
            events.onNext(PodEvent.BluetoothConnected(podAddress))

            events.onNext(PodEvent.Pairing)
            val messageIO = conn.msgIO ?: throw ConnectException("Connection lost")
            val pairResult = LTKExchanger(aapsLogger, config, messageIO, ids).negotiateLTK()
            events.onNext(PodEvent.Paired(ids.podId))
            podState.updateFromPairing(ids.podId, pairResult)
            events.onNext(PodEvent.EstablishingSession)
            establishSession(pairResult.msgSeq)
            events.onNext(PodEvent.Connected)
            events.onComplete()
        } catch (ex: Exception) {
            disconnect(false)
            events.onError(ex)
        } finally {
            releaseBusy()
        }
    }

    companion object {
        const val CONTROLLER_ID = 4242 // TODO read from preferences or somewhere else.
    }
}
