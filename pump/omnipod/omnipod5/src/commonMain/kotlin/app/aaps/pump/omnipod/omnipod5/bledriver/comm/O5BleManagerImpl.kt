package app.aaps.pump.omnipod.omnipod5.bledriver.comm

import app.aaps.core.interfaces.concurrent.sleepBlocking
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.comm.Id
import app.aaps.pump.omnipod.common.bledriver.comm.Ids
import app.aaps.pump.omnipod.common.bledriver.comm.PodEventSink
import app.aaps.pump.omnipod.common.bledriver.comm.SharedBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.PairingException
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoActivationTimeResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoTriggeredAlertsResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import app.aaps.pump.omnipod.common.bledriver.pod.response.SetUniqueIdResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5CertificateStore
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5LTKExchanger
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5RegistrationData
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.command.aid.O5AidSetupCommands
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.security.SecureO5RegistrationStorage
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlin.concurrent.Volatile

@ContributesBinding(AppScope::class, binding = binding<O5BleManager>())
@SingleIn(AppScope::class)
@Inject
class O5BleManagerImpl(
    aapsLogger: AAPSLogger,
    private val podState: O5PodStateManager,
    private val config: Config,
    private val radio: O5Radio,
    secureO5RegistrationStorage: SecureO5RegistrationStorage
) : SharedBleManager(aapsLogger, radio.deviceManager), O5BleManager {

    init {
        secureO5RegistrationStorage.loadAndInstallAll()
    }

    override val bluetoothAddress: String?
        get() = podState.bluetoothAddress
    override val ltk: ByteArray?
        get() = podState.ltk
    override val ids: Ids
        get() {
            val controllerId = podState.controllerId
                ?: throw FailedToConnectException("Missing controllerId, activate the O5 pod first")
            val podId = podState.podId
                ?: throw FailedToConnectException("Missing podId, activate the O5 pod first")
            return Ids.forController(Id.fromLong(controllerId), Id.fromLong(podId))
        }
    @Volatile override var isActivationRunning: Boolean = false
    override val releaseBusyBeforeCompletion = true
    override val connectionName = "O5 pod"

    override fun createConnection(podAddress: String): BleConnection =
        radio.createConnection(podAddress, null)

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

    override fun findPairedPod(): String =
        radio.scanForPairedPod(podState.controllerId ?: throw FailedToConnectException("Missing controllerId, activate the O5 pod first"))

    override fun storeAddressFoundAgain(address: String) {
        podState.bluetoothAddress = address
    }

    override fun onCommandSent() {
        podState.increaseMessageSequenceNumber()
    }

    override fun onResponseRead() {
        podState.increaseMessageSequenceNumber()
    }

    override fun onResponse(response: Response) {
        when (response) {
            is VersionResponse                -> podState.updateFromVersionResponse(response)
            is DefaultStatusResponse           -> podState.updateFromDefaultStatusResponse(response)
            is AlarmStatusResponse             -> podState.updateFromAlarmStatusResponse(response)
            is SetUniqueIdResponse             -> podState.updateFromSetUniqueIdResponse(response)
            is PodInfoActivationTimeResponse   -> podState.updateFromActivationTimeResponse(response)
            is PodInfoTriggeredAlertsResponse  -> podState.updateFromTriggeredAlertsResponse(response)
            else                               -> Unit
        }
    }

    override fun pairNewPod(events: PodEventSink) {
        acquireBusy()
        try {
            if (podState.ltk == null && podState.bluetoothAddress != null) {
                aapsLogger.info(LTag.PUMPBTCOMM, "Forgetting saved O5 address ${podState.bluetoothAddress} of an unpaired pod")
                podState.bluetoothAddress = null
            }
            var lastError: Exception? = null
            for (attempt in 0..1) {
                try {
                    pairNewPodAttempt(events)
                    events.onComplete()
                    return
                } catch (ex: Exception) {
                    lastError = ex
                    disconnect(true)
                    if (attempt == 0 && podState.podId != null && !podState.isPodKaput) sleepBlocking(3_000) else break
                }
            }
            throw requireNotNull(lastError)
        } catch (ex: Exception) {
            aapsLogger.error(LTag.PUMPBTCOMM, "O5 pod activation failed", ex)
            disconnect(true)
            events.onError(ex)
        } finally {
            releaseBusy()
        }
    }

    private fun pairNewPodAttempt(events: PodEventSink) {
        if (podState.ltk != null) {
            events.onNext(PodEvent.AlreadyPaired)
            val address = podState.bluetoothAddress
                ?: throw FailedToConnectException("Missing bluetoothAddress, activate the pod first")
            events.onNext(PodEvent.BluetoothConnecting)
            val conn = createConnection(address)
            connection = conn
            conn.connect(ConnectionWaitCondition(timeoutMs = BleConnection.DEFAULT_CONNECT_TIMEOUT_MS))
            events.onNext(PodEvent.BluetoothConnected(address))
            events.onNext(PodEvent.EstablishingSession)
            establishSession(podState.msgSequenceNumber)
            events.onNext(PodEvent.Connected)
            return
        }

        val controllerId = podState.controllerId
            ?.takeIf(O5RegistrationData::contains)
            ?: O5RegistrationData.pickControllerId
        if (controllerId == 0L) {
            throw PairingException("No O5 registration data available")
        }
        val certStore = O5CertificateStore(aapsLogger, controllerId)
        val address = podState.bluetoothAddress ?: run {
            events.onNext(PodEvent.Scanning)
            radio.scanForNewPod().also { podState.bluetoothAddress = it }
        }
        val podIdLong = podState.podId
            ?.takeIf { podState.controllerId == controllerId }
            ?: podState.nextPodId
                ?.takeIf { O5IdRotation.controllerIdForPodId(it) == O5IdRotation.controllerIdForPodId(controllerId) }
            ?: O5IdRotation.firstPodId(controllerId)
        podState.controllerId = controllerId
        podState.podId = podIdLong
        podState.nextPodId = null

        events.onNext(PodEvent.BluetoothConnecting)
        val conn = radio.createConnection(address, controllerId)
        connection = conn
        conn.connect(ConnectionWaitCondition(timeoutMs = BleConnection.DEFAULT_CONNECT_TIMEOUT_MS))
        events.onNext(PodEvent.BluetoothConnected(address))
        events.onNext(PodEvent.Pairing)
        val messageIO = conn.msgIO ?: throw ConnectException("Connection lost")
        val myId = Id.fromLong(certStore.controllerId)
        val podId = Id.fromLong(podIdLong)
        val pairResult = O5LTKExchanger(aapsLogger, messageIO, certStore, myId, podId).o5NegotiateLTK()
        events.onNext(PodEvent.Paired(podId))
        podState.updateFromPairing(certStore.controllerId, podId.toLong(), pairResult)
        if (config.DEBUG) aapsLogger.info(LTag.PUMPCOMM, "Got O5 LTK: ${pairResult.ltk.toHex()}")
        events.onNext(PodEvent.EstablishingSession)
        establishSession(pairResult.msgSeq)
        events.onNext(PodEvent.Connected)
    }

    override fun sendAidSetupCommands() {
        acquireBusy()
        try {
            O5AidSetupCommands.send(assertSessionEstablished())
        } catch (ex: Exception) {
            disconnect(false)
            throw ex
        } finally {
            releaseBusy()
        }
    }
}
