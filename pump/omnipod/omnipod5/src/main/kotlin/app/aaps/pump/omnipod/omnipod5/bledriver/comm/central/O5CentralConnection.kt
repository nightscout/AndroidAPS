package app.aaps.pump.omnipod.omnipod5.bledriver.comm.central

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.pump.omnipod.common.bledriver.comm.Ids
import app.aaps.pump.omnipod.common.bledriver.comm.central.CentralBleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.central.LinkCmdIO
import app.aaps.pump.omnipod.common.bledriver.comm.endecrypt.EnDecrypt
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageIO
import app.aaps.pump.omnipod.common.bledriver.comm.session.Session
import app.aaps.pump.omnipod.common.bledriver.comm.session.SessionKeys
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5CertificateStore
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.util.P256KeyGenerator
import kotlinx.coroutines.runBlocking

/**
 * The connection to an Omnipod 5 pod on Bluetooth version 2. The driver and the command queue read from the pod state
 * whether the link is up.
 *
 * Three things differ from a Dash pod, as in the old code: the link gets a larger MTU before the hello packet, the
 * hello packet carries the id of the controller, and the session signs the insulin commands.
 */
class O5CentralConnection(
    central: BleCentral,
    device: DeviceId,
    aapsLogger: AAPSLogger,
    config: Config,
    private val podState: O5PodStateManager,
    private val p256KeyGenerator: P256KeyGenerator,
    /** The controller id for the hello packet during a pairing, when the pod state does not hold it yet. */
    private val pairingControllerId: Long? = null
) : CentralBleConnection(central, device, aapsLogger, config) {

    override val podType = PodType.OMNIPOD_5

    override fun recordConnectionAttempt() {
        podState.connectionAttempts++
    }

    override fun updateConnectionState(state: LifecycleState) {
        podState.bluetoothConnectionState = when (state) {
            LifecycleState.CONNECTING   -> O5PodStateManager.BluetoothConnectionState.CONNECTING
            LifecycleState.CONNECTED    -> O5PodStateManager.BluetoothConnectionState.CONNECTED
            LifecycleState.DISCONNECTED -> O5PodStateManager.BluetoothConnectionState.DISCONNECTED
        }
    }

    /**
     * The packets of an Omnipod 5 pod are longer than the 20 bytes a new link carries, so the link asks for a larger
     * MTU first. A real pod gave 247 (firmware 9.0.3, 2026-12-11). With less the connect goes on, as before, and the
     * log says so.
     */
    override fun prepareLink(link: BleLink) {
        val mtu = runBlocking { link.requestMtu(REQUESTED_MTU) }
        if (mtu < MIN_REQUIRED_MTU) aapsLogger.warn(LTag.PUMPBTCOMM, "O5 MTU is $mtu, below the required $MIN_REQUIRED_MTU")
        else aapsLogger.debug(LTag.PUMPBTCOMM, "O5 MTU: $mtu")
    }

    override fun hello(cmdIO: LinkCmdIO) {
        val controllerId = pairingControllerId ?: podState.controllerId
        if (controllerId == null) {
            aapsLogger.warn(LTag.PUMPBTCOMM, "O5 hello handshake has no controllerId; using the default")
            cmdIO.hello()
        } else {
            cmdIO.hello(controllerId.toInt())
        }
    }

    override fun createSession(messageIO: MessageIO, ids: Ids, keys: SessionKeys, enDecrypt: EnDecrypt): Session {
        val controllerId = requireNotNull(podState.controllerId) { "Missing controllerId, cannot establish a signed O5 session" }
        return Session(
            aapsLogger,
            messageIO,
            ids,
            sessionKeys = keys,
            enDecrypt = enDecrypt,
            commandSigner = O5CertificateStore(aapsLogger, p256KeyGenerator, controllerId)
        )
    }

    companion object {

        const val REQUESTED_MTU = 512
        const val MIN_REQUIRED_MTU = 247
    }
}
