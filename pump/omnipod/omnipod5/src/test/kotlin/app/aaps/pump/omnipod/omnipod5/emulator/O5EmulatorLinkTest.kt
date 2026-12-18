package app.aaps.pump.omnipod.omnipod5.emulator

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.comm.PodEventSink
import app.aaps.pump.omnipod.common.bledriver.comm.session.Connected
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.NotConnected
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.MessageIOException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanException
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.DeactivateCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetStatusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetVersionCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBolusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ProgramReminder
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoActivationTimeResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoTriggeredAlertsResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5BleManagerImpl
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.central.O5CentralRadio
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.runPodOperation
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.security.SecureO5RegistrationStorage
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.InMemoryO5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.util.P256KeyGenerator
import app.aaps.pump.omnipod.omnipod5.di.O5EmulatedPod
import app.aaps.shared.tests.AAPSLoggerTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import kotlin.time.Duration.Companion.milliseconds

/**
 * The Omnipod 5 driver's real Bluetooth manager and its radio on Bluetooth version 2 ([O5CentralRadio]) against the
 * emulated pod, through a central with no radio: the scan, the larger MTU, the P-256 pairing with its encrypted
 * certificate messages, the EAP-AKA session, the AID setup commands, and plain and signed commands with their answers,
 * whose CRC and sequence number the driver checks. A wrong byte on either side fails here, on the JVM.
 */
class O5EmulatorLinkTest {

    private val aapsLogger = AAPSLoggerTest()
    private val config: Config = mock()
    private val p256KeyGenerator = P256KeyGenerator()

    private lateinit var podState: InMemoryO5PodStateManager
    private lateinit var pod: PodEmulatorPeripheral
    private lateinit var manager: O5BleManagerImpl
    private var sequence = 0

    @BeforeEach
    fun setUp() {
        podState = InMemoryO5PodStateManager()
        // The central of the app's emulator mode: its one device is the emulated pod.
        val central = O5EmulatedPod.central(aapsLogger, config, PumpEmulators(), p256KeyGenerator)
        pod = central.devices.single() as PodEmulatorPeripheral
        // The preferences are a mock: bonding is off, as it is by default.
        val radio = O5CentralRadio(central, aapsLogger, config, mock<Preferences>(), podState, p256KeyGenerator, scanDuration = SCAN_DURATION)
        manager = O5BleManagerImpl(aapsLogger, podState, config, radio, mock<SecureO5RegistrationStorage>(), p256KeyGenerator)
    }

    @Test
    fun `the driver pairs a new pod and both sides hold the same key`() {
        val events = events { manager.pairNewPod(it) }

        assertTrue(events.any { it is PodEvent.Paired })
        assertEquals(PodEvent.Connected, events.last())
        assertNotNull(podState.ltk)
        assertTrue(podState.ltk!!.contentEquals(pod.emulator.state.ltk))
        assertEquals(pod.emulator.state.address, podState.bluetoothAddress)
        assertEquals(Connected, manager.getStatus())
        assertEquals(O5PodStateManager.BluetoothConnectionState.CONNECTED, podState.bluetoothConnectionState)
    }

    @Test
    fun `a paired pod is not found by a scan for a new pod`() {
        events { manager.pairNewPod(it) }
        manager.disconnect(true)
        // As after "Discard Pod": the driver has no pod, but the pod is still paired with its controller.
        podState.reset()

        val error = errorOf { manager.pairNewPod(it) }
        assertTrue(error is ScanException && error.message == "No pairable OMNIPOD_5 pod found", "$error")
    }

    @Test
    fun `a pod out of range cannot be connected until it is back`() {
        events { manager.pairNewPod(it) }
        manager.disconnect(false)
        assertTrue(pod.setOutOfRange(true))

        assertTrue(errorOf { connect(SHORT_CONNECT_TIMEOUT_MS, it) } is FailedToConnectException)
        assertEquals(O5PodStateManager.BluetoothConnectionState.DISCONNECTED, podState.bluetoothConnectionState)

        assertTrue(pod.setOutOfRange(false))
        events { connect(CONNECT_TIMEOUT_MS, it) }
        assertTrue(send(status(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)) is DefaultStatusResponse)
    }

    @Test
    fun `the AID setup commands and a plain command get their answers`() {
        events { manager.pairNewPod(it) }

        val version = send(GetVersionCommand.Builder().setSequenceNumber(next()).setUniqueId(GetVersionCommand.DEFAULT_UNIQUE_ID).build())
        assertEquals(PodStatus.FILLED, (version as VersionResponse).podStatus)
        assertEquals(5, version.productId.toInt())
        manager.sendAidSetupCommands()
        assertTrue(send(status(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)) is DefaultStatusResponse)
    }

    @Test
    fun `a signed insulin command is taken by the pod`() {
        events { manager.pairNewPod(it) }

        val answer = send(
            ProgramBolusCommand.Builder().setUniqueId(podId()).setSequenceNumber(next()).setNonce(NONCE)
                .setNumberOfUnits(2.6).setDelayBetweenPulsesInEighthSeconds(8)
                .setProgramReminder(ProgramReminder(atStart = false, atEnd = false, atInterval = 0)).build()
        )
        assertTrue(answer is DefaultStatusResponse)
        assertNotNull(pod.emulator.state.bolus)
    }

    @Test
    fun `the two status pages only the Omnipod 5 driver asks for are answered`() {
        events { manager.pairNewPod(it) }

        assertTrue(send(status(ResponseType.StatusResponseType.STATUS_RESPONSE_PAGE_1)) is PodInfoTriggeredAlertsResponse)
        assertTrue(send(status(ResponseType.StatusResponseType.STATUS_RESPONSE_PAGE_5)) is PodInfoActivationTimeResponse)
    }

    @Test
    fun `the open link returns a rejection for an alarm status read after deactivation`() {
        events { manager.pairNewPod(it) }

        val answer = send(DeactivateCommand.Builder().setUniqueId(podId()).setSequenceNumber(next()).setNonce(NONCE).build())
        assertEquals(PodStatus.DEACTIVATED, (answer as DefaultStatusResponse).podStatus)
        assertEquals(Connected, manager.getStatus())

        val error = errorOf { manager.sendCommand(status(ResponseType.StatusResponseType.ALARM_STATUS), Response::class, it) }
        assertTrue(
            error is MessageIOException &&
                error.message.orEmpty().contains("nakErrorType=ILLEGAL_CMD_STATE") &&
                error.message.orEmpty().contains("podStatus=DEACTIVATED"),
            "$error"
        )
    }

    @Test
    fun `after a broken link the next connect makes a new session`() {
        events { manager.pairNewPod(it) }

        assertTrue(pod.breakLink())
        assertEquals(NotConnected, manager.getStatus())
        // The connection learns of the end of its link a moment later, and writes it to the pod state then.
        awaitTrue("the pod state says disconnected") { podState.bluetoothConnectionState == O5PodStateManager.BluetoothConnectionState.DISCONNECTED }

        events { connect(CONNECT_TIMEOUT_MS, it) }
        assertTrue(send(status(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)) is DefaultStatusResponse)
    }

    private fun awaitTrue(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + CONNECT_TIMEOUT_MS
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "Not in $CONNECT_TIMEOUT_MS ms: $what" }
            Thread.sleep(10)
        }
    }

    private fun next(): Short = (sequence++ and 0x0f).toShort()

    private fun podId(): Int = requireNotNull(podState.podId).toInt()

    private fun status(page: ResponseType.StatusResponseType) =
        GetStatusCommand.Builder().setUniqueId(podId()).setSequenceNumber(next()).setStatusResponseType(page).build()

    private fun send(command: Command): Response =
        events { manager.sendCommand(command, Response::class, it) }
            .filterIsInstance<PodEvent.ResponseReceived>().single().response

    /** Runs one operation of the link to its end and gives its events. Its error is thrown. */
    private fun events(operation: (PodEventSink) -> Unit): List<PodEvent> {
        val events = mutableListOf<PodEvent>()
        runPodOperation(onEvent = { events += it }, operation = operation)
        return events
    }

    /** Runs one operation of the link to its end and gives its error, or null when it did not fail. */
    private fun errorOf(operation: (PodEventSink) -> Unit): Throwable? = runCatching { events(operation) }.exceptionOrNull()

    private fun connect(timeoutMs: Long, events: PodEventSink) = manager.connect(ConnectionWaitCondition(timeoutMs = timeoutMs), events)

    private companion object {

        const val NONCE = 1229869870
        const val CONNECT_TIMEOUT_MS = 5_000L
        const val SHORT_CONNECT_TIMEOUT_MS = 300L

        /** The real scan listens for 5 s. */
        val SCAN_DURATION = 200.milliseconds
    }
}
