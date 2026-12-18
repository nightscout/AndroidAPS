package app.aaps.pump.omnipod.common.bledriver.comm.central

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.comm.OmnipodDashBleManagerImpl
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandHello
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.session.Connected
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.NotConnected
import app.aaps.pump.omnipod.common.bledriver.comm.session.StopConnecting
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager.BluetoothConnectionState
import app.aaps.pump.omnipod.common.bledriver.pod.util.BluetoothServiceUuids
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * The Bluetooth link of the Dash driver, [DashCentralConnection], against a device of a central with no radio: what it
 * opens, writes and closes, and what it writes to the pod state, which is where the driver and the command queue read
 * whether the link is up.
 *
 * The device here only keeps what the phone did to it. The real pod side is in `DashEmulatorLinkTest`.
 */
class DashCentralConnectionTest {

    private val logger = AAPSLoggerTest()
    private val podState = mock<OmnipodDashPodStateManager>()
    private val central = EmulatedBleCentral(logger)

    /** A pod that keeps what the phone did. Its two characteristics are those of a real Dash pod (firmware 4.10.0). */
    private class RecordingPod(withData: Boolean = true, private val linksWithNoServices: Int = 0) : EmulatedPeripheral {

        val did = CopyOnWriteArrayList<String>()
        @Volatile var answers = true
        @Volatile var link: PeripheralLink? = null
        private val linksOpened = AtomicInteger()
        private val ownServices = GattServices(if (withData) mapOf(CMD to PROPERTIES, DATA to PROPERTIES) else mapOf(CMD to PROPERTIES))

        override val device = DeviceId(ADDRESS)

        /** The central reads this once for each link it opens. The first links can come up with no services. */
        override val services: GattServices
            get() = if (linksOpened.getAndIncrement() < linksWithNoServices) GattServices(emptyMap()) else ownServices

        override fun advertisement(): Advertisement? = null

        override suspend fun onConnect(link: PeripheralLink): Boolean {
            if (answers) this.link = link
            return answers
        }

        override suspend fun onSubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit> {
            did += "subscribe ${name(characteristic)}"
            return BleResult.Ok(Unit)
        }

        override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit> {
            did += "write ${name(characteristic)} $type ${data.toHex()}"
            return BleResult.Ok(Unit)
        }

        override fun onDisconnect(link: PeripheralLink) {
            did += "disconnect"
        }

        private fun name(characteristic: CharacteristicId) = if (characteristic == CMD) "CMD" else "DATA"
    }

    private fun connection(pod: RecordingPod): BleConnection {
        central.add(pod)
        return DashCentralConnectionFactory(central, logger, mock<Config>(), podState).createConnection(ADDRESS)
    }

    private fun awaitTrue(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "Not in 5 s: $what" }
            Thread.sleep(10)
        }
    }

    @Test
    fun `a connect sends the hello packet and then subscribes to CMD and to DATA`() {
        val pod = RecordingPod()
        val connection = connection(pod)

        connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))

        val hello = BleCommandHello(OmnipodDashBleManagerImpl.CONTROLLER_ID).data.toHex()
        assertThat(pod.did).containsExactly("write CMD WITHOUT_RESPONSE $hello", "subscribe CMD", "subscribe DATA").inOrder()
        assertThat(connection.connectionState()).isEqualTo(Connected)
        assertThat(connection.msgIO).isNotNull()
        inOrder(podState) {
            verify(podState).bluetoothConnectionState = BluetoothConnectionState.CONNECTING
            verify(podState).bluetoothConnectionState = BluetoothConnectionState.CONNECTED
        }
        verify(podState).connectionAttempts = 1
    }

    @Test
    fun `a pod that does not answer ends the connect after its time`() {
        val pod = RecordingPod().apply { answers = false }
        val connection = connection(pod)

        val failure = assertThrows(FailedToConnectException::class.java) { connection.connect(ConnectionWaitCondition(timeoutMs = 200L)) }

        // The user reads this text, so it is the text of the old link. Why the connect failed is in the log only.
        assertThat(failure).hasMessageThat().isEqualTo("Failed to connect: $ADDRESS")
        assertThat(connection.connectionState()).isEqualTo(NotConnected)
        assertThat(connection.msgIO).isNull()
        verify(podState).bluetoothConnectionState = BluetoothConnectionState.DISCONNECTED
    }

    @Test
    fun `a stop ends a connect that waits`() {
        val pod = RecordingPod().apply { answers = false }
        val connection = connection(pod)
        val stop = StopConnecting()
        thread {
            Thread.sleep(100)
            stop.stop()
        }

        val started = System.currentTimeMillis()
        val ended = assertThrows(ConnectException::class.java) { connection.connect(ConnectionWaitCondition(stopConnection = stop)) }

        assertThat(ended).hasMessageThat().isEqualTo("stopConnecting called")
        // Far below the 30 s a connect waits by itself.
        assertThat(System.currentTimeMillis() - started).isLessThan(5_000L)
        verify(podState).bluetoothConnectionState = BluetoothConnectionState.DISCONNECTED
    }

    @Test
    fun `a disconnect closes the link`() {
        val pod = RecordingPod()
        val connection = connection(pod)
        connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))

        connection.disconnect(false)

        assertThat(connection.connectionState()).isEqualTo(NotConnected)
        assertThat(connection.msgIO).isNull()
        assertThat(connection.session).isNull()
        awaitTrue("the pod saw the disconnect") { "disconnect" in pod.did }
        verify(podState).bluetoothConnectionState = BluetoothConnectionState.DISCONNECTED
    }

    @Test
    fun `a link the pod drops is reported as disconnected`() {
        val pod = RecordingPod()
        val connection = connection(pod)
        connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))

        pod.link!!.drop()

        assertThat(connection.connectionState()).isEqualTo(NotConnected)
        awaitTrue("the connection dropped its message channel") { connection.msgIO == null }
        verify(podState, timeout(TIMEOUT_MS)).bluetoothConnectionState = BluetoothConnectionState.DISCONNECTED
    }

    @Test
    fun `the end of an old link does not close a new one`() {
        val pod = RecordingPod()
        val connection = connection(pod)
        connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))
        val old = pod.link!!

        old.drop()
        connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))
        // Time for the end of the old link to arrive.
        Thread.sleep(300)

        assertThat(pod.link).isNotSameInstanceAs(old)
        assertThat(connection.connectionState()).isEqualTo(Connected)
        assertThat(connection.msgIO).isNotNull()
    }

    @Test
    fun `each connect makes a new link`() {
        val pod = RecordingPod()
        val connection = connection(pod)
        connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))
        val first = pod.link

        connection.disconnect(false)
        connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))

        assertThat(pod.link).isNotSameInstanceAs(first)
        assertThat(connection.connectionState()).isEqualTo(Connected)
    }

    @Test
    fun `a device without the DATA characteristic is refused`() {
        val pod = RecordingPod(withData = false)
        val connection = connection(pod)

        val refused = assertThrows(ConnectException::class.java) { connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS)) }

        assertThat(refused).hasMessageThat().contains("Characteristic not found")
        assertThat(pod.did.filter { it.startsWith("write") }).isEmpty()
    }

    /** Seen on a OnePlus 15 with a new pod (nightscout/AndroidAPS#5219): the second connect has the service. */
    @Test
    fun `a first link with no services is closed and the connect is made once more`() {
        val pod = RecordingPod(linksWithNoServices = 1)
        val connection = connection(pod)

        connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS))

        assertThat(connection.connectionState()).isEqualTo(Connected)
        assertThat(connection.msgIO).isNotNull()
        awaitTrue("the pod saw the first link close") { "disconnect" in pod.did }
        assertThat(pod.did.filter { it.startsWith("write") }).hasSize(1)
        // One connect for the driver and the user, whatever it took.
        verify(podState).connectionAttempts = 1
    }

    @Test
    fun `two links with no services end the connect, and the link is closed`() {
        val pod = RecordingPod(linksWithNoServices = 2)
        val connection = connection(pod)

        val refused = assertThrows(ConnectException::class.java) { connection.connect(ConnectionWaitCondition(timeoutMs = TIMEOUT_MS)) }

        assertThat(refused).hasMessageThat().contains("Characteristic not found")
        assertThat(connection.connectionState()).isEqualTo(NotConnected)
        assertThat(connection.msgIO).isNull()
        awaitTrue("the pod saw both links close") { pod.did.count { it == "disconnect" } == 2 }
        assertThat(pod.did.filter { it.startsWith("write") }).isEmpty()
        verify(podState).bluetoothConnectionState = BluetoothConnectionState.DISCONNECTED
    }

    private companion object {

        const val ADDRESS = "AA:AA:AA:AA:AA:01"
        const val TIMEOUT_MS = 5_000L

        val SERVICE: BleUuid = BleUuid.of(BluetoothServiceUuids.SERVICE_UUID)
        val CMD = CharacteristicId(SERVICE, BleUuid.of(BluetoothServiceUuids.COMMAND_CHARACTERISTIC_UUID))
        val DATA = CharacteristicId(SERVICE, BleUuid.of(BluetoothServiceUuids.DASH_DATA_CHARACTERISTIC_UUID))
        val PROPERTIES = setOf(CharacteristicProperty.READ, CharacteristicProperty.WRITE, CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.INDICATE)
    }
}
