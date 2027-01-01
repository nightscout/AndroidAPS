package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.ClientControlActionDispatcher
import app.aaps.core.interfaces.clientcontrol.FailureReason
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.scenes.ClientControlSendResult
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.clientcontrol.AckEnvelope
import app.aaps.core.nssdk.localmodel.clientcontrol.AckPhase
import app.aaps.core.nssdk.localmodel.clientcontrol.AckStatus
import app.aaps.core.nssdk.localmodel.clientcontrol.ClientControlMessage
import app.aaps.core.nssdk.localmodel.clientcontrol.MasterPairing
import app.aaps.core.nssdk.localmodel.clientcontrol.PongPayload
import app.aaps.core.nssdk.localmodel.clientcontrol.ProgressEnvelope
import app.aaps.core.nssdk.localmodel.clientcontrol.ProgressPhase
import app.aaps.core.nssdk.utils.ClientControlCrypto
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.argThat
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Tests the client-side round-trip coordinator: the channelFlow that turns a published command into a
 * Sending → MasterExecuting → terminal stream by matching the master's signed ACK on `commandCounter`,
 * with timeout, masterReachable early-abort, poll fallback, and single-in-flight.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ClientControlRoundTripTest {

    @Mock private lateinit var publisher: ClientControlPublisher
    @Mock private lateinit var pairingRepository: ClientPairingRepository
    @Mock private lateinit var nsClientV3Plugin: NSClientV3Plugin
    @Mock private lateinit var nsAndroidClient: NSAndroidClient
    @Mock private lateinit var nsClientRepository: NSClientRepository
    @Mock private lateinit var config: Config
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var alerts: Alerts
    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var bolusProgressData: BolusProgressData
    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var masterDocVerifier: MasterDocVerifier

    private val now = 1_700_000_000_000L
    private val counter = 5L
    private val clientId = "client-1"
    private val secret = ByteArray(32) { 0x17 }
    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var reachable: MutableStateFlow<Boolean>
    private val active = MutableStateFlow<List<Alert>>(emptyList())
    private val wsConnected = MutableStateFlow(true)
    private lateinit var sut: ClientControlRoundTrip

    // Scope injected into the SUT — cancelled in tearDown() so the progress-stall watchdog (a delayed
    // coroutine armed on an Active progress frame) can't fire after the test and touch a cleared mock.
    private lateinit var appScope: CoroutineScope

    @AfterEach
    fun tearDown() {
        if (::appScope.isInitialized) appScope.cancel()
    }

    // Any command exercises the round-trip mechanics; SceneStop is a simple parameterized survivor.
    private val cmd = ClientControlActionDispatcher.Command.SceneStop(triggerChain = false)

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        reachable = MutableStateFlow(true)
        whenever(dateUtil.now()).thenReturn(now)
        runBlocking { whenever(pairingRepository.currentPairing()).thenReturn(MasterPairing(masterInstallId = "m", clientId = clientId, masterSecretEnc = "enc")) }
        runBlocking { whenever(pairingRepository.verificationSecrets()).thenReturn(listOf(secret)) }
        whenever(nsClientV3Plugin.masterReachable).thenReturn(reachable)
        whenever(nsClientV3Plugin.wsConnectedFlow).thenReturn(wsConnected)
        whenever(nsClientV3Plugin.nsAndroidClient).thenReturn(nsAndroidClient)
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(alerts.active).thenReturn(active)
        whenever(bolusProgressData.state).thenReturn(MutableStateFlow(null))
        appScope = CoroutineScope(Dispatchers.Unconfined)
        sut = ClientControlRoundTrip(publisher, pairingRepository, { nsClientV3Plugin }, nsClientRepository, config, dateUtil, alerts, rh, bolusProgressData, aapsLogger, masterDocVerifier, appScope)
    }

    @Test
    fun onAckDoc_deliveryFailed_raisesTheBolusFailedAlarm() = runTest {
        // A late Delivery/Failed ack (an async bolus failure the master relays after its Done ack) → the alarm.
        // The master-authored payload (title + pump detail) is shown as-is — not re-prefixed with the title.
        sut.onAckDoc(ackDoc(AckPhase.Delivery, AckStatus.Failed, reason = "ExecutionFailed", payload = "Treatment delivery error\npump fault"))

        val captor = argumentCaptor<Alert>()
        verify(alerts).raise(captor.capture())
        val alert = captor.firstValue
        assertThat(alert.kind).isEqualTo(CoreAlert.BOLUS_FAILED)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.EVENT)
        assertThat(alert.sound).isEqualTo(AlarmSound.BOLUS_ERROR)
        assertThat(alert.text).isEqualTo(TextRef.Literal("Treatment delivery error\npump fault"))
    }

    /** A bolus the master dropped on purpose (a settings import) did not fail on the pump: one chime, not the alarm. */
    @Test
    fun onAckDoc_deliveryCancelled_raisesTheCancelledWarning() = runTest {
        sut.onAckDoc(ackDoc(AckPhase.Delivery, AckStatus.Failed, reason = FailureReason.Cancelled.name, payload = "No insulin given"))

        val captor = argumentCaptor<Alert>()
        verify(alerts).raise(captor.capture())
        assertThat(captor.firstValue.kind).isEqualTo(CoreAlert.BOLUS_CANCELLED)
        assertThat(captor.firstValue.severity).isEqualTo(AlertSeverity.WARNING)
    }

    /** A pong signed with the pairing secret carries the master's key for its settings docs: the client keeps it. */
    @Test
    fun onAckDoc_pongWithTheSigningKey_keepsTheKey() = runTest {
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok, payload = json.encodeToString(PongPayload.serializer(), PongPayload(signingKey = "master-key"))))

        verify(masterDocVerifier).keepKey("master-key")
    }

    /** The same key in an ACK the pairing secret did not sign is not the master's. */
    @Test
    fun onAckDoc_pongNotSignedByTheMaster_keepsNoKey() = runTest {
        val payload = json.encodeToString(PongPayload.serializer(), PongPayload(signingKey = "forged-key"))

        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok, payload = payload, signSecret = ByteArray(32) { 0x42 }))

        verify(masterDocVerifier, never()).keepKey(any())
    }

    /** Other payloads (a prepared bolus, a failure text) carry no key and are not taken for one. */
    @Test
    fun onAckDoc_otherPayload_keepsNoKey() = runTest {
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok, payload = "not json"))

        verify(masterDocVerifier, never()).keepKey(any())
    }

    // -- does the master still know this phone? ----------------------------------------------

    private suspend fun pingIsSent(ctr: Long? = counter) {
        whenever(publisher.publishTracked(eq(ClientControlMessage.Ping), any(), any()))
            .thenReturn(ClientControlPublisher.TrackedPublish(if (ctr == null) ClientControlSendResult.PublishFailed("HTTP 403", tokenRefused = true) else ClientControlSendResult.Success, ctr))
    }

    @Test
    fun masterAnswers_pongMeansYes() = runTest {
        pingIsSent()
        val answer = async { sut.masterAnswers() }
        runCurrent()
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok))

        assertThat(answer.await()).isTrue()
    }

    /** The probe pinged too, and the master answered only that later ping. It knows this phone all the same. */
    @Test
    fun masterAnswers_theAnswerToALaterMessageMeansYes() = runTest {
        pingIsSent()
        val answer = async { sut.masterAnswers() }
        runCurrent()
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok, ctr = counter + 1))

        assertThat(answer.await()).isTrue()
    }

    /** A master that does not know this phone does not answer at all. An answer from before the ping proves nothing. */
    @Test
    fun masterAnswers_silenceMeansNo() = runTest {
        pingIsSent()
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok, ctr = counter - 1))

        assertThat(sut.masterAnswers()).isFalse()
    }

    /** The websocket lost the answer: it is still in Nightscout. */
    @Test
    fun masterAnswers_readsAnAnswerTheWebsocketLost() = runTest {
        pingIsSent()
        whenever(nsAndroidClient.getSettings(ClientControlPublisher.IDENTIFIER_ACK_PREFIX + clientId))
            .thenReturn(NSAndroidClient.ReadResponse(code = 200, lastServerModified = null, values = ackDoc(AckPhase.Done, AckStatus.Ok)))

        assertThat(sut.masterAnswers()).isTrue()
    }

    @Test
    fun masterAnswers_isNotKnownWhenThePingWasNotSent() = runTest {
        pingIsSent(ctr = null)

        assertThat(sut.masterAnswers()).isNull()
    }

    @Test
    fun masterAnswers_isNotKnownWithoutTheWebsocket() = runTest {
        wsConnected.value = false
        assertThat(sut.masterAnswers()).isNull()
        verify(publisher, never()).publishTracked(any(), any(), any())

        // Lost while waiting.
        wsConnected.value = true
        pingIsSent()
        val answer = async { sut.masterAnswers() }
        runCurrent()
        wsConnected.value = false
        assertThat(answer.await()).isNull()
    }

    /** The master takes the counters in order, so a hello that is due must be signed and sent before the ping. */
    @Test
    fun masterAnswers_sendsADueHelloFirst() = runTest {
        whenever(pairingRepository.needsKeyExchange(any())).thenReturn(true)
        whenever(publisher.publishHello()).thenReturn(ClientControlSendResult.Success)
        pingIsSent()

        sut.masterAnswers()

        val order = inOrder(publisher)
        order.verify(publisher).publishHello()
        order.verify(publisher).publishTracked(eq(ClientControlMessage.Ping), any(), any())
    }

    @Test
    fun clientDismissingBolusFailedAlarm_relaysDismissToMaster() = runTest {
        whenever(publisher.publish(ClientControlMessage.DismissAlarm)).thenReturn(ClientControlSendResult.NotPaired)
        // The relayed alarm rings on the client, then the user answers it → one fire-and-forget DismissAlarm to the master.
        active.value = listOf(CoreAlert.BOLUS_FAILED.alert(AlertLifetime.EVENT, TextRef.Literal("x"), now))
        active.value = emptyList()

        verify(publisher).publish(ClientControlMessage.DismissAlarm)
    }

    @Test
    fun clientDismissingUnrelatedAlarm_doesNotRelay() = runTest {
        // Only the bolus-delivery-failure alarm relays; answering any other alert must NOT signal the master.
        active.value = listOf(CoreAlert.COMMAND_FAILED.alert(AlertLifetime.EVENT, TextRef.Literal("x"), now))
        active.value = emptyList()

        verify(publisher, never()).publish(ClientControlMessage.DismissAlarm)
    }

    @Test
    fun onProgressDoc_activePhase_startsAndUpdatesClientBolusProgress() = runTest {
        // A signed Active frame drives the client's OWN BolusProgressData → the existing dialog lights up.
        sut.onProgressDoc(progressDoc(ProgressPhase.Active, percent = 40, status = "Delivering 0.8U", insulin = 2.0, delivered = 0.8))

        verify(bolusProgressData).start(eq(2.0), eq(false), eq(false))
        verify(bolusProgressData).updateProgress(eq(40), eq(TextRef.Literal("Delivering 0.8U")), any<PumpInsulin>())
    }

    @Test
    fun onProgressDoc_completePhase_appliesTheLastValuesThenCompletesClientBolusProgress() = runTest {
        // The last Active frame may have been throttled away on the master, so the dialog must take
        // the delivered amount from the Complete frame, not end on the amount before
        sut.onProgressDoc(progressDoc(ProgressPhase.Complete, percent = 100, status = "Delivering 0.25U", insulin = 0.25, delivered = 0.25))

        verify(bolusProgressData).updateProgress(eq(100), eq(TextRef.Literal("Delivering 0.25U")), eq(PumpInsulin(0.25)))
        verify(bolusProgressData).completeAndAutoClear()
    }

    @Test
    fun onProgressDoc_clearedPhase_clearsClientBolusProgress() = runTest {
        sut.onProgressDoc(progressDoc(ProgressPhase.Cleared))
        verify(bolusProgressData).clear()
    }

    @Test
    fun onProgressDoc_forgedSignature_isIgnored() = runTest {
        sut.onProgressDoc(progressDoc(ProgressPhase.Active, percent = 50, signSecret = ByteArray(32) { 0x42 }))
        verify(bolusProgressData, never()).start(any<Double>(), any<Boolean>(), any<Boolean>())
    }

    @Test
    fun stopBolus_publishesStopBolusToMaster() = runTest {
        whenever(publisher.publish(ClientControlMessage.StopBolus)).thenReturn(ClientControlSendResult.NotPaired)
        sut.stopBolus()
        verify(publisher).publish(ClientControlMessage.StopBolus)
    }

    /** A signed master→client progress frame as the WS layer would hand it to onProgressDoc. */
    private suspend fun progressDoc(
        phase: ProgressPhase, percent: Int = 0, status: String = "", insulin: Double = 2.0,
        delivered: Double = 0.0, ts: Long = now, signSecret: ByteArray = secret
    ): JsonObject {
        val env = ClientControlCrypto.signProgress(
            signSecret,
            ProgressEnvelope(clientId, phase, insulin, percent, status, delivered, stopDeliveryEnabled = true, timestamp = ts, signature = "")
        )
        return buildJsonObject { put("progress", json.encodeToJsonElement(ProgressEnvelope.serializer(), env)) }
    }

    private suspend fun stubPublish(result: ClientControlSendResult, ctr: Long? = counter) {
        whenever(publisher.publishTracked(any(), any(), any())).thenReturn(ClientControlPublisher.TrackedPublish(result, ctr))
    }

    /** A signed ACK doc as the WS layer would hand it to onAckDoc. [signSecret] lets a test forge one. */
    private suspend fun ackDoc(phase: AckPhase, status: AckStatus, reason: String? = null, payload: String? = null, ctr: Long = counter, signSecret: ByteArray = secret): JsonObject {
        val ack = ClientControlCrypto.signAck(signSecret, AckEnvelope(clientId, ctr, phase, status, reason, payload, timestamp = now, signature = ""))
        return buildJsonObject { put("ack", json.encodeToJsonElement(AckEnvelope.serializer(), ack)) }
    }

    @Test
    fun successEmitsSendingMasterExecutingApplied() = runTest {
        stubPublish(ClientControlSendResult.Success)
        val out = mutableListOf<ActionProgress>()
        val job = launch { sut.dispatch(cmd).collect { out += it } }
        runCurrent() // Sending + publish + collectors subscribed, no time advanced (no timeout)
        sut.onAckDoc(ackDoc(AckPhase.Executing, AckStatus.Pending))
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok))
        runCurrent()
        job.join()
        assertThat(out).containsExactly(ActionProgress.Sending, ActionProgress.MasterExecuting, ActionProgress.Applied).inOrder()
    }

    @Test
    fun doneFailedEmitsRejectedWithReason() = runTest {
        stubPublish(ClientControlSendResult.Success)
        val out = mutableListOf<ActionProgress>()
        val job = launch { sut.dispatch(cmd).collect { out += it } }
        runCurrent()
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Failed, reason = FailureReason.NoActiveProfile.name))
        runCurrent()
        job.join()
        assertThat(out.last()).isEqualTo(ActionProgress.Rejected(FailureReason.NoActiveProfile))
    }

    @Test
    fun expiredAckEmitsRejected() = runTest {
        stubPublish(ClientControlSendResult.Success)
        val out = mutableListOf<ActionProgress>()
        val job = launch { sut.dispatch(cmd).collect { out += it } }
        runCurrent()
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Expired))
        runCurrent()
        job.join()
        assertThat(out.last()).isInstanceOf(ActionProgress.Rejected::class.java)
    }

    @Test
    fun notPairedEmitsRejectedWithoutWaiting() = runTest {
        stubPublish(ClientControlSendResult.NotPaired, ctr = null)
        val out = sut.dispatch(cmd).let { flow -> mutableListOf<ActionProgress>().also { l -> launch { flow.collect { l += it } }.join() } }
        assertThat(out).containsExactly(ActionProgress.Sending, ActionProgress.Rejected(FailureReason.NotPaired)).inOrder()
    }

    @Test
    fun timeoutWithNoAckEmitsUnconfirmed() = runTest {
        stubPublish(ClientControlSendResult.Success)
        whenever(nsAndroidClient.getSettings(any())).thenReturn(NSAndroidClient.ReadResponse(code = 200, lastServerModified = null, values = null))
        val out = mutableListOf<ActionProgress>()
        val job = launch { sut.dispatch(cmd).collect { out += it } }
        advanceUntilIdle() // past validUntil + margin → withTimeoutOrNull times out → pollAck (null) → Unconfirmed
        job.join()
        assertThat(out.last()).isInstanceOf(ActionProgress.Unconfirmed::class.java)
    }

    @Test
    fun masterUnreachableMidWaitEmitsUnconfirmed() = runTest {
        stubPublish(ClientControlSendResult.Success)
        val out = mutableListOf<ActionProgress>()
        val job = launch { sut.dispatch(cmd).collect { out += it } }
        runCurrent() // waiting, reachable still true
        reachable.value = false
        runCurrent()
        job.join()
        assertThat(out.last()).isEqualTo(ActionProgress.Unconfirmed(FailureReason.NotReachable))
    }

    /** Safety: a validly-shaped but WRONG-secret ACK must NOT resolve to Applied. */
    @Test
    fun forgedAckIsIgnoredAndTimesOutUnconfirmed() = runTest {
        stubPublish(ClientControlSendResult.Success)
        whenever(nsAndroidClient.getSettings(any())).thenReturn(NSAndroidClient.ReadResponse(code = 200, lastServerModified = null, values = null))
        val out = mutableListOf<ActionProgress>()
        val job = launch { sut.dispatch(cmd).collect { out += it } }
        runCurrent()
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok, signSecret = ByteArray(32) { 0x42 })) // forged
        advanceUntilIdle()
        job.join()
        assertThat(out).doesNotContain(ActionProgress.Applied)
        assertThat(out.last()).isInstanceOf(ActionProgress.Unconfirmed::class.java)
    }

    /** A Done ACK for a different command (different counter) must not resolve this request. */
    @Test
    fun ackForDifferentCounterIsIgnored() = runTest {
        stubPublish(ClientControlSendResult.Success)
        whenever(nsAndroidClient.getSettings(any())).thenReturn(NSAndroidClient.ReadResponse(code = 200, lastServerModified = null, values = null))
        val out = mutableListOf<ActionProgress>()
        val job = launch { sut.dispatch(cmd).collect { out += it } }
        runCurrent()
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok, ctr = 99L)) // wrong correlation id
        advanceUntilIdle()
        job.join()
        assertThat(out).doesNotContain(ActionProgress.Applied)
        assertThat(out.last()).isInstanceOf(ActionProgress.Unconfirmed::class.java)
    }

    // ---- liveness (PING-PONG) ----

    @Test
    fun sendPingPublishesPingWithWantsAck() = runTest {
        whenever(publisher.publishTracked(any(), any(), any())).thenReturn(ClientControlPublisher.TrackedPublish(ClientControlSendResult.Success, counter))
        sut.sendPing()
        verify(publisher).publishTracked(eq(ClientControlMessage.Ping), any(), eq(true))
    }

    @Test
    fun validAckBumpsMasterSignal() = runTest {
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok))
        verify(nsClientV3Plugin).bumpMasterSignal(now) // dateUtil.now() == now
    }

    /** Safety: a forged ack must not be treated as a liveness signal either. */
    @Test
    fun forgedAckDoesNotBumpMasterSignal() = runTest {
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok, signSecret = ByteArray(32) { 0x42 }))
        verify(nsClientV3Plugin, never()).bumpMasterSignal(any())
    }

    /**
     * Right after the key exchange the master may still sign with the old secret: it takes the new one only when it
     * has seen this phone use it. Such an answer is still the master's.
     */
    @Test
    fun anAckSignedWithThePreviousSecretIsAccepted() = runTest {
        val newSecret = ByteArray(32) { 0x11 }
        whenever(pairingRepository.verificationSecrets()).thenReturn(listOf(newSecret, secret))

        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok, signSecret = secret))

        verify(nsClientV3Plugin).bumpMasterSignal(now)
        verify(pairingRepository, never()).forgetPreviousSecret()
    }

    /** The first answer signed with the new secret shows the master has switched: the old one is dropped. */
    @Test
    fun anAckSignedWithTheNewSecretDropsThePreviousOne() = runTest {
        val newSecret = ByteArray(32) { 0x11 }
        whenever(pairingRepository.verificationSecrets()).thenReturn(listOf(newSecret, secret))

        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok, signSecret = newSecret))

        verify(nsClientV3Plugin).bumpMasterSignal(now)
        verify(pairingRepository).forgetPreviousSecret()
    }

    @Test
    fun aHelloIsSentOnlyWhenTheSecretIsStillToBeReplaced() = runTest {
        whenever(pairingRepository.needsKeyExchange(now)).thenReturn(false)
        assertThat(sut.sendHelloIfDue()).isNull()
        verify(publisher, never()).publishHello()

        whenever(pairingRepository.needsKeyExchange(now)).thenReturn(true)
        whenever(publisher.publishHello()).thenReturn(ClientControlSendResult.Success)
        assertThat(sut.sendHelloIfDue()).isEqualTo(ClientControlSendResult.Success)
    }

    // ---- run() drives the single app-level modal (pendingAction) ----

    @Test
    fun runSendsCommandAndClearsModalOnApplied() = runTest {
        stubPublish(ClientControlSendResult.Success)
        val cmdPref = ClientControlActionDispatcher.Command.PreferenceEdit(mapOf("boluswizard_percentage" to ("80" to 100L)))
        val job = launch { sut.run(cmdPref, "update settings") }
        runCurrent()
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok))
        advanceUntilIdle() // lets the MIN_MODAL_VISIBLE_MS hold elapse before the auto-dismiss
        job.join()
        verify(publisher).publishTracked(argThat { this is ClientControlMessage.PreferencesUpdate }, any(), any())
        assertThat(sut.pendingAction.value).isNull() // Applied → silent dismiss
    }

    @Test
    fun runReturnsAppliedTerminal() = runTest {
        stubPublish(ClientControlSendResult.Success)
        var terminal: ActionProgress? = null
        val job = launch { terminal = sut.run(cmd, "do thing") }
        runCurrent()
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Ok))
        advanceUntilIdle()
        job.join()
        assertThat(terminal).isEqualTo(ActionProgress.Applied)
    }

    @Test
    fun runRejectedKeepsModalUntilDismiss() = runTest {
        stubPublish(ClientControlSendResult.Success)
        val job = launch { sut.run(cmd, "do thing") }
        runCurrent()
        sut.onAckDoc(ackDoc(AckPhase.Done, AckStatus.Failed, reason = FailureReason.ExecutionFailed.name))
        advanceUntilIdle()
        job.join()
        assertThat(sut.pendingAction.value?.progress).isInstanceOf(ActionProgress.Rejected::class.java)
        sut.dismissActionProgress()
        assertThat(sut.pendingAction.value).isNull()
    }

    @Test
    fun dismissWhileWaitingClearsModalAndStopsRun() = runTest {
        stubPublish(ClientControlSendResult.Success)
        val job = launch { sut.run(cmd, "do thing") }
        runCurrent() // waiting (Sending/MasterExecuting), modal up
        assertThat(sut.pendingAction.value?.progress).isInstanceOf(ActionProgress.Sending::class.java)
        sut.dismissActionProgress() // "stop waiting"
        advanceUntilIdle()
        job.join()
        assertThat(sut.pendingAction.value).isNull()
    }

    @Test
    fun secondConcurrentDispatchIsRejected() = runTest {
        stubPublish(ClientControlSendResult.Success)
        val out1 = mutableListOf<ActionProgress>()
        val job1 = launch { sut.dispatch(cmd).collect { out1 += it } }
        runCurrent() // first dispatch holds inFlight, waiting

        val out2 = mutableListOf<ActionProgress>()
        launch { sut.dispatch(cmd).collect { out2 += it } }.join()
        assertThat(out2).containsExactly(ActionProgress.Rejected(FailureReason.Busy))

        job1.cancel() // releases inFlight via finally
    }
}
