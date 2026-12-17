package app.aaps.pump.omnipod.common.bledriver.comm.central

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.pump.omnipod.common.bledriver.comm.Ids
import app.aaps.pump.omnipod.common.bledriver.comm.endecrypt.EnDecrypt
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageIO
import app.aaps.pump.omnipod.common.bledriver.comm.session.Session
import app.aaps.pump.omnipod.common.bledriver.comm.session.SessionKeys
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager

/** The connection to a Dash pod. The driver and the command queue read from the pod state whether the link is up. */
class DashCentralConnection(
    central: BleCentral,
    device: DeviceId,
    aapsLogger: AAPSLogger,
    config: Config,
    private val podState: OmnipodDashPodStateManager
) : CentralBleConnection(central, device, aapsLogger, config) {

    override val podType = PodType.DASH

    override fun recordConnectionAttempt() {
        podState.connectionAttempts++
    }

    override fun updateConnectionState(state: LifecycleState) {
        podState.bluetoothConnectionState = when (state) {
            LifecycleState.CONNECTING   -> OmnipodDashPodStateManager.BluetoothConnectionState.CONNECTING
            LifecycleState.CONNECTED    -> OmnipodDashPodStateManager.BluetoothConnectionState.CONNECTED
            LifecycleState.DISCONNECTED -> OmnipodDashPodStateManager.BluetoothConnectionState.DISCONNECTED
        }
    }

    override fun hello(cmdIO: LinkCmdIO) {
        cmdIO.hello()
    }

    override fun createSession(messageIO: MessageIO, ids: Ids, keys: SessionKeys, enDecrypt: EnDecrypt): Session =
        Session(aapsLogger, messageIO, ids, sessionKeys = keys, enDecrypt = enDecrypt)
}

/** Makes the connection to the Dash pod at an address. The address is the device id of Bluetooth version 2 as it is. */
class DashCentralConnectionFactory(
    private val central: BleCentral,
    private val aapsLogger: AAPSLogger,
    private val config: Config,
    private val podState: OmnipodDashPodStateManager
) : BleConnectionFactory {

    override fun createConnection(podAddress: String): BleConnection = DashCentralConnection(central, DeviceId(podAddress), aapsLogger, config, podState)
}
