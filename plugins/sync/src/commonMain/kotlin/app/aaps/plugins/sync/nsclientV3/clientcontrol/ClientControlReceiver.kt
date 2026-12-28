package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.data.json.OrgJsonCompat.optJsonObjectCompat
import app.aaps.core.data.json.OrgJsonCompat.optStringCompat
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.alerts.AlertStage
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.alerts.EatReminder
import app.aaps.core.interfaces.alerts.EatReminderAction
import app.aaps.core.interfaces.alerts.SharedSilence
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.bolus.RemoteCaller
import app.aaps.core.interfaces.bolus.requiredRole
import app.aaps.core.interfaces.clientcontrol.FailureReason
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.BolusProgressState
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.scenes.SceneAutomationApi
import app.aaps.core.interfaces.scenes.SceneChange
import app.aaps.core.interfaces.scenes.SceneAutomationResult
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.LongComposedKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.BooleanNonPreferenceKey
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.DoubleNonPreferenceKey
import app.aaps.core.keys.interfaces.IntNonPreferenceKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.StringNonPreferenceKey
import app.aaps.core.keys.interfaces.SyncDirection
import app.aaps.core.keys.interfaces.UnitDoublePreferenceKey
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.clientcontrol.AckEnvelope
import app.aaps.core.nssdk.localmodel.clientcontrol.AckPhase
import app.aaps.core.nssdk.localmodel.clientcontrol.AckStatus
import app.aaps.core.nssdk.localmodel.clientcontrol.AuthorizedClient
import app.aaps.core.nssdk.localmodel.clientcontrol.BolusPreview
import app.aaps.core.nssdk.localmodel.clientcontrol.ClientControlMessage
import app.aaps.core.nssdk.localmodel.clientcontrol.ClientState
import app.aaps.core.nssdk.localmodel.clientcontrol.ConfirmationLineDto
import app.aaps.core.nssdk.localmodel.clientcontrol.KeyExchangeEnvelope
import app.aaps.core.nssdk.localmodel.clientcontrol.PongPayload
import app.aaps.core.nssdk.localmodel.clientcontrol.ProgressEnvelope
import app.aaps.core.nssdk.localmodel.clientcontrol.ProgressPhase
import app.aaps.core.nssdk.localmodel.clientcontrol.SignedEnvelope
import app.aaps.core.nssdk.localmodel.clientcontrol.WizardDetailDto
import app.aaps.core.nssdk.utils.ClientControlCrypto
import app.aaps.core.nssdk.utils.ClientControlKeyExchangeCrypto
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import app.aaps.plugins.sync.nsclientV3.services.RunningConfigurationPublisher
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Master-side receiver for inbound client-control envelopes.
 *
 * One entry point feeds the verify-and-ack pipeline: [onSettingsDocChanged], called from the WS
 * create/update listener with the doc already in hand. There is no polling path: while client control
 * is on, the master keeps the WebSocket on (`NSClientV3Plugin.websocketNeeded`).
 *
 * Replay protection sits between parse and dispatch, in this order:
 * 1. HMAC signature against the stored secret for the envelope's clientId
 *    (only check that proves authenticity)
 * 2. counter strictly greater than `counterReceived` for that client (monotonic)
 * 3. timestamp within ±5 min of master clock (skew window)
 *
 * Sig-first means a failure log unambiguously means "forgery / wrong secret"
 * rather than being shadowed by a benign replay log on a forged-but-stale message.
 *
 * Behaviour on failure — nothing is ever deleted:
 * - Hopeless garbage (no envelope field, malformed JSON, unknown clientId) → IGNORE and
 *   leave the doc in place. Deleting would be actively harmful: NS soft-deletes (tombstones)
 *   the identifier, so a later legitimate PUT to that same per-type slot gets HTTP 410 — and in
 *   a multi-device setup another master may legitimately own that command. Stray docs simply
 *   linger until NS auto-prunes them.
 * - Sig / counter / skew failures → likewise leave the doc in place. The next WS update
 *   re-verifies. Counter regression in particular often just means "we already
 *   processed this" — harmless because the counter check still gates state mutation.
 *
 * On verified envelope: dispatch by [SignedEnvelope.type]; the doc is not deleted afterwards
 * either. Unknown types still advance the counter (the secret-holder sent this intentionally,
 * an older master version just doesn't know what to do with it). Replay is gated solely by the
 * persistent per-client counter — see the rationale comments in [verifyAndAck].
 */
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@Inject
class ClientControlReceiver(
    private val authorizedRepository: AuthorizedClientsRepository,
    private val nsClientV3Plugin: () -> NSClientV3Plugin,
    private val nsClientRepository: NSClientRepository,
    private val sceneAutomationApi: SceneAutomationApi,
    private val offerPublisher: PairingOfferPublisher,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val uel: UserEntryLogger,
    private val runningConfigurationPublisher: RunningConfigurationPublisher,
    private val persistenceLayer: PersistenceLayer,
    private val masterActionExecutor: MasterActionExecutor,
    // A provider: the alert core reaches the Nightscout client, which reaches this class
    private val alerts: () -> Alerts,
    config: Config,
    private val bolusProgressData: BolusProgressData,
    private val commandQueue: CommandQueue,
    private val rh: TextResolver,
    private val aapsLogger: AAPSLogger,
    // Plain CoroutineScope, the same object as @ApplicationScope:
    // AppCoroutineBindings.unqualifiedAppScope provides the same scope unqualified.
    private val appScope: CoroutineScope,
    private val clientTokens: ClientTokens,
    private val masterSigningKey: MasterSigningKey,
    private val eatReminder: EatReminder
) {

    private val json = Json { ignoreUnknownKeys = true }

    // Serialize the whole verify→dispatch→counter-bump pipeline. The replay gate reads counterReceived and the
    // handler advances it (bumpLastSeen) — a check-then-act gap: two coroutines handling the SAME doc concurrently
    // (a WS re-notify) could both pass the gate and both execute → double bolus / double record.
    // One command in flight at a time closes that window (the executor's atomic slot is the second line of defense).
    private val commandMutex = Mutex()

    // Phase 3 — client bolus-progress mirror (master side). The currently-armed client (the one whose bolus is
    // delivering); set in onVerifiedBolusCommit (the only place the clientId is known), cleared on terminal /
    // non-delivery. The arm-TTL bounds a stale arm (e.g. a record-only commit that never starts a pump bolus) —
    // but ONLY in the pre-delivery window: once the first in-flight frame arrives we latch [progressDelivering]
    // and mirror until the terminal frame regardless of wall-clock. Otherwise a long bolus (e.g. 1.6U on Omnipod
    // ≈ 70s, > the 60s TTL) would have its mirror cut off mid-delivery, the terminal Complete frame would never
    // be written, and the client's progress dialog would freeze forever (no client-side watchdog).
    private val progressClientId = AtomicReference<String?>(null)
    @Volatile private var progressArmedAt = 0L
    @Volatile private var progressDelivering = false

    // Generation of bolusProgressData captured at arm time. Only a bolus that start()s a NEWER generation (the
    // client's own, queued AFTER this commit) is mirrored — so a bolus already running on the master when the
    // client commits (the client's was queue-rejected) is never mis-attributed to the client's progress dialog.
    @Volatile private var progressArmedGeneration = 0L
    private val progressSampleMs = 1_000L
    private val progressArmTtlMs = 60_000L

    // Liveness heartbeat: some pump drivers (Medtronic, Omnipod Eros) deliver a bolus as one blocking call and
    // emit NO intermediate progress. Re-publishing the current frame on this cadence keeps the client's stall
    // watchdog from false-firing on a healthy long bolus; only a real relay/connection outage produces silence.
    // It is a lifecycle-bound job — started ONLY while a client bolus is delivering and cancelled on the terminal
    // frame — so when idle (no armed bolus) there is no scheduled delay to leak. Touched only from the single
    // mirror collector coroutine.
    private val progressHeartbeatMs = 10_000L
    @Volatile private var progressHeartbeatJob: Job? = null

    init {
        // Master only: mirror the live progress of a CLIENT-initiated bolus back to that client so its (un-gated)
        // progress dialog lights up. Throttled to ~1/s; start + terminal frames sent promptly. The command queue
        // serializes delivery (one bolus at a time), so the armed clientId stays valid for the whole lifecycle.
        if (!config.AAPSCLIENT) appScope.launch {
            var prev: BolusProgressState? = null
            var lastWrite = 0L
            bolusProgressData.state.collect { st ->
                val previous = prev // snapshot: prev is a mutated captured var, so it can't smart-cast in the when
                val clientId = progressClientId.load()
                // TTL guards only the PRE-delivery window (a commit that never starts a pump bolus). Once delivery
                // has started (progressDelivering) we keep mirroring until the terminal frame regardless of elapsed
                // time, so long boluses don't lose their Complete/Cleared frame and freeze the client dialog.
                val armedFresh = clientId != null && (progressDelivering || dateUtil.now() - progressArmedAt < progressArmTtlMs)
                // Only the client's OWN bolus: it start()s a generation NEWER than the one captured at arm. A bolus
                // already running when the client committed keeps the armed generation → never mirrored to the client.
                val ownBolus = bolusProgressData.currentGeneration > progressArmedGeneration
                if (clientId != null && armedFresh && ownBolus && st?.isSMB != true) {
                    when {
                        st == null && previous != null  -> { // ended before 100 (pump failure / cancel)
                            writeProgress(clientId, ProgressPhase.Cleared, previous)
                            progressClientId.store(null)
                            progressDelivering = false
                            stopProgressHeartbeat()
                        }

                        st != null && st.percent >= 100 -> { // delivered
                            writeProgress(clientId, ProgressPhase.Complete, st)
                            progressClientId.store(null)
                            progressDelivering = false
                            stopProgressHeartbeat()
                        }

                        st != null                      -> { // in flight: send start immediately, then throttle
                            progressDelivering = true
                            startProgressHeartbeat()
                            val nowMs = dateUtil.now()
                            if (previous == null || nowMs - lastWrite >= progressSampleMs) {
                                writeProgress(clientId, ProgressPhase.Active, st)
                                lastWrite = nowMs
                            }
                        }
                    }
                }
                prev = st
            }
        }
    }

    /**
     * Start the liveness heartbeat (idempotent) for the in-flight client bolus: re-publish the current frame every
     * [progressHeartbeatMs] so a non-streaming pump (Medtronic/Eros, which emits no intermediate progress) still
     * keeps the client's stall watchdog fed. Cancelled on the terminal frame by [stopProgressHeartbeat]. Started/
     * stopped only from the single mirror collector coroutine, so no extra synchronization is needed.
     */
    private fun startProgressHeartbeat() {
        if (progressHeartbeatJob?.isActive == true) return
        progressHeartbeatJob = appScope.launch {
            while (true) {
                delay(progressHeartbeatMs)
                val clientId = progressClientId.load() ?: continue
                val st = bolusProgressData.state.value ?: continue
                // Re-check the live state right before writing so a heartbeat that wins a race with a terminal
                // frame doesn't re-publish an Active after Complete/Cleared.
                if (progressDelivering && !st.isSMB && st.percent < 100 &&
                    bolusProgressData.currentGeneration > progressArmedGeneration
                ) writeProgress(clientId, ProgressPhase.Active, st)
            }
        }
    }

    /** Cancel the heartbeat on a terminal frame — nothing left to keep alive. */
    private fun stopProgressHeartbeat() {
        progressHeartbeatJob?.cancel()
        progressHeartbeatJob = null
    }

    /**
     * WS-push entry. NSClientV3Service routes settings-collection create/update events
     * to here for any identifier with the [ClientControlPublisher.IDENTIFIER_PREFIX].
     */
    suspend fun onSettingsDocChanged(identifier: String, doc: JsonObject) {
        if (!identifier.startsWith(ClientControlPublisher.IDENTIFIER_PREFIX)) return
        if (identifier.startsWith(ClientControlPublisher.IDENTIFIER_OFFER_PREFIX)) return
        // Command ACKs are master-written, consumed by clients — never an inbound command here.
        if (identifier.startsWith(ClientControlPublisher.IDENTIFIER_ACK_PREFIX)) return
        // Bolus-progress docs are master-written, consumed by clients — never an inbound command here.
        if (identifier.startsWith(ClientControlPublisher.IDENTIFIER_PROGRESS_PREFIX)) return
        // The answer to a key exchange is master-written too.
        if (identifier.startsWith(ClientControlPublisher.IDENTIFIER_KEY_PREFIX)) return
        verifyAndAck(identifier, doc, dateUtil.now())
    }

    private suspend fun verifyAndAck(identifier: String, doc: JsonObject, now: Long): Unit = commandMutex.withLock {
        val client = nsClientV3Plugin().nsAndroidClient ?: return
        // Unrecognized / unverifiable docs are IGNORED, never deleted. A delete soft-deletes
        // (tombstones) the identifier on NS, so the next legitimate PUT to that same per-type slot
        // returns HTTP 410 forever. Worse, in a multi-device setup (several clients, or another
        // master that doesn't have this client paired) the WS echo makes one instance delete a
        // command another instance legitimately owns. Replay is already prevented by the per-client
        // counter; stray/garbage docs simply linger until NS auto-prunes them.
        // Every refusal below also goes to the NSClient log on screen, so a user can see why a client gets no answer
        // without sending the log file (#5674).
        val envelopeObj = doc.optJsonObjectCompat("envelope") ?: run {
            aapsLogger.error(LTag.NSCLIENT, "ClientControl: $identifier has no envelope field, ignoring")
            nsClientRepository.addLog("◄ CLIENTCTL", "$identifier refused: no envelope")
            return
        }
        // Decoded straight from the tree - the text round trip only existed because org.json and
        // kotlinx could not share one.
        val envelope = runCatching { json.decodeFromJsonElement(SignedEnvelope.serializer(), envelopeObj) }.getOrNull()
        if (envelope == null) {
            aapsLogger.error(LTag.NSCLIENT, "ClientControl: $identifier malformed envelope, ignoring")
            nsClientRepository.addLog("◄ CLIENTCTL", "$identifier refused: malformed envelope")
            return
        }
        // Resolve the authorized client by the envelope's clientId — never trust the
        // identifier suffix, since any paired client could write to any identifier.
        // findRaw is captured *before* current(now) so the pre-prune state is available for
        // the diagnostic branch below — current(now) silently drops expired pendings, which
        // would otherwise make a scraped-expired-QR replay indistinguishable from a typo.
        val raw = authorizedRepository.findRaw(envelope.clientId)
        val entry = authorizedRepository.current(now).firstOrNull { it.clientId == envelope.clientId }
        if (entry == null) {
            if (raw != null && raw.state == ClientState.Pending && raw.pairExpiresAt <= now) {
                aapsLogger.error(LTag.NSCLIENT, "ClientControl: $identifier pairing window expired for clientId=${envelope.clientId}, ignoring")
                nsClientRepository.addLog("◄ CLIENTCTL", "${envelope.type} from ${raw.name} refused: the pairing time has ended")
            } else {
                aapsLogger.error(LTag.NSCLIENT, "ClientControl: $identifier unknown clientId=${envelope.clientId}, ignoring")
                nsClientRepository.addLog("◄ CLIENTCTL", "${envelope.type} refused: unknown client ${envelope.clientId}")
            }
            // See the no-delete rationale above: never tombstone a slot we don't own.
            return
        }
        val lookup = authorizedRepository.secretLookup(entry.clientId) ?: run {
            // The repository logged why.
            nsClientRepository.addLog("◄ CLIENTCTL", "${envelope.type} from ${entry.name} refused: its secret cannot be read on this phone")
            return
        }
        // After a key exchange the client signs with the new secret as soon as it has the master's answer, and with the
        // old one before that, so both pass. The first message with the new one makes it the only one (below).
        val pendingSecret = lookup.pendingSecretBytes
        val secret = when {
            ClientControlCrypto.verifyEnvelope(lookup.secretBytes, envelope)                       -> lookup.secretBytes
            pendingSecret != null && ClientControlCrypto.verifyEnvelope(pendingSecret, envelope) -> pendingSecret

            else                                                                                   -> {
                aapsLogger.error(LTag.NSCLIENT, "ClientControl: $identifier signature invalid")
                nsClientRepository.addLog("◄ CLIENTCTL", "${envelope.type} from ${entry.name} refused: wrong signature")
                return
            }
        }
        if (envelope.counter <= lookup.counterReceived) {
            aapsLogger.error(
                LTag.NSCLIENT,
                "ClientControl: $identifier replay (counter=${envelope.counter} <= seen=${lookup.counterReceived}); leaving doc for diagnostics"
            )
            nsClientRepository.addLog("◄ CLIENTCTL", "${envelope.type} from ${entry.name} refused: counter ${envelope.counter} is not newer than ${lookup.counterReceived}")
            return
        }
        if (!ClientControlCrypto.timestampWithinSkew(envelope.timestamp, now)) {
            aapsLogger.error(LTag.NSCLIENT, "ClientControl: $identifier timestamp outside skew window")
            nsClientRepository.addLog("◄ CLIENTCTL", "${envelope.type} from ${entry.name} refused: the clocks of the two phones differ too much")
            return
        }
        // The name of the Nightscout token this was written with. Nightscout sets it; a client cannot choose it. Kept
        // only now that the message is known to come from this client.
        val subject = doc.optStringCompat("subject")
        if (subject.isNotEmpty() && subject != entry.nsSubject) authorizedRepository.noteSubject(entry.clientId, subject)
        // The first message written with the token the master made for this client binds the client to it (from the start
        // for a QR code, after the key exchange for a PIN, or the next message for a client paired before this).
        val ownToken = entry.ownToken ?: subject.takeIf { it == ClientTokens.subjectName(entry.name) }?.also {
            authorizedRepository.bindOwnToken(entry.clientId, it)
            nsClientRepository.addLog("◄ CLIENTCTL", "${entry.name} uses its own Nightscout token")
        }
        if (secret === pendingSecret) {
            // The client has the master's answer: the old secret, which travelled, is no longer accepted, and the answer
            // with the client's token goes from Nightscout.
            authorizedRepository.promotePendingSecret(entry.clientId)
            offerPublisher.deleteKeyExchange(entry.clientId)
            nsClientRepository.addLog("◄ CLIENTCTL", "${entry.name} uses its new secret")
        }
        // Hard expiry: a command that sat past its validity must NOT fire late (e.g. a profile switch
        // requested 15 min ago and only now picked up). Consume the counter so it can't replay, and
        // tell the client definitively rather than leaving it to time out.
        if (now > envelope.validUntil) {
            authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
            nsClientRepository.addLog("◄ CLIENTCTL", "expired ${envelope.type} from ${entry.name}")
            aapsLogger.warn(LTag.NSCLIENT, "ClientControl: $identifier expired (validUntil=${envelope.validUntil} < now=$now), not executing")
            if (envelope.wantsAck) writeAck(client, secret, envelope.clientId, envelope.counter, AckPhase.Done, AckStatus.Expired, "expired before master applied it", null, now)
            return
        }
        // Decode the payload into the sealed message family. A failure here means the verified
        // sender wrote a payload this master cannot interpret — older master vs newer client,
        // typically. Treat it the same as an unknown type: advance the counter so the next
        // envelope can be processed.
        val message = runCatching { json.decodeFromString(ClientControlMessage.serializer(), envelope.payload) }.getOrNull()
        // Master policy gate: when client control is off (the switch; while it is on, the WebSocket is kept on
        // too), reject mutating commands cleanly (signed Done/Failed ACK)
        // instead of silently dropping them — a silent drop times the client out → Unconfirmed → a false "master
        // offline" alarm in the toggle-propagation race window. Exempts Hello (pairing must still work while disabled)
        // and Ping (a liveness probe). Placed BEFORE the Hello branch so that branch stays adjacent to (and keeps
        // exhaustive) the when(message) below. Consume the counter like expiry.
        if (message !is ClientControlMessage.Hello && message !is ClientControlMessage.Ping && !preferences.get(BooleanKey.AllowClientControl)) {
            authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
            nsClientRepository.addLog("◄ CLIENTCTL", "control disabled, rejecting ${envelope.type} from ${entry.name}")
            aapsLogger.warn(LTag.NSCLIENT, "ClientControl: $identifier rejected — client control disabled on master")
            if (envelope.wantsAck) writeAck(client, secret, envelope.clientId, envelope.counter, AckPhase.Done, AckStatus.Failed, FailureReason.ControlDisabled.name, null, now)
            return
        }
        // Token gate: a client that has used its own Nightscout token must keep using it. A command written with another
        // token (one with more rights, or another client's) is refused cleanly like above, even with a valid signature.
        // Hello and Ping still pass, so the pairing, the key exchange and the liveness keep working.
        if (ownToken != null && subject != ownToken && message !is ClientControlMessage.Hello && message !is ClientControlMessage.Ping) {
            authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
            nsClientRepository.addLog("◄ CLIENTCTL", "${envelope.type} from ${entry.name} refused: written with ${subject.ifEmpty { "no token" }}, not its own token")
            aapsLogger.warn(LTag.NSCLIENT, "ClientControl: $identifier rejected — written with another token than $ownToken")
            if (envelope.wantsAck) writeAck(client, secret, envelope.clientId, envelope.counter, AckPhase.Done, AckStatus.Failed, FailureReason.OtherToken.name, null, now)
            return
        }
        // Role gate: this client's role on the master must allow the command (see ClientRole). Same clean refusal as
        // above. Hello and Ping need no role. A BolusCommit is checked against what it commits, in confirm().
        val requiredRole = message?.let { requiredRole(it) }
        if (requiredRole != null && !entry.clientRole.allows(requiredRole)) {
            authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
            nsClientRepository.addLog("◄ CLIENTCTL", "role ${entry.clientRole} does not allow ${envelope.type} from ${entry.name}")
            aapsLogger.warn(LTag.NSCLIENT, "ClientControl: $identifier rejected — ${entry.clientRole} needs $requiredRole")
            if (envelope.wantsAck) writeAck(client, secret, envelope.clientId, envelope.counter, AckPhase.Done, AckStatus.Failed, FailureReason.NotAllowedForRole.name, null, now)
            return
        }
        // Hello is the pairing handshake, not a user action — no ACK round-trip. Its handling
        // includes the Pending → Active transition + offer-doc cleanup (suspends on deleteOffer).
        if (message is ClientControlMessage.Hello) {
            onVerifiedHello(entry, envelope, now)
            message.publicKey?.let { answerKeyExchange(client, entry, it, secret, subject, now) }
            return
        }
        // Round-trip commands (wantsAck) get the two-step ACK: Executing before dispatch, then the
        // result. Fire-and-forget commands (scenes, pref sync) skip it — no client is waiting, so the
        // ACK doc would be pure write amplification.
        if (envelope.wantsAck) writeAck(client, secret, envelope.clientId, envelope.counter, AckPhase.Executing, AckStatus.Pending, null, null, now)
        // Advance the replay counter ONCE here — post-gate, pre-dispatch — so a command can never be re-executed even
        // if a handler throws or early-returns before its own bump. The whole pipeline is inside commandMutex, so this
        // just makes the protection order explicit; the per-handler bumpLastSeen calls become idempotent no-ops (same
        // counter). (Hello is handled above via markActive; the expiry branch bumps + returns before reaching here.)
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        val outcome = when (message) {
            null                                      -> {
                onVerifiedUndecodablePayload(entry, envelope, now)
                AckOutcome(AckStatus.Failed, FailureReason.ExecutionFailed.name)
            }

            ClientControlMessage.Ping                 -> onVerifiedPing(entry, envelope, now)
            is ClientControlMessage.ScenePrepare      -> onVerifiedScenePrepare(entry, envelope, message, now)
            is ClientControlMessage.SceneCommit       -> onVerifiedSceneCommit(entry, envelope, message, now)
            is ClientControlMessage.SceneStop         -> onVerifiedSceneStop(entry, envelope, message, now)
            is ClientControlMessage.SceneChangePrepare -> onVerifiedSceneChangePrepare(entry, envelope, message, now)
            is ClientControlMessage.SceneChangeCommit -> onVerifiedSceneChangeCommit(entry, envelope, message, now)
            is ClientControlMessage.PreferencesUpdate -> onVerifiedPreferencesUpdate(entry, envelope, message, now)
            is ClientControlMessage.BolusPrepare      -> onVerifiedBolusPrepare(entry, envelope, message, now)
            is ClientControlMessage.BolusCommit       -> onVerifiedBolusCommit(entry, envelope, message, now)
            is ClientControlMessage.WizardPrepare     -> onVerifiedWizardPrepare(entry, envelope, message, now)
            is ClientControlMessage.BatchPrepare      -> onVerifiedBatchPrepare(entry, envelope, message, now)
            ClientControlMessage.DismissAlarm         -> onVerifiedDismissAlarm(entry, envelope, now)
            is ClientControlMessage.AlertSilence      -> onVerifiedAlertSilence(entry, envelope, message, now)
            ClientControlMessage.StopBolus            -> onVerifiedStopBolus(entry, envelope, now)
            is ClientControlMessage.EatReminderControl -> onVerifiedEatReminderControl(entry, message)
        }
        if (envelope.wantsAck) writeAck(client, secret, envelope.clientId, envelope.counter, AckPhase.Done, outcome.status, outcome.reason, outcome.payload, now)
        // Don't deleteSettings here (nor on any error path above). NS soft-deletes (tombstones)
        // the identifier; the next legitimate same-type command from the same client would PUT to
        // that identifier and hit HTTP 410. Counter dedup (line above) prevents replay; the doc
        // just lingers in the slot until the next overwrite or NS auto-prune.
    }

    /**
     * The lowest role that may send [message]; null for the pairing hello and the liveness ping, which every paired
     * client may send. A batch needs the highest role of its actions. A [ClientControlMessage.BolusCommit] only needs a
     * meal assistant here: what it commits was prepared for this client and is checked again in confirm().
     */
    private fun requiredRole(message: ClientControlMessage): ClientRole? = when (message) {
        is ClientControlMessage.Hello,
        ClientControlMessage.Ping                 -> null

        is ClientControlMessage.BolusPrepare,
        is ClientControlMessage.WizardPrepare,
        is ClientControlMessage.BolusCommit,
        ClientControlMessage.StopBolus,
        ClientControlMessage.DismissAlarm,
        // Quiets the master's phone too, so not for a client that may only look
        is ClientControlMessage.AlertSilence,
        // The timer belongs to a meal, so whoever may enter the meal may also stop or move it.
        is ClientControlMessage.EatReminderControl -> ClientRole.MealAssistant

        is ClientControlMessage.BatchPrepare      -> message.actions.mapNotNull { it.toDomain() }.requiredRole

        is ClientControlMessage.ScenePrepare,
        is ClientControlMessage.SceneCommit,
        is ClientControlMessage.SceneStop,
        is ClientControlMessage.SceneChangePrepare,
        is ClientControlMessage.SceneChangeCommit -> ClientRole.Caregiver

        // Presets and synced settings all travel as this one message, so defining them is what an admin may add.
        is ClientControlMessage.PreferencesUpdate -> ClientRole.Admin
    }

    /** This client as a [RemoteCaller]: what it prepares is kept for it only, and its role is checked again at commit. */
    private val AuthorizedClient.caller: RemoteCaller get() = RemoteCaller(clientId, clientRole)

    private suspend fun onVerifiedHello(entry: AuthorizedClient, envelope: SignedEnvelope, now: Long) {
        when (entry.state) {
            ClientState.Pending -> {
                authorizedRepository.markActive(entry.clientId, envelope.counter, now)
                // Pair-complete: drop the wrapped offer doc so the brute-force window closes the moment
                // the secret is no longer needed for fetching. Without this, the offer would linger up
                // to pairExpiresAt giving an attacker the full window even though pairing already
                // succeeded — directly contradicting the security model in ClientControlPairingCrypto.
                offerPublisher.deleteOffer(entry.clientId)
            }

            ClientState.Active  -> authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        }
        nsClientRepository.addLog("◄ CLIENTCTL", "hello accepted for ${entry.name} (${entry.clientId})")
    }

    /**
     * Answers the key exchange in a hello (`ClientControlKeyExchangeCrypto`): makes this side's key pair, keeps the new
     * secret next to the old one until the client uses it, and writes the answer, signed with [oldSecret], to
     * `aaps_clientcontrol_key_<clientId>`. When the client writes with a token that is not a client token (the user's
     * own, usually an admin token) and this master can make tokens, the answer also carries the client's own token,
     * encrypted, so the client keeps only the rights it needs.
     */
    private suspend fun answerKeyExchange(client: NSAndroidClient, entry: AuthorizedClient, clientPublicKey: String, oldSecret: ByteArray, subject: String, now: Long) {
        val master = ClientControlKeyExchangeCrypto.newKeyPair()
        val keys = runCatching {
            ClientControlKeyExchangeCrypto.deriveKeys(master.privateKey, clientPublicKey, oldSecret, entry.clientId, clientPublicKey, master.publicKey)
        }.getOrElse {
            aapsLogger.error(LTag.NSCLIENT, "ClientControl: key exchange with ${entry.name} failed: ${it.message}")
            return
        }
        if (!authorizedRepository.setPendingSecret(entry.clientId, keys.secret)) {
            aapsLogger.error(LTag.NSCLIENT, "ClientControl: the new secret for ${entry.name} could not be stored, the key exchange is not answered")
            return
        }
        val sealedToken = ownTokenFor(entry, subject)?.let { ClientControlKeyExchangeCrypto.encryptToken(keys.tokenKey, it) }
        val answer = ClientControlCrypto.signKeyExchange(
            oldSecret,
            KeyExchangeEnvelope(
                clientId = entry.clientId,
                clientPublicKey = clientPublicKey,
                masterPublicKey = master.publicKey,
                tokenIv = sealedToken?.first,
                token = sealedToken?.second,
                timestamp = now,
                signature = ""
            )
        )
        val doc = buildJsonObject {
            put("date", ClientControlPublisher.DOC_DATE)
            put("utcOffset", 0)
            put("app", "AAPS")
            put("schemaVersion", ClientControlPublisher.SCHEMA_VERSION)
            put("key", json.encodeToJsonElement(KeyExchangeEnvelope.serializer(), answer))
        }
        val identifier = ClientControlPublisher.IDENTIFIER_KEY_PREFIX + entry.clientId
        runCatching { client.updateSettings(identifier, doc) }
            .onSuccess { nsClientRepository.addLog("► CLIENTCTL", "new secret for ${entry.name}" + if (sealedToken != null) " and its own Nightscout token" else "") }
            .onFailure { aapsLogger.error(LTag.NSCLIENT, "ClientControl: the answer to the key exchange of ${entry.name} was not written: ${it.message}") }
    }

    /**
     * The client's own Nightscout token, when the token it writes with ([subject]) is not a client token and this master
     * can make one. Null otherwise: then the client keeps its token, and the card on the master says so.
     */
    private suspend fun ownTokenFor(entry: AuthorizedClient, subject: String): String? {
        val subjects = (clientTokens.subjects() as? ClientTokens.Result.Ok)?.value ?: return null
        if (subjects.any { it.name == subject && clientTokens.isClientToken(it) }) return null
        return (clientTokens.tokenFor(entry.name) as? ClientTokens.Result.Ok)?.value?.accessToken
    }

    /** Liveness probe: nothing to do but advance the counter and ack Ok — the ack is the pong. */
    private suspend fun onVerifiedPing(entry: AuthorizedClient, envelope: SignedEnvelope, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        nsClientRepository.addLog("◄ CLIENTCTL", "ping from ${entry.name}")
        // The pong carries the key the settings docs are signed with; the pairing secret signs the pong. Every client
        // pings on each connect, so this is how a paired client learns the key (MasterDocVerifier).
        val payload = masterSigningKey.publicKey()?.let { json.encodeToString(PongPayload.serializer(), PongPayload(signingKey = it)) }
        return AckOutcome(AckStatus.Ok, null, payload)
    }

    /**
     * Client answered the relayed bolus-delivery-failure alarm on its side → end the master's own copy.
     * Fire-and-forget (the client sends wantsAck=false) so the returned outcome is never written as an ack. ONE-WAY by
     * design: the master ending its alarm does NOT push back to the client (the remote initiator must acknowledge its
     * own failed bolus). Harmless when no such alarm is active.
     */
    private suspend fun onVerifiedDismissAlarm(entry: AuthorizedClient, envelope: SignedEnvelope, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        CoreAlert.BOLUS_FAILED.resolve(alerts())
        nsClientRepository.addLog("◄ CLIENTCTL", "dismiss_alarm from ${entry.name}")
        return AckOutcome(AckStatus.Ok, null)
    }

    /**
     * A client silenced a BG alarm everywhere (`_docs/ALARMS.md`, step 2f). Fire-and-forget: the client has silenced its
     * own already. Kept in the master's list of shared silences, from which the master's BG alarms silence the same
     * alarm here and the hot status doc takes it to every client. Refused when the client's clock is far ahead or the
     * silence is too long; the envelope's own time was checked before.
     */
    private suspend fun onVerifiedAlertSilence(entry: AuthorizedClient, envelope: SignedEnvelope, message: ClientControlMessage.AlertSilence, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        val silence = runCatching {
            SharedSilence(
                source = message.source, key = message.key, until = message.until, sentAt = message.sentAt,
                stage = message.stage?.let { json.decodeFromJsonElement(AlertStage.serializer(), it) }
            )
        }.getOrNull()
        if (silence == null || silence.source != BgAlert.SOURCE || !silence.accepts(now)) {
            aapsLogger.warn(LTag.NSCLIENT, "ClientControl: alert silence from ${entry.name} refused: $message")
            return AckOutcome(AckStatus.Failed, FailureReason.ExecutionFailed.name)
        }
        val list = SharedSilence.merge(SharedSilence.parse(preferences.get(StringNonKey.AlertSharedSilences)), silence, now)
        preferences.put(StringNonKey.AlertSharedSilences, SharedSilence.toJson(list))
        nsClientRepository.addLog("◄ CLIENTCTL", "alert_silence ${silence.key} from ${entry.name}")
        return AckOutcome(AckStatus.Ok, null)
    }

    /**
     * Client asked to abort the in-progress bolus it initiated. Fire-and-forget (wantsAck=false). cancelAllBoluses
     * stops the running bolus (or no-ops if none is running); the resulting progress terminal mirrors back. ONE-WAY
     * like DismissAlarm — no ack.
     */
    private suspend fun onVerifiedStopBolus(entry: AuthorizedClient, envelope: SignedEnvelope, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        commandQueue.cancelAllBoluses(null)
        nsClientRepository.addLog("◄ CLIENTCTL", "stop_bolus from ${entry.name}")
        return AckOutcome(AckStatus.Ok, null)
    }

    /**
     * Client stops or extends the master's "time to eat" timer. The changed timer goes back to the clients with
     * the running configuration. Stopping a timer that already ended is fine: there is nothing left to stop.
     */
    private fun onVerifiedEatReminderControl(entry: AuthorizedClient, message: ClientControlMessage.EatReminderControl): AckOutcome {
        val action = EatReminderAction.entries.firstOrNull { it.name == message.action }
        nsClientRepository.addLog("◄ CLIENTCTL", "eat_reminder ${message.action} from ${entry.name}")
        return when (action) {
            EatReminderAction.STOP   -> {
                eatReminder.stop(); AckOutcome(AckStatus.Ok, null)
            }

            // The master could not set the new alarm: nothing changed, and the client must not show success
            EatReminderAction.EXTEND ->
                if (eatReminder.extend()) AckOutcome(AckStatus.Ok, null)
                else AckOutcome(AckStatus.Failed, FailureReason.ExecutionFailed.name)

            // A newer client sent an action this master does not know.
            null                     -> AckOutcome(AckStatus.Failed, FailureReason.ExecutionFailed.name)
        }
    }

    /**
     * Client asked to PREPARE a scene activation: the master resolves it against ITS state, gates it, AUTHORS the
     * confirmation lines from the scene's actions, parks it, and returns the preview in the SIGNED payload so the
     * client renders the master's exact confirmation. Nothing is activated yet (a [ClientControlMessage.SceneCommit] follows).
     */
    private suspend fun onVerifiedScenePrepare(entry: AuthorizedClient, envelope: SignedEnvelope, message: ClientControlMessage.ScenePrepare, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        return when (val result = sceneAutomationApi.prepareScene(message.sceneId, message.durationMinutes, owner = entry.clientId)) {
            is MasterActionExecutor.PrepareResult.Error   -> {
                nsClientRepository.addLog("◄ CLIENTCTL", "scene.prepare sceneId=${message.sceneId} from ${entry.name}: ${result.message}")
                AckOutcome(AckStatus.Failed, FailureReason.ExecutionFailed.name, result.message)
            }

            // Scene prepare never resolves to a no-op, but the sealed type requires the branch — treat as a no-action reject.
            MasterActionExecutor.PrepareResult.NoAction   -> {
                nsClientRepository.addLog("◄ CLIENTCTL", "scene.prepare sceneId=${message.sceneId} from ${entry.name}: no action")
                AckOutcome(AckStatus.Failed, FailureReason.NoAction.name)
            }

            is MasterActionExecutor.PrepareResult.Preview -> {
                val preview = BolusPreview(
                    bolusId = result.bolusId,
                    lines = result.lines.map { ConfirmationLineDto(it.role.name, it.text) },
                    advisorApplies = false,
                    advisorLines = emptyList()
                )
                nsClientRepository.addLog("◄ CLIENTCTL", "scene.prepare sceneId=${message.sceneId} from ${entry.name}")
                AckOutcome(AckStatus.Ok, null, json.encodeToString(BolusPreview.serializer(), preview))
            }
        }
    }

    /**
     * Client confirmed a prepared scene: activate the parked scene matching [message.bolusId] EXACTLY once. A re-sent
     * commit finds the slot drained → NoPending (no double-activate). An activation failure rides back via onError → Failed.
     */
    private suspend fun onVerifiedSceneCommit(entry: AuthorizedClient, envelope: SignedEnvelope, message: ClientControlMessage.SceneCommit, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        var err: String? = null
        val result = sceneAutomationApi.commitScene(message.bolusId, { err = it.comment }, owner = entry.clientId)
        val activated = result is MasterActionExecutor.ConfirmResult.Delivered
        nsClientRepository.addLog("◄ CLIENTCTL", "scene.commit id=${message.bolusId} from ${entry.name}: ${if (activated) "activated" else "no-pending"}")
        return when {
            result is MasterActionExecutor.ConfirmResult.NoPending -> AckOutcome(AckStatus.Failed, FailureReason.NoPendingBolus.name)
            err != null                                           -> AckOutcome(AckStatus.Failed, FailureReason.ExecutionFailed.name, err)
            else                                                  -> AckOutcome(AckStatus.Ok, null)
        }
    }

    /**
     * Client asked to PREPARE a change of the running scene: the master checks it against ITS running scene, AUTHORS
     * the confirmation lines, parks it for this client, and returns the preview in the SIGNED payload, as for a scene
     * start. Nothing changes yet (a [ClientControlMessage.SceneChangeCommit] follows).
     */
    private suspend fun onVerifiedSceneChangePrepare(entry: AuthorizedClient, envelope: SignedEnvelope, message: ClientControlMessage.SceneChangePrepare, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        val change = SceneChange(endsAt = message.endsAt, profilePercentage = message.profilePercentage, targetMgdl = message.targetMgdl, smb = message.smb)
        return when (val result = sceneAutomationApi.prepareSceneChange(change, owner = entry.clientId)) {
            is MasterActionExecutor.PrepareResult.Error   -> {
                nsClientRepository.addLog("◄ CLIENTCTL", "scene.change.prepare from ${entry.name}: ${result.message}")
                AckOutcome(AckStatus.Failed, FailureReason.ExecutionFailed.name, result.message)
            }

            MasterActionExecutor.PrepareResult.NoAction   -> {
                nsClientRepository.addLog("◄ CLIENTCTL", "scene.change.prepare from ${entry.name}: no action")
                AckOutcome(AckStatus.Failed, FailureReason.NoAction.name)
            }

            is MasterActionExecutor.PrepareResult.Preview -> {
                val preview = BolusPreview(
                    bolusId = result.bolusId,
                    lines = result.lines.map { ConfirmationLineDto(it.role.name, it.text) },
                    advisorApplies = false,
                    advisorLines = emptyList()
                )
                nsClientRepository.addLog("◄ CLIENTCTL", "scene.change.prepare from ${entry.name}")
                AckOutcome(AckStatus.Ok, null, json.encodeToString(BolusPreview.serializer(), preview))
            }
        }
    }

    /** Client confirmed a prepared change: applied EXACTLY once, to the scene it was prepared for. */
    private suspend fun onVerifiedSceneChangeCommit(entry: AuthorizedClient, envelope: SignedEnvelope, message: ClientControlMessage.SceneChangeCommit, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        var err: String? = null
        val result = sceneAutomationApi.commitSceneChange(message.bolusId, { err = it.comment }, owner = entry.clientId)
        val changed = result is MasterActionExecutor.ConfirmResult.Delivered && err == null
        nsClientRepository.addLog("◄ CLIENTCTL", "scene.change.commit id=${message.bolusId} from ${entry.name}: ${if (changed) "changed" else err ?: "no-pending"}")
        return when {
            result is MasterActionExecutor.ConfirmResult.NoPending -> AckOutcome(AckStatus.Failed, FailureReason.NoPendingBolus.name)
            err != null                                           -> AckOutcome(AckStatus.Failed, FailureReason.ExecutionFailed.name, err)
            else                                                  -> AckOutcome(AckStatus.Ok, null)
        }
    }

    private suspend fun onVerifiedSceneStop(entry: AuthorizedClient, envelope: SignedEnvelope, message: ClientControlMessage.SceneStop, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        // triggerChain=true means "Skip to <ChainTarget>": stopActiveSceneAndChain resolves the active
        // scene's currently-configured chain target FRESH at receipt time (not from the wire) so a stale
        // client view can't trigger an unintended scene, and posts the chain notification — identical to
        // a master-local "Skip to" from the End-Scene dialog.
        val result = if (message.triggerChain) sceneAutomationApi.stopActiveSceneAndChain()
        else sceneAutomationApi.stopActiveScene()
        val outcome = if (message.triggerChain) "chain" else "plain-stop"
        nsClientRepository.addLog("◄ CLIENTCTL", "scene.stop $outcome from ${entry.name}: ${result.tag()}")
        // ChainCompleted with failedCount==0 is a fully successful chain — not a failure to warn about.
        val isFailure = when (result) {
            SceneAutomationResult.Success           -> false
            is SceneAutomationResult.ChainCompleted -> result.failedCount > 0
            else                                    -> true
        }
        if (isFailure)
            aapsLogger.warn(LTag.NSCLIENT, "ClientControl: scene.stop failed for ${entry.name}: ${result.tag()}")
        return if (isFailure) AckOutcome(AckStatus.Failed, result.failureReason().name) else AckOutcome(AckStatus.Ok, null)
    }

    /** Map a failed [SceneAutomationResult] to a localizable [FailureReason] code for the client's ack. */
    private fun SceneAutomationResult.failureReason(): FailureReason = when (this) {
        SceneAutomationResult.SceneNotFound     -> FailureReason.SceneNotFound
        SceneAutomationResult.SceneDisabled     -> FailureReason.SceneDisabled
        is SceneAutomationResult.ChainCompleted -> FailureReason.PartialFailure
        is SceneAutomationResult.Failed,
        SceneAutomationResult.Success           -> FailureReason.ExecutionFailed
    }

    /**
     * Client asked to PREPARE a QuickWizard bolus: compute + constraint-cap the dose on the master's OWN live
     * state, park it, and return the preview (the master's color-coded confirmation lines + advisor flags) in
     * the SIGNED ack payload so the client renders the master's exact confirmation. Nothing is delivered yet.
     */
    private suspend fun onVerifiedBolusPrepare(entry: AuthorizedClient, envelope: SignedEnvelope, message: ClientControlMessage.BolusPrepare, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        return when (val result = masterActionExecutor.prepareQuickWizard(message.guid, entry.caller)) {
            is MasterActionExecutor.PrepareResult.Error   -> {
                nsClientRepository.addLog("◄ CLIENTCTL", "bolus.prepare from ${entry.name}: ${result.message}")
                // Surface the master's specific reason (no BG / profile / pump) to the client via the payload.
                AckOutcome(AckStatus.Failed, FailureReason.BolusComputeFailed.name, result.message)
            }

            MasterActionExecutor.PrepareResult.NoAction   -> {
                nsClientRepository.addLog("◄ CLIENTCTL", "bolus.prepare from ${entry.name}: no action")
                AckOutcome(AckStatus.Failed, FailureReason.NoAction.name)
            }

            is MasterActionExecutor.PrepareResult.Preview -> {
                val preview = BolusPreview(
                    bolusId = result.bolusId,
                    lines = result.lines.map { ConfirmationLineDto(it.role.name, it.text) },
                    advisorApplies = result.advisorApplies,
                    advisorLines = result.advisorLines.map { ConfirmationLineDto(it.role.name, it.text) },
                    wizardDetail = result.wizardDetail?.toDto(),
                )
                nsClientRepository.addLog("◄ CLIENTCTL", "bolus.prepare from ${entry.name}: ${result.insulin}U ${result.carbs}g" + if (result.advisorApplies) " advisor" else "")
                AckOutcome(AckStatus.Ok, null, json.encodeToString(BolusPreview.serializer(), preview))
            }
        }
    }

    /**
     * Client confirmed a prepared bolus: deliver the parked dose matching [message.bolusId] EXACTLY once. A
     * re-sent commit finds the slot drained → NoPending → NoPendingBolus (no double-dose). A synchronous
     * mode-gate rejection rides back through deliverError → ExecutionFailed. [asAdvisor] picks the correction-only path.
     */
    private suspend fun onVerifiedBolusCommit(entry: AuthorizedClient, envelope: SignedEnvelope, message: ClientControlMessage.BolusCommit, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        // AtomicReference (not a plain captured var): the onError closure CAN, in the microscopic window between
        // confirm() returning and syncDone.store(true), be invoked on the appScope thread — give the sync-path write a
        // memory barrier so the read below can never miss it. (Same reason syncDone is an AtomicBoolean.)
        val deliverError = AtomicReference<MasterActionExecutor.Failure?>(null)
        // The onError closure fires BOTH synchronously (a mode-gate reject → feeds THIS command's Done ack) and later,
        // asynchronously (the pump delivery failed — the outcome the Done ack couldn't wait for). After confirm() returns
        // the synchronous phase is over, so any further failure is the async one: relay it as a late Delivery ack the
        // client turns into its own alarm. (The master itself already alarms via the executor — phase 1a.)
        // Arm the progress mirror to THIS client BEFORE delivery starts (the executor only sees Sources.NSClient,
        // not the clientId). Disarmed below if nothing was parked, on the terminal frame by the observer, and in
        // the onError path if delivery fails before any frame streamed (so a stale arm can't mirror a later bolus).
        // Order matters: write progressArmedAt (plain @Volatile) BEFORE progressClientId.store() (AtomicReference). The
        // collector reads progressClientId.load() (acquire) then progressArmedAt; the release fence on .store() publishes
        // the prior armedAt write, so the collector can never observe the new clientId with a stale armedAt(0) and
        // wrongly drop the first progress frames (armedFresh=false).
        progressArmedAt = now
        progressDelivering = false // new arm starts in the pre-delivery, TTL-guarded window
        // Capture the generation now (before .store()'s release fence, like progressArmedAt): the mirror only
        // forwards a bolus whose generation is strictly newer — i.e. one this commit actually starts, not a
        // bolus already delivering on the master (which would otherwise be mis-shown on the client's dialog).
        progressArmedGeneration = bolusProgressData.currentGeneration
        progressClientId.store(entry.clientId)
        val syncDone = AtomicBoolean(false)
        val result = masterActionExecutor.confirm(message.bolusId, Sources.NSClient, { failure ->
            // Delivery failed. If no frame ever streamed for this arm (the bolus never started — e.g. the master was
            // already bolusing, so the queue rejected this one), disarm now so a LATER unrelated master bolus isn't
            // mirrored to this client during the remaining arm-TTL. Skip if it IS streaming (its terminal Cleared
            // frame disarms instead); compareAndSet so a newer commit's arm is never clobbered (fires sync OR async).
            if (!progressDelivering) {
                val _ = progressClientId.compareAndSet(entry.clientId, null)
            }
            // The reason travels with the late ack: a command dropped on purpose must not ring the client's alarm,
            // and this callback is the only place that knows — by now confirm() has long returned.
            val reason = if (failure.cancelled) FailureReason.Cancelled else FailureReason.ExecutionFailed
            if (syncDone.load()) appScope.launch { writeDeliveryFailureAck(entry, envelope.counter, failure.comment, reason) }
            else deliverError.store(failure)
        }, message.asAdvisor, correctionU = message.correctionU, caller = entry.caller)
        syncDone.store(true)
        val delivered = result is MasterActionExecutor.ConfirmResult.Delivered
        if (!delivered) progressClientId.store(null) // NoPending / NotAllowed / Cancelled → nothing starts → don't mirror a future bolus to this client
        val outcome = when (result) {
            MasterActionExecutor.ConfirmResult.Delivered  -> "delivered"
            MasterActionExecutor.ConfirmResult.NoPending  -> "no-pending"
            MasterActionExecutor.ConfirmResult.NotAllowed -> "not allowed for role ${entry.clientRole}"
            MasterActionExecutor.ConfirmResult.Cancelled  -> "cancelled"
        }
        nsClientRepository.addLog("◄ CLIENTCTL", "bolus.commit id=${message.bolusId}${if (message.asAdvisor) " advisor" else ""} from ${entry.name}: $outcome")
        val err = deliverError.load()
        return when {
            result is MasterActionExecutor.ConfirmResult.NoPending -> AckOutcome(AckStatus.Failed, FailureReason.NoPendingBolus.name)
            // The role was lowered between prepare and commit: refused, like at the gate.
            result is MasterActionExecutor.ConfirmResult.NotAllowed -> AckOutcome(AckStatus.Failed, FailureReason.NotAllowedForRole.name)
            // Dropped from the queue on purpose (a settings import on the master). The client must show the plain
            // "cancelled" message, not the delivery alarm — so the reason travels, not the generic failure.
            result is MasterActionExecutor.ConfirmResult.Cancelled -> AckOutcome(AckStatus.Failed, FailureReason.Cancelled.name, err?.comment)
            // Done and kept, but a step after it failed: the client must not say "not applied".
            err?.partial == true                                  -> AckOutcome(AckStatus.Failed, FailureReason.PartialFailure.name, err.comment)
            err != null                                           -> AckOutcome(AckStatus.Failed, FailureReason.ExecutionFailed.name, err.comment)
            else                                                  -> AckOutcome(AckStatus.Ok, null)
        }
    }

    /**
     * Client asked to PREPARE a MANUAL bolus-wizard bolus: recompute the dose on the master's OWN profile/COB/IOB
     * from the client's raw inputs, park it, and return the master's color-coded confirmation in the SIGNED payload
     * (same `BolusPreview`/commit as QuickWizard). Nothing is delivered yet.
     */
    private suspend fun onVerifiedWizardPrepare(entry: AuthorizedClient, envelope: SignedEnvelope, message: ClientControlMessage.WizardPrepare, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        val inputs = MasterActionExecutor.WizardInputs(
            bg = message.bg, carbs = message.carbs, percentage = message.percentage, directCorrection = message.directCorrection,
            carbTime = message.carbTime, useBg = message.useBg, useCob = message.useCob, useIob = message.useIob,
            useTt = message.useTt, useTrend = message.useTrend, alarm = message.alarm, notes = message.notes,
            eCarbsGrams = message.eCarbsGrams, eCarbsDelayMinutes = message.eCarbsDelayMinutes, eCarbsDurationHours = message.eCarbsDurationHours,
            profileName = message.profileName, source = Sources.NSClient
        )
        return when (val result = masterActionExecutor.prepareWizard(inputs, entry.caller)) {
            is MasterActionExecutor.PrepareResult.Error   -> {
                nsClientRepository.addLog("◄ CLIENTCTL", "wizard.prepare from ${entry.name}: ${result.message}")
                AckOutcome(AckStatus.Failed, FailureReason.BolusComputeFailed.name, result.message)
            }

            MasterActionExecutor.PrepareResult.NoAction   -> {
                nsClientRepository.addLog("◄ CLIENTCTL", "wizard.prepare from ${entry.name}: no action")
                AckOutcome(AckStatus.Failed, FailureReason.NoAction.name)
            }

            is MasterActionExecutor.PrepareResult.Preview -> {
                val preview = BolusPreview(
                    bolusId = result.bolusId,
                    lines = result.lines.map { ConfirmationLineDto(it.role.name, it.text) },
                    advisorApplies = result.advisorApplies,
                    advisorLines = result.advisorLines.map { ConfirmationLineDto(it.role.name, it.text) },
                    wizardDetail = result.wizardDetail?.toDto(),
                )
                nsClientRepository.addLog("◄ CLIENTCTL", "wizard.prepare from ${entry.name}: ${result.insulin}U ${result.carbs}g" + if (result.advisorApplies) " advisor" else "")
                AckOutcome(AckStatus.Ok, null, json.encodeToString(BolusPreview.serializer(), preview))
            }
        }
    }

    /**
     * Client asked to PREPARE a multi-action batch: cap the delivery (a record-only is kept as given), build the
     * MERGED confirmation lines, park the bundle, and return the preview in the SIGNED payload (same `BolusPreview` +
     * commit path as the other prepares). Nothing delivered yet; a `BolusCommit` applies it (TT per the ordering rule).
     */
    private suspend fun onVerifiedBatchPrepare(entry: AuthorizedClient, envelope: SignedEnvelope, message: ClientControlMessage.BatchPrepare, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        val actions = message.actions.mapNotNull { it.toDomain() }
        return when (val result = masterActionExecutor.prepareBatch(actions, entry.caller)) {
            is MasterActionExecutor.PrepareResult.Error   -> {
                nsClientRepository.addLog("◄ CLIENTCTL", "batch.prepare from ${entry.name}: ${result.message}")
                AckOutcome(AckStatus.Failed, FailureReason.BolusComputeFailed.name, result.message)
            }

            MasterActionExecutor.PrepareResult.NoAction   -> {
                nsClientRepository.addLog("◄ CLIENTCTL", "batch.prepare from ${entry.name}: no action")
                AckOutcome(AckStatus.Failed, FailureReason.NoAction.name)
            }

            is MasterActionExecutor.PrepareResult.Preview -> {
                val preview = BolusPreview(
                    bolusId = result.bolusId,
                    lines = result.lines.map { ConfirmationLineDto(it.role.name, it.text) },
                    advisorApplies = false,
                    advisorLines = emptyList()
                )
                nsClientRepository.addLog("◄ CLIENTCTL", "batch.prepare from ${entry.name}: ${actions.size} action(s)")
                AckOutcome(AckStatus.Ok, null, json.encodeToString(BolusPreview.serializer(), preview))
            }
        }
    }

    /**
     * Generic apply of client-pushed bidirectionally-synced preference values. Per key: resolve it
     * from the registry, reject anything not declared `Bidirectional` (authority), drop stale pushes
     * by per-key last-writer-wins, and write the winners via [Preferences.putRemote] — which stamps
     * the modified time to the pushed version and suppresses re-publish (no echo). The running-config
     * publisher then republishes the cold doc, fanning the merged value out to all clients.
     *
     * Value parsing handles Boolean/String/Int/UnitDouble (see the `when` below); extend it per type
     * as new types are marked `Bidirectional`.
     */
    private suspend fun onVerifiedPreferencesUpdate(entry: AuthorizedClient, envelope: SignedEnvelope, message: ClientControlMessage.PreferencesUpdate, now: Long): AckOutcome {
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        val applied = mutableListOf<String>()
        message.prefs.forEach { (keyString, pushed) ->
            val key = preferences.get(keyString)
            if (key == null || key.sync?.direction != SyncDirection.Bidirectional) {
                aapsLogger.warn(LTag.NSCLIENT, "ClientControl: preferences.update from ${entry.name} rejected $keyString (unknown or not client-writable)")
                return@forEach
            }
            // Stale, by last-writer-wins. Logged with both stamps because this is the one drop that
            // used to be silent: if the master's stamp somehow sits ahead of the client's, every edit
            // of that key is discarded for ever and nothing anywhere says why. Both numbers are
            // needed to tell "the master edited it more recently" from "the two clocks disagree".
            val ours = preferences.get(LongComposedKey.SyncedPrefModified, keyString)
            if (pushed.lastModified <= ours) {
                aapsLogger.warn(
                    LTag.NSCLIENT,
                    "ClientControl: preferences.update from ${entry.name} dropped $keyString as stale (theirs=${pushed.lastModified} <= ours=$ours)"
                )
                return@forEach
            }
            when (key) {
                is BooleanNonPreferenceKey -> {
                    val value = pushed.value.toBooleanStrictOrNull()
                    if (value == null) {
                        aapsLogger.warn(LTag.NSCLIENT, "ClientControl: preferences.update from ${entry.name} bad boolean for $keyString: '${pushed.value}'")
                        return@forEach
                    }
                    preferences.putRemote(key, value, pushed.lastModified)
                    applied += "$keyString=$value"
                }

                is StringNonPreferenceKey  -> {
                    preferences.putRemote(key, pushed.value, pushed.lastModified)
                    applied += "$keyString=${pushed.value}"
                }

                is IntNonPreferenceKey     -> {
                    val value = pushed.value.toIntOrNull()
                    if (value == null) {
                        aapsLogger.warn(LTag.NSCLIENT, "ClientControl: preferences.update from ${entry.name} bad int for $keyString: '${pushed.value}'")
                        return@forEach
                    }
                    preferences.putRemote(key, value, pushed.lastModified)
                    applied += "$keyString=$value"
                }

                is DoubleNonPreferenceKey  -> {
                    val value = pushed.value.toDoubleOrNull()
                    if (value == null) {
                        aapsLogger.warn(LTag.NSCLIENT, "ClientControl: preferences.update from ${entry.name} bad double for $keyString: '${pushed.value}'")
                        return@forEach
                    }
                    preferences.putRemote(key, value, pushed.lastModified)
                    applied += "$keyString=$value"
                }

                is UnitDoublePreferenceKey -> {
                    val value = pushed.value.toDoubleOrNull()
                    if (value == null) {
                        aapsLogger.warn(LTag.NSCLIENT, "ClientControl: preferences.update from ${entry.name} bad double for $keyString: '${pushed.value}'")
                        return@forEach
                    }
                    preferences.putRemote(key, value, pushed.lastModified)   // raw mg/dl
                    applied += "$keyString=$value"
                }

                else                       ->
                    aapsLogger.warn(LTag.NSCLIENT, "ClientControl: preferences.update from ${entry.name} unsupported key type for $keyString")
            }
        }
        nsClientRepository.addLog("◄ CLIENTCTL", "preferences.update from ${entry.name}: " + if (applied.isEmpty()) "nothing applied" else "applied ${applied.joinToString()}")
        if (applied.isNotEmpty()) uel.log(Action.REMOTE_CONFIG_CHANGED, Sources.NSClient, note = "${entry.name}: ${applied.joinToString()}")
        // Always republish the cold doc so the client converges to the master's authoritative values —
        // including keys LWW-dropped here as a no-op (those don't change a value, so they wouldn't
        // trigger the observeChange-driven republish on their own). Without this a client that loses LWW
        // on a concurrent edit would stay stuck on its optimistic value.
        runningConfigurationPublisher.requestColdRepublish()
        // Best-effort merge: per-key rejects (unknown/stale/bad-type) are logged but the batch as a
        // whole is acknowledged Ok.
        return AckOutcome(AckStatus.Ok, null)
    }

    private fun SceneAutomationResult.tag(): String = when (this) {
        SceneAutomationResult.Success           -> "ok"
        SceneAutomationResult.SceneNotFound     -> "scene-not-found"
        SceneAutomationResult.SceneDisabled     -> "scene-disabled"
        is SceneAutomationResult.Failed         -> "failed:${message ?: "unknown"}"
        is SceneAutomationResult.ChainCompleted ->
            if (failedCount == 0) "chained:${endedSceneName ?: "?"}→$targetSceneName"
            else "chain-partial:${endedSceneName ?: "?"}→$targetSceneName($failedCount/$totalCount)"
    }

    private suspend fun onVerifiedUndecodablePayload(entry: AuthorizedClient, envelope: SignedEnvelope, now: Long) {
        // Advance counter: the secret-holder sent this intentionally, this master just doesn't have a
        // ClientControlMessage variant for type=${envelope.type}. Not advancing would let the same doc
        // replay every WS update.
        authorizedRepository.bumpLastSeen(entry.clientId, envelope.counter, now)
        nsClientRepository.addLog("◄ CLIENTCTL", "type=${envelope.type} undecodable for ${entry.name}")
        aapsLogger.warn(LTag.NSCLIENT, "ClientControl: ${entry.clientId} verified envelope type=${envelope.type} has no decoder on this master, advancing counter and acking")
    }

    /**
     * Write a signed [AckEnvelope] to the per-client ACK identifier (overwritten in place). Signed
     * with the same shared secret as the inbound command so the client can prove it came from us.
     * Exception-safe: a failed ACK write must never abort command processing (the command already
     * applied) — it just degrades the client to its timeout/sync-back fallback.
     */
    private suspend fun writeAck(
        client: NSAndroidClient,
        secret: ByteArray,
        clientId: String,
        commandCounter: Long,
        phase: AckPhase,
        status: AckStatus,
        reason: String?,
        payload: String?,
        now: Long
    ) {
        val ack = ClientControlCrypto.signAck(
            secret,
            AckEnvelope(clientId = clientId, commandCounter = commandCounter, phase = phase, status = status, reason = reason, payload = payload, timestamp = now, signature = "")
        )
        val identifier = ClientControlPublisher.IDENTIFIER_ACK_PREFIX + clientId
        val doc = buildJsonObject {
            put("date", ClientControlPublisher.DOC_DATE)
            put("utcOffset", 0)
            put("app", "AAPS")
            put("schemaVersion", ClientControlPublisher.SCHEMA_VERSION)
            put("ack", json.encodeToJsonElement(AckEnvelope.serializer(), ack))
        }
        runCatching { client.updateSettings(identifier, doc) }
            .onSuccess { nsClientRepository.addLog("► CLIENTCTL", "ack $phase/$status counter=$commandCounter" + (reason?.let { " ($it)" } ?: "")) }
            .onFailure { aapsLogger.error(LTag.NSCLIENT, "ClientControl: ack write failed for $identifier: ${it.message}") }
    }

    /**
     * Relay an ASYNC bolus delivery failure (the pump failed AFTER the Done ack already said "queued") to the
     * initiating client as a late [AckPhase.Delivery]/[AckStatus.Failed] ack. Re-resolves the client + secret
     * since the async failure fires long after [verifyAndAck] returned; best-effort + exception-safe (writeAck
     * swallows write failures). [comment] is the pump's error detail.
     *
     * [reason] decides how loud the client is: [FailureReason.ExecutionFailed] turns into its URGENT alarm,
     * [FailureReason.Cancelled] into a silent notice, because a command dropped on purpose did not fail. An
     * older client ignores the reason on this phase and always alarms — that is a version-skew limit, not a
     * reason to keep sending the wrong code.
     */
    private suspend fun writeDeliveryFailureAck(entry: AuthorizedClient, commandCounter: Long, comment: String, reason: FailureReason) {
        val client = nsClientV3Plugin().nsAndroidClient ?: return
        val secret = authorizedRepository.secretLookup(entry.clientId)?.secretBytes ?: return
        writeAck(client, secret, entry.clientId, commandCounter, AckPhase.Delivery, AckStatus.Failed, reason.name, comment, dateUtil.now())
    }

    /**
     * Write one throttled bolus-progress frame to the armed client's per-client doc (overwritten in place). Signed
     * with the shared secret so a forged "delivered" is no more believable than a forged ack. Best-effort — a dropped
     * frame just means a momentarily stale bar on the client; the next frame (or the terminal) corrects it.
     */
    private suspend fun writeProgress(clientId: String, phase: ProgressPhase, st: BolusProgressState) {
        val client = nsClientV3Plugin().nsAndroidClient ?: return
        val secret = authorizedRepository.secretLookup(clientId)?.secretBytes ?: return
        val env = ClientControlCrypto.signProgress(
            secret,
            ProgressEnvelope(
                clientId = clientId, phase = phase, insulin = st.insulin, percent = st.percent, status = rh.gs(st.status),
                delivered = st.delivered.cU, stopDeliveryEnabled = st.stopDeliveryEnabled, timestamp = dateUtil.now(), signature = ""
            )
        )
        val identifier = ClientControlPublisher.IDENTIFIER_PROGRESS_PREFIX + clientId
        val doc = buildJsonObject {
            put("date", ClientControlPublisher.DOC_DATE)
            put("utcOffset", 0)
            put("app", "AAPS")
            put("schemaVersion", ClientControlPublisher.SCHEMA_VERSION)
            put("progress", json.encodeToJsonElement(ProgressEnvelope.serializer(), env))
        }
        runCatching { client.updateSettings(identifier, doc) }
            .onFailure { aapsLogger.error(LTag.NSCLIENT, "ClientControl: progress write failed for $identifier: ${it.message}") }
    }

    /** Result a command handler reports back so [verifyAndAck] can write the terminal Done ack. */
    private data class AckOutcome(val status: AckStatus, val reason: String?, val payload: String? = null)
}

private fun EventData.WizardDetail.toDto() = WizardDetailDto(
    totalInsulin = totalInsulin,
    unclampedInsulin = unclampedInsulin,
    carbs = carbs,
    insulinFromBG = insulinFromBG,
    insulinFromTrend = insulinFromTrend,
    insulinFromCOB = insulinFromCOB,
    insulinFromCarbs = insulinFromCarbs,
    insulinFromBolusIOB = insulinFromBolusIOB,
    insulinFromBasalIOB = insulinFromBasalIOB,
    includeBolusIOB = includeBolusIOB,
    includeBasalIOB = includeBasalIOB,
    percentageCorrection = percentageCorrection,
    cob = cob,
    tempTargetLabel = tempTargetLabel,
    ic = ic,
    sens = sens,
    eCarbsGrams = eCarbsGrams,
    eCarbsDelayMinutes = eCarbsDelayMinutes,
    eCarbsDurationHours = eCarbsDurationHours,
    carbTimeMinutes = carbTimeMinutes,
    alarm = alarm,
    maxBolus = maxBolus,
    bolusStep = bolusStep,
)
