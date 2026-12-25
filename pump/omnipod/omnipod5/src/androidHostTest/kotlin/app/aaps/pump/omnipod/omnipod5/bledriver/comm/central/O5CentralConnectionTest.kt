package app.aaps.pump.omnipod.omnipod5.bledriver.comm.central

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleBonding
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.Incoming
import app.aaps.core.interfaces.pump.ble.LinkPriority
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.Subscription
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandHello
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.session.Connected
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.NotConnected
import app.aaps.pump.omnipod.common.bledriver.pod.util.BluetoothServiceUuids
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager.BluetoothConnectionState
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration

/**
 * What only the Omnipod 5 connection does on a new link, [O5CentralConnection]: the larger MTU, the hello packet with
 * the id of the controller, and what it writes to the pod state. The link here only keeps what the driver did to it,
 * in order. The rest of a connection is the same class as for Dash and is tested there (`DashCentralConnectionTest`);
 * the real pod side is in `O5EmulatorLinkTest`.
 */
class O5CentralConnectionTest {

    private val logger = AAPSLoggerTest()
    private val podState = mock<O5PodStateManager>()

    /** A link with the two characteristics of a real Omnipod 5 pod (firmware 9.0.3). It gives the MTU it is told to. */
    private class RecordingLink(private val mtu: Int) : BleLink {

        val did = CopyOnWriteArrayList<String>()

        override val device = DeviceId(ADDRESS)
        override val state = MutableStateFlow<LinkState>(LinkState.Up)
        override val services = GattServices(mapOf(CMD to CMD_PROPERTIES, DATA to DATA_PROPERTIES))
        override val incoming: Flow<Incoming> = emptyFlow()

        override fun maxWriteLength(type: WriteType): Int = mtu - 3

        override suspend fun subscribe(characteristic: CharacteristicId, kind: Subscription, timeout: Duration): BleResult<Unit> {
            did += "subscribe ${name(characteristic)} $kind"
            return BleResult.Ok(Unit)
        }

        override suspend fun unsubscribe(characteristic: CharacteristicId, timeout: Duration): BleResult<Unit> = BleResult.Ok(Unit)

        override suspend fun write(characteristic: CharacteristicId, data: ByteArray, type: WriteType, timeout: Duration): BleResult<Unit> {
            did += "write ${name(characteristic)} $type ${data.toHex()}"
            return BleResult.Ok(Unit)
        }

        override suspend fun read(characteristic: CharacteristicId, timeout: Duration): BleResult<ByteArray> =
            BleResult.Failed(BleFailure(BleFailure.Kind.NOT_SUPPORTED))

        override suspend fun requestMtu(wanted: Int): Int {
            did += "mtu $wanted"
            return mtu
        }

        override suspend fun requestPriority(priority: LinkPriority) = Unit

        override suspend fun close() {
            did += "close"
            state.value = LinkState.Closed
        }

        private fun name(characteristic: CharacteristicId) = if (characteristic == CMD) "CMD" else "DATA"
    }

    /** A central that gives [link] to every connect, or no link at all, as when the pod is not near. */
    private class OneLinkCentral(private val link: BleLink?) : BleCentral {

        override val adapterState = MutableStateFlow(AdapterState.ON)
        override val bonding: BleBonding? = null

        override fun scan(filter: ScanFilter): Flow<Advertisement> = emptyFlow()

        override suspend fun connect(device: DeviceId, options: ConnectOptions): BleResult<BleLink> =
            link?.let { BleResult.Ok(it) } ?: BleResult.Failed(BleFailure(BleFailure.Kind.TIMEOUT))
    }

    private fun connection(link: BleLink?, pairingControllerId: Long? = null) =
        O5CentralConnection(OneLinkCentral(link), DeviceId(ADDRESS), logger, mock<Config>(), podState, pairingControllerId)

    private fun hello(controllerId: Int) = "write CMD WITHOUT_RESPONSE ${BleCommandHello(controllerId).data.toHex()}"

    @Test
    fun `a connect asks for a larger MTU, then sends the hello packet with the id of the controller, then subscribes`() {
        whenever(podState.controllerId).thenReturn(CONTROLLER_ID)
        val link = RecordingLink(mtu = 247)
        val connection = connection(link)

        connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))

        assertThat(link.did).containsExactly("mtu 512", hello(CONTROLLER_ID.toInt()), "subscribe CMD AUTO", "subscribe DATA AUTO").inOrder()
        assertThat(connection.connectionState()).isEqualTo(Connected)
        assertThat(connection.msgIO).isNotNull()
        inOrder(podState) {
            verify(podState).bluetoothConnectionState = BluetoothConnectionState.CONNECTING
            verify(podState).bluetoothConnectionState = BluetoothConnectionState.CONNECTED
        }
        verify(podState).connectionAttempts = 1
    }

    /** The pod state gets the controller id only after the pairing, and the hello packet must carry it before. */
    @Test
    fun `during a pairing the hello packet has the id of the controller that pairs`() {
        whenever(podState.controllerId).thenReturn(null)
        val link = RecordingLink(mtu = 247)

        connection(link, pairingControllerId = PAIRING_CONTROLLER_ID).connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))

        assertThat(link.did).contains(hello(PAIRING_CONTROLLER_ID.toInt()))
    }

    @Test
    fun `with no controller id the hello packet is the default one`() {
        whenever(podState.controllerId).thenReturn(null)
        val link = RecordingLink(mtu = 247)

        connection(link).connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))

        assertThat(link.did).contains(hello(DashBleManager.CONTROLLER_ID))
    }

    /** As the old code: it logged an MTU below 247 and went on. */
    @Test
    fun `an MTU that stays small does not end the connect`() {
        whenever(podState.controllerId).thenReturn(CONTROLLER_ID)
        val link = RecordingLink(mtu = 23)
        val connection = connection(link)

        connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))

        assertThat(link.did).containsExactly("mtu 512", hello(CONTROLLER_ID.toInt()), "subscribe CMD AUTO", "subscribe DATA AUTO").inOrder()
        assertThat(connection.connectionState()).isEqualTo(Connected)
    }

    @Test
    fun `a pod that does not answer ends the connect, and the pod state says disconnected`() {
        val connection = connection(link = null)

        val failure = assertThrows(FailedToConnectException::class.java) { connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS)) }

        assertThat(failure).hasMessageThat().isEqualTo("Failed to connect: $ADDRESS")
        assertThat(connection.connectionState()).isEqualTo(NotConnected)
        assertThat(connection.msgIO).isNull()
        verify(podState).bluetoothConnectionState = BluetoothConnectionState.DISCONNECTED
    }

    @Test
    fun `a disconnect closes the link and the pod state says disconnected`() {
        whenever(podState.controllerId).thenReturn(CONTROLLER_ID)
        val link = RecordingLink(mtu = 247)
        val connection = connection(link)
        connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))

        connection.disconnect(false)

        assertThat(link.did).contains("close")
        assertThat(connection.connectionState()).isEqualTo(NotConnected)
        assertThat(connection.msgIO).isNull()
        verify(podState).bluetoothConnectionState = BluetoothConnectionState.DISCONNECTED
    }

    private companion object {

        const val ADDRESS = "AA:AA:AA:AA:AA:05"
        const val TIMEOUT_MS = 5_000L
        const val CONTROLLER_ID = 0x0E0E0E00L
        const val PAIRING_CONTROLLER_ID = 0x0A0B0C00L

        val SERVICE: BleUuid = BleUuid.of(BluetoothServiceUuids.SERVICE_UUID)
        val CMD = CharacteristicId(SERVICE, BleUuid.of(BluetoothServiceUuids.COMMAND_CHARACTERISTIC_UUID))
        val DATA = CharacteristicId(SERVICE, BleUuid.of(BluetoothServiceUuids.O5_DATA_CHARACTERISTIC_UUID))

        /** The value 46 a real pod reports for CMD, and the value 22 for DATA. */
        val CMD_PROPERTIES = setOf(CharacteristicProperty.READ, CharacteristicProperty.WRITE, CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.INDICATE)
        val DATA_PROPERTIES = setOf(CharacteristicProperty.READ, CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.NOTIFY)
    }
}
