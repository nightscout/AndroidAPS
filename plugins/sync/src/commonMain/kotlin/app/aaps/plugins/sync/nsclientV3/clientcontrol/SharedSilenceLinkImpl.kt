package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.alerts.AlertStage
import app.aaps.core.interfaces.alerts.SharedSilence
import app.aaps.core.interfaces.alerts.SharedSilenceLink
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.scenes.ClientControlSendResult
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.nssdk.localmodel.clientcontrol.ClientControlMessage
import app.aaps.core.nssdk.localmodel.clientcontrol.ClientState
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile

/**
 * Dismiss of a BG alarm over the client-control link (`_docs/ALARMS.md`, decision 21).
 *
 * A client sends it to the master as a signed [ClientControlMessage.AlertSilence]; the master keeps it with its own in
 * its list of shared silences and its hot status doc takes them to every client. On the phone where it was dismissed the
 * alarm is already gone, so nobody waits for the send. Until the master has it the other phones go on ringing, so it is sent
 * until it is in the master's list or over ([deliver]). It is not stored: after a restart of the app it is not sent again.
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class SharedSilenceLinkImpl(
    private val config: Config,
    private val preferences: Preferences,
    private val pairingRepository: ClientPairingRepository,
    private val authorizedRepository: AuthorizedClientsRepository,
    // Providers: the publisher and the Nightscout client reach much of the app, and the alert core holds this link
    private val publisher: () -> ClientControlPublisher,
    private val nsClient: () -> NsClient,
    private val nsClientRepository: NSClientRepository,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger,
    @ApplicationScope private val appScope: CoroutineScope
) : SharedSilenceLink {

    /** Master: whether a client is paired and active now, kept from the roster (asked for on the alarm screen). */
    @Volatile private var hasActiveClient = false

    private val lock = AapsLock()

    /** Client: the last Dismiss of each alarm, by its key, on its way to the master. Guarded by [lock]. */
    private val deliveries = mutableMapOf<String, Job>()

    init {
        if (!config.AAPSCLIENT) appScope.launch {
            authorizedRepository.observe().collect { clients -> hasActiveClient = clients.any { it.state == ClientState.Active } }
        }
    }

    override fun available(): Boolean {
        if (!preferences.get(BooleanKey.AllowClientControl)) return false
        return if (config.AAPSCLIENT) pairingRepository.isPaired() && nsClient().clientRole.value.allows(ClientRole.MealAssistant)
        else hasActiveClient
    }

    override fun send(silence: SharedSilence) {
        if (!config.AAPSCLIENT) {
            aapsLogger.error(LTag.NSCLIENT, "Shared silence sent on the master - ignored, the master keeps its own list")
            return
        }
        lock.withLock {
            // Only the newest one goes on: both would come to the master at nearly the same time
            deliveries.remove(silence.key)?.cancel()
            deliveries[silence.key] = appScope.launch { deliver(silence) }
        }
    }

    /**
     * Sends [silence] until the master's list has it, or it is over. One send is not enough: it fails while this phone has no
     * network. And one that Nightscout took is still lost when the master's WebSocket is down: the master reads a message only
     * when it comes, and not the ones it missed.
     *
     * So it goes out again after a while, and at once when the master was out of reach and is back. Not only then: the master
     * counts as out of reach only after some minutes, so a shorter gap does not show. One that comes twice does no harm.
     */
    private suspend fun deliver(silence: SharedSilence) {
        var result = publish(silence)
        withTimeoutOrNull(silence.until - dateUtil.now()) {
            val again = launch {
                var wait = RETRY_FIRST_MS
                while (result != ClientControlSendResult.NotPaired) {
                    withTimeoutOrNull(wait) { awaitMasterBack() }
                    wait = (wait * 2).coerceAtMost(RETRY_MAX_MS)
                    // The timeout above does not run while the phone sleeps
                    if (dateUtil.now() >= silence.until) break
                    result = publish(silence)
                }
            }
            preferences.observe(StringNonKey.AlertSharedSilences).first { silence.isSettledIn(SharedSilence.parse(it)) }
            again.cancel()
        }
    }

    /** Returns when the master is back after it was out of reach. When it is in reach now, after the next time it was not. */
    @OptIn(FlowPreview::class)
    private suspend fun awaitMasterBack() {
        // With nobody listening the flow starts with "out of reach" and corrects it a moment later
        val reachable = nsClient().masterReachable.debounce(REACHABLE_SETTLE_MS)
        reachable.first { !it }
        reachable.first { it }
    }

    private suspend fun publish(silence: SharedSilence): ClientControlSendResult {
        val result = publisher().publish(
            ClientControlMessage.AlertSilence(
                source = silence.source, key = silence.key, until = silence.until, sentAt = silence.sentAt,
                stage = silence.stage?.let { Json.encodeToJsonElement(AlertStage.serializer(), it) }
            )
        )
        nsClientRepository.addLog("► CLIENTCTL", "alert_silence ${silence.key}: ${result::class.simpleName}")
        return result
    }

    private companion object {

        /** The first wait for the master's list, which takes a few seconds. Each wait is twice the one before, up to [RETRY_MAX_MS]. */
        const val RETRY_FIRST_MS = 10_000L
        const val RETRY_MAX_MS = 2 * 60_000L

        /** A shorter change of [NsClient.masterReachable] does not count. */
        const val REACHABLE_SETTLE_MS = 1_000L
    }
}
