package app.aaps.pump.omnipod.omnipod5.emulator

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.utils.crypto.EcdsaP256
import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.comm.Ids
import app.aaps.pump.omnipod.common.bledriver.comm.PodEventSink
import app.aaps.pump.omnipod.common.bledriver.comm.central.CentralBleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.central.LinkCmdIO
import app.aaps.pump.omnipod.common.bledriver.comm.endecrypt.EnDecrypt
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.MessageIOException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanException
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageIO
import app.aaps.pump.omnipod.common.bledriver.comm.session.Connected
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.NotConnected
import app.aaps.pump.omnipod.common.bledriver.comm.session.Session
import app.aaps.pump.omnipod.common.bledriver.comm.session.SessionKeys
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.DeactivateCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetStatusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetVersionCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBolusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ProgramReminder
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoActivationTimeResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoTriggeredAlertsResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral
import app.aaps.pump.omnipod.omnipod5.Omnipod5Options
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5BleManagerImpl
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5IdRotation
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5Radio
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.central.O5CentralConnection
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.central.O5CentralRadio
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5RegistrationData
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.runPodOperation
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.security.SecureO5RegistrationStorage
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.InMemoryO5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.di.O5RadioBindings
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import app.aaps.shared.tests.AAPSLoggerTest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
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

    private val preferences: Preferences = mock()

    /** The text of the emulated pod in the preferences. */
    @Volatile private var savedPod: String? = null

    private lateinit var podState: InMemoryO5PodStateManager
    private lateinit var central: EmulatedBleCentral
    private lateinit var pod: PodEmulatorPeripheral
    private lateinit var manager: O5BleManagerImpl

    /** The next connections of the driver sign no command. */
    private var signNothing = false
    private var sequence = 0

    @BeforeEach
    fun setUp() {
        whenever(config.isEnabled(Omnipod5Options.EMULATE_OMNIPOD_5)).thenReturn(true)
        whenever(preferences.getIfExists(O5StringNonPreferenceKey.EmulatedPod)).thenAnswer { savedPod }
        whenever(preferences.put(eq(O5StringNonPreferenceKey.EmulatedPod), any())).thenAnswer {
            savedPod = it.getArgument(1)
            Unit
        }
        podState = InMemoryO5PodStateManager()
        startApp()
    }

    /** The driver as a new process of the app makes it. Only the preferences and the pod state are as before. */
    private fun startApp() {
        // The central of the app's emulator mode: its one device is the emulated pod.
        central = O5RadioBindings.provideCentral(config, aapsLogger, PumpEmulators(), preferences, podState, mock<BleCentral>()) as EmulatedBleCentral
        pod = central.devices.single() as PodEmulatorPeripheral
        val o5Radio = O5CentralRadio(central, aapsLogger, config, podState, scanDuration = SCAN_DURATION)
        val radio = object : O5Radio by o5Radio {
            override fun createConnection(podAddress: String, controllerId: Long?): BleConnection =
                if (signNothing) UnsignedConnection(DeviceId(podAddress)) else o5Radio.createConnection(podAddress, controllerId)
        }
        manager = O5BleManagerImpl(aapsLogger, podState, config, radio, mock<SecureO5RegistrationStorage>())
    }

    /**
     * The pod side of a link that is up holds three threads until the link ends. The threads are shared by all tests of
     * the process, so some twenty pods left connected take them all, and the next connect then waits for ever.
     */
    @AfterEach
    fun endTheLink() {
        pod.breakLink()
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
    fun `a pod whose address came from another phone is found again`() {
        val address = pairAndMoveToAnotherPhone()

        val events = events { connect(CONNECT_TIMEOUT_MS, it) }

        assertEquals(PodEvent.Connected, events.last())
        assertEquals(address, podState.bluetoothAddress)
        assertTrue(send(status(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)) is DefaultStatusResponse)
        // The next connect needs no scan.
        manager.disconnect(false)
        assertTrue(events { connect(CONNECT_TIMEOUT_MS, it) }.any { it is PodEvent.BluetoothConnected && it.bluetoothAddress == address })
    }

    @Test
    fun `a moved pod out of range is found when it is back`() {
        val address = pairAndMoveToAnotherPhone()
        assertTrue(pod.setOutOfRange(true))

        val error = errorOf { connect(SHORT_CONNECT_TIMEOUT_MS, it) }
        assertTrue(error is ScanException && error.message == "The paired OMNIPOD_5 pod was not found", "$error")
        assertEquals(ADDRESS_ON_THE_OLD_PHONE, podState.bluetoothAddress)

        assertTrue(pod.setOutOfRange(false))
        events { connect(CONNECT_TIMEOUT_MS, it) }
        assertEquals(address, podState.bluetoothAddress)
    }

    @Test
    fun `a pod that does not have our key is not taken for ours`() {
        pairAndMoveToAnotherPhone()
        pod.emulator.state.ltk = ByteArray(16) { 0x55 }

        assertNotNull(errorOf { connect(CONNECT_TIMEOUT_MS, it) })

        assertEquals(ADDRESS_ON_THE_OLD_PHONE, podState.bluetoothAddress)
        assertEquals(NotConnected, manager.getStatus())
    }

    /** As after a settings import on another phone: the pod runs, and its stored address means nothing here. Returns the address that works here. */
    private fun pairAndMoveToAnotherPhone(): String {
        events { manager.pairNewPod(it) }
        manager.closeLink()
        val address = requireNotNull(podState.bluetoothAddress)
        podState.bluetoothAddress = ADDRESS_ON_THE_OLD_PHONE
        central.isKnown = { it != DeviceId(ADDRESS_ON_THE_OLD_PHONE) }
        return address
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

        assertTrue(send(bolus()) is DefaultStatusResponse)
        assertNotNull(pod.emulator.state.bolus)
    }

    @Test
    fun `the pod closes the link after an insulin command signed with another key, and does nothing`() {
        events { manager.pairNewPod(it) }
        val credentials = requireNotNull(O5RegistrationData.get(controllerId()))
        try {
            val other = EcdsaP256.generate()
            O5RegistrationData.install(
                credentials.copy(privateKeyHex = other.privateKey.toHex(), publicKeyHex = other.publicKey.toHex()),
                O5RegistrationData.O5RegistrationSource.BUILT_IN
            )
            reconnect()

            val error = errorOf { manager.sendCommand(bolus(), Response::class, it) }

            assertPodClosedTheLink(error)
        } finally {
            O5RegistrationData.install(credentials, O5RegistrationData.O5RegistrationSource.BUILT_IN)
        }
    }

    @Test
    fun `the pod closes the link after an insulin command with no signature, and does nothing`() {
        events { manager.pairNewPod(it) }
        // The driver makes a new connection only after it closed the old one.
        manager.closeLink()
        signNothing = true
        events { connect(CONNECT_TIMEOUT_MS, it) }

        assertPodClosedTheLink(errorOf { manager.sendCommand(bolus(), Response::class, it) })
    }

    /**
     * As a real pod (firmware 9.0.2, 2026-12-31): it confirms no message and gives no answer, it has no fault, and the next
     * connection is a normal one.
     */
    private fun assertPodClosedTheLink(error: Throwable?) {
        assertTrue(error is MessageIOException && !error.message.orEmpty().contains("NakResponse"), "$error")
        awaitTrue("the link is down") { manager.getStatus() == NotConnected }
        assertNull(pod.emulator.state.bolus)
        assertEquals(0, pod.emulator.state.alarmType)
        awaitTrue("the pod state says disconnected") { podState.bluetoothConnectionState == O5PodStateManager.BluetoothConnectionState.DISCONNECTED }
        events { connect(CONNECT_TIMEOUT_MS, it) }
        assertTrue(send(status(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)) is DefaultStatusResponse)
    }

    /** The user can have credentials of their own on a phone with the emulator. The driver then may pair with them. */
    @Test
    fun `a pod that is paired with other credentials takes a signed command`() = withOnlyOtherCredentials {
        events { manager.pairNewPod(it) }

        assertEquals(OTHER_CONTROLLER_ID, controllerId())
        assertTrue(send(bolus()) is DefaultStatusResponse)
        assertNotNull(pod.emulator.state.bolus)
    }

    /**
     * The user stopped the emulator and activates a real pod. The driver still knows the controller id of the emulated pod
     * before it, but the made-up key is gone.
     */
    @Test
    fun `the driver does not use the made-up controller again when its key is gone`() {
        val madeUp = O5RegistrationData.allValues.first().controllerId
        podState.controllerId = madeUp
        podState.nextPodId = O5IdRotation.nextPodId(O5IdRotation.firstPodId(madeUp))

        withOnlyOtherCredentials {
            events { manager.pairNewPod(it) }

            assertEquals(OTHER_CONTROLLER_ID, controllerId())
            assertEquals(O5IdRotation.firstPodId(OTHER_CONTROLLER_ID), podState.podId)
        }
    }

    /** The driver picks credentials at random. In [test] only those of [OTHER_CONTROLLER_ID] are there. */
    private fun withOnlyOtherCredentials(test: () -> Unit) {
        val keys = EcdsaP256.generate()
        val madeUp = O5RegistrationData.allValues
        O5RegistrationData.install(
            O5RegistrationData(OTHER_CONTROLLER_ID, keys.privateKey.toHex(), keys.publicKey.toHex(), intermediateCABase64 = "", tlsCertificateBase64 = ""),
            O5RegistrationData.O5RegistrationSource.IMPORTED
        )
        madeUp.forEach { O5RegistrationData.remove(it.controllerId) }
        try {
            test()
        } finally {
            O5RegistrationData.remove(OTHER_CONTROLLER_ID)
            madeUp.forEach { O5RegistrationData.install(it, O5RegistrationData.O5RegistrationSource.BUILT_IN) }
        }
    }

    /** The credentials are in memory only, so an app start makes them again. The pod keeps the public key from its pairing. */
    @Test
    fun `a pod that lives on takes a signed command after an app start`() {
        events { manager.pairNewPod(it) }
        val before = pod.emulator
        assertTrue(pod.breakLink())
        O5RegistrationData.remove(controllerId())

        startApp()
        events { connect(CONNECT_TIMEOUT_MS, it) }

        assertNotSame(before, pod.emulator)
        assertEquals(before.state.address, pod.emulator.state.address)
        assertTrue(send(bolus()) is DefaultStatusResponse)
        assertNotNull(pod.emulator.state.bolus)
    }

    @Test
    fun `a bolus that runs during an app start goes on`() {
        events { manager.pairNewPod(it) }
        send(bolus())
        val startedAt = requireNotNull(pod.emulator.state.bolus).startedAt
        assertTrue(pod.breakLink())

        startApp()
        events { connect(CONNECT_TIMEOUT_MS, it) }

        assertTrue(send(status(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)) is DefaultStatusResponse)
        assertEquals(startedAt, pod.emulator.state.bolus?.startedAt)
    }

    @Test
    fun `an app start after the driver forgot its pod gives a new pod`() {
        events { manager.pairNewPod(it) }
        val old = pod.emulator.state.address
        assertTrue(pod.breakLink())
        podState.reset()

        startApp()

        assertNotEquals(old, pod.emulator.state.address)
        events { manager.pairNewPod(it) }
        assertEquals(pod.emulator.state.address, podState.bluetoothAddress)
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

        reconnect()
        assertTrue(send(status(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)) is DefaultStatusResponse)
    }

    private fun reconnect() {
        assertTrue(pod.breakLink())
        assertEquals(NotConnected, manager.getStatus())
        // The connection learns of the end of its link a moment later, and writes it to the pod state then.
        awaitTrue("the pod state says disconnected") { podState.bluetoothConnectionState == O5PodStateManager.BluetoothConnectionState.DISCONNECTED }
        events { connect(CONNECT_TIMEOUT_MS, it) }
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

    private fun controllerId(): Long = requireNotNull(podState.controllerId)

    private fun bolus() =
        ProgramBolusCommand.Builder().setUniqueId(podId()).setSequenceNumber(next()).setNonce(NONCE)
            .setNumberOfUnits(2.6).setDelayBetweenPulsesInEighthSeconds(8)
            .setProgramReminder(ProgramReminder(atStart = false, atEnd = false, atInterval = 0)).build()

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

    /** The connection of the driver, but its session signs no command. */
    private inner class UnsignedConnection(device: DeviceId) : CentralBleConnection(central, device, aapsLogger, config) {

        override val podType = PodType.OMNIPOD_5

        override fun recordConnectionAttempt() = Unit

        override fun updateConnectionState(state: LifecycleState) {
            podState.bluetoothConnectionState = O5PodStateManager.BluetoothConnectionState.valueOf(state.name)
        }

        override fun prepareLink(link: BleLink) {
            runBlocking { link.requestMtu(O5CentralConnection.REQUESTED_MTU) }
        }

        override fun hello(cmdIO: LinkCmdIO) {
            cmdIO.hello(controllerId().toInt())
        }

        override fun createSession(messageIO: MessageIO, ids: Ids, keys: SessionKeys, enDecrypt: EnDecrypt) =
            Session(aapsLogger, messageIO, ids, sessionKeys = keys, enDecrypt = enDecrypt)
    }

    private companion object {

        const val NONCE = 1229869870

        /** Not the id of a real controller. */
        const val OTHER_CONTROLLER_ID = 0x0E0E0F00L
        const val ADDRESS_ON_THE_OLD_PHONE = "11111111-2222-3333-4444-555555555555"
        const val CONNECT_TIMEOUT_MS = 5_000L
        const val SHORT_CONNECT_TIMEOUT_MS = 300L

        /** The real scan listens for 5 s. */
        val SCAN_DURATION = 200.milliseconds
    }
}
