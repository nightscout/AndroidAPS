package app.aaps.plugins.sync.nsclientV3

import androidx.annotation.VisibleForTesting
import app.aaps.core.data.model.HR
import app.aaps.core.data.model.HasIDs
import app.aaps.core.data.model.SC
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.L
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.nsclient.NSAlarm
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.nsclient.StoreDataForDb
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginBaseWithPreferences
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventAppExit
import app.aaps.core.interfaces.rx.events.EventConfigBuilderChange
import app.aaps.core.interfaces.rx.events.EventSWSyncStatus
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.interfaces.sync.DataSyncSelector
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.sync.Sync
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.scenes.ClientControlSendResult
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.LongNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.withNote
import app.aaps.core.nssdk.NSAndroidClientImpl
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.clientcontrol.ClientState
import app.aaps.core.nssdk.remotemodel.LastModified
import app.aaps.core.objects.extensions.freshness
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcPluginNsClient
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.plugins.sync.SyncStrings
import app.aaps.plugins.sync.nsclientV3.clientcontrol.AuthorizedClientsRepository
import app.aaps.plugins.sync.nsclientV3.clientcontrol.ClientControlKeyMigration
import app.aaps.plugins.sync.nsclientV3.clientcontrol.ClientControlReceiver
import app.aaps.plugins.sync.nsclientV3.clientcontrol.ClientControlRoundTrip
import app.aaps.plugins.sync.nsclientV3.clientcontrol.OrphanDetector
import app.aaps.plugins.sync.nsclientV3.clientcontrol.PreferencesClientPublisher
import app.aaps.plugins.sync.nsclientV3.compose.NSClientComposeContent
import app.aaps.plugins.sync.nsclientV3.extensions.toNSBolus
import app.aaps.plugins.sync.nsclientV3.extensions.toNSBolusWizard
import app.aaps.plugins.sync.nsclientV3.extensions.toNSCarbs
import app.aaps.plugins.sync.nsclientV3.extensions.toNSDeviceStatus
import app.aaps.plugins.sync.nsclientV3.extensions.toNSEffectiveProfileSwitch
import app.aaps.plugins.sync.nsclientV3.extensions.toNSExtendedBolus
import app.aaps.plugins.sync.nsclientV3.extensions.toNSFood
import app.aaps.plugins.sync.nsclientV3.extensions.toNSMbgV3
import app.aaps.plugins.sync.nsclientV3.extensions.toNSOfflineEvent
import app.aaps.plugins.sync.nsclientV3.extensions.toNSProfileSwitch
import app.aaps.plugins.sync.nsclientV3.extensions.toNSSvgV3
import app.aaps.plugins.sync.nsclientV3.extensions.toNSTemporaryBasal
import app.aaps.plugins.sync.nsclientV3.extensions.toNSTemporaryTarget
import app.aaps.plugins.sync.nsclientV3.extensions.toNSTherapyEvent
import app.aaps.plugins.sync.nsclientV3.keys.NsclientBooleanKey
import app.aaps.plugins.sync.nsclientV3.keys.NsclientLongKey
import app.aaps.plugins.sync.nsclientV3.keys.NsclientStringKey
import app.aaps.plugins.sync.nsclientV3.services.RunningConfigurationPublisher
import app.aaps.plugins.sync.nsclientV3.ws.NsConnection
import app.aaps.plugins.sync.nsclientV3.ws.NsLoadExecutor
import app.aaps.plugins.sync.nsclientV3.ws.NsLoadStep
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import dev.zacsweers.metro.IntKey as MetroIntKey

/**
 * The Nightscout address as the setting holds it, without spaces. An address never holds a space, but a phone keyboard
 * easily adds one, often at the end. Ktor throws on a host with a space in it, and that crashed the app (Crashlytics,
 * 2026-11).
 */
internal fun nsClientUrlWithoutSpaces(url: String): String = url.filterNot { it.isWhitespace() }

/** The Nightscout address as the setting holds it, in the form `NSAndroidClientImpl` takes: no scheme, no last slash. */
internal fun nsClientBaseUrl(url: String): String = nsClientUrlWithoutSpaces(url).lowercase().replace("https://", "").replace(Regex("/$"), "")

// The new atomics are still experimental; pendingLoop/pendingUpload use load/store/compareAndSet.
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<NsClient>())
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@MetroIntKey(310)
@Inject
class NSClientV3Plugin(
    aapsLogger: AAPSLogger,
    override val rh: TextResolver,
    preferences: Preferences,
    private val rxBus: RxBus,
    private val receiverDelegate: ReceiverDelegate,
    private val config: Config,
    private val dateUtil: DateUtil,
    private val dataSyncSelectorV3: DataSyncSelectorV3,
    private val persistenceLayer: PersistenceLayer,
    private val nsClientSource: NSClientSource,
    private val storeDataForDb: StoreDataForDb,
    private val decimalFormatter: DecimalFormatter,
    private val l: L,
    private val nsClientRepository: NSClientRepository,
    private val uel: UserEntryLogger,
    private val runningConfigurationPublisher: RunningConfigurationPublisher,
    private val clientControlReceiver: ClientControlReceiver,
    private val clientControlRoundTrip: ClientControlRoundTrip,
    private val orphanDetector: OrphanDetector,
    private val authorizedClientsRepository: AuthorizedClientsRepository,
    private val preferencesClientPublisher: PreferencesClientPublisher,
    private val profileRepository: ProfileRepository,
    private val nsConnection: NsConnection,
    private val nsLoadExecutor: NsLoadExecutor,
    notificationManager: NotificationManager,
    private val clientControlKeyMigration: ClientControlKeyMigration,
    private val syncChangeNotice: SyncChangeNotice,
) : NsClient, Sync, PluginBaseWithPreferences(
    PluginDescription()
        .mainType(PluginType.SYNC)
        .icon(IcPluginNsClient)
        .pluginName(SyncStrings.ns_client_v3_title)
        .description(SyncStrings.description_ns_client_v3)
        .composeContent { plugin ->
            NSClientComposeContent(
                dateUtil = dateUtil,
                aapsLogger = aapsLogger,
                persistenceLayer = persistenceLayer,
                uel = uel,
                nsClientRepository = nsClientRepository,
                nsClient = plugin as NsClient,
                title = rh.gs(SyncStrings.ns_client_v3_title)
            )
        },
    ownPreferences = NsclientBooleanKey.entries + NsclientStringKey.entries + NsclientLongKey.entries,
    aapsLogger, rh, preferences, notificationManager
) {

    @Suppress("PrivatePropertyName")

    companion object {

        const val RECORDS_TO_LOAD = 500

        // Rate-limit for requestMasterProbe so screen recompositions / banner flaps / reconnect bursts
        // don't spam pings + settings re-fetches at the master.
        private val PROBE_MIN_INTERVAL_MS = T.secs(5).msecs()

        // How long onStop waits for background work to really finish. Long enough for a network call
        // to notice it was cancelled, short enough that a child which never cooperates cannot hold
        // the stop open.
        private val STOP_JOIN_TIMEOUT_MS = T.secs(5).msecs()

        /** Reads the saved load times. A key it does not know is skipped, see `readLastLoadedSrvModified`. */
        private val savedStateJson = Json { ignoreUnknownKeys = true }
    }

    private var scope = CoroutineScope(aapsIoDispatcher + SupervisorJob())

    // Re-run signaling. When a sync request arrives while a cycle is in flight, we set the
    // appropriate flag instead of dropping the request (old `forceNew=false`) or busy-waiting
    // (old `forceNew=true`). A WorkManager state observer (wired up in onStart) detects when
    // the cycle goes idle and triggers a follow-up run. Loop subsumes upload — if both flags
    // are set at idle, only the loop is re-run.
    private val pendingLoop = AtomicBoolean(false)
    private val pendingUpload = AtomicBoolean(false)
    override val dataSyncSelector: DataSyncSelector get() = dataSyncSelectorV3
    override val status
        get() =
            when {
                preferences.get(NsclientBooleanKey.NsPaused)                                          -> rh.gs(CoreUiStrings.paused)
                isAllowed.not()                                                                       -> blockingReason
                websocketNeeded && nsConnection.socketConnected == true                               -> rh.gs(InterfacesStrings.confirmation_line, "WS", rh.gs(InterfacesStrings.connected))
                websocketNeeded && nsConnection.socketConnected == false                              -> rh.gs(InterfacesStrings.confirmation_line, "WS", rh.gs(SyncStrings.not_connected))
                lastOperationError != null                                                            -> rh.gs(CoreUiStrings.error)
                nsAndroidClient?.lastStatus == null                                                   -> rh.gs(SyncStrings.not_connected)
                nsLoadExecutor.isRunning                                                                       -> rh.gs(SyncStrings.working)
                hasWritePermission                                                                    -> rh.gs(InterfacesStrings.authorized)
                nsAndroidClient?.lastStatus?.apiPermissions?.isRead() == true                         -> rh.gs(SyncStrings.read_only)
                else                                                                                  -> rh.gs(CoreUiStrings.unknown)
            }
    var lastOperationError: String? = null

    internal var nsAndroidClient: NSAndroidClient? = null

    // The address and token nsAndroidClient was made with: a change to either one makes it again.
    @Volatile private var clientUrl: String? = null
    @Volatile private var clientAccessToken: String? = null

    internal val isAllowed get() = receiverDelegate.allowed
    internal val blockingReason get() = receiverDelegate.blockingReason

    val maxAge = T.days(100).msecs()
    internal var newestDataOnServer: LastModified? = null // timestamp of last modification for every collection provided by server
    internal var lastLoadedSrvModified = LastModified(LastModified.Collections()) // max srvLastModified timestamp of last fetched data for every collection
    internal var firstLoadContinueTimestamp = LastModified(LastModified.Collections()) // timestamp of last fetched data for every collection during initial load
    internal var initialLoadFinished = false

    /**
     * AAPSCLIENT: the newest srvModified of the device statuses loaded so far, see LoadDeviceStatusRunner. Not
     * stored: after a start the client loads the last 48 hours again, so a database that lost its loop
     * results gets them back.
     */
    internal var lastLoadedDeviceStatusSrvModified = 0L


    /**
     * Set to true if full sync is requested from fragment.
     * In this case we must enable accepting all data from NS even when disabled in preferences
     */
    // AtomicBoolean, not a flag behind a lock: the only thing the lock did was make "is a full sync
    // requested" and "claim it" one step, which compareAndSet does directly.
    @VisibleForTesting val fullSyncRequested = AtomicBoolean(false)

    /**
     * Full sync is performed right now
     */
    @Volatile var doingFullSync = false
        @VisibleForTesting set

    // Binding and unbinding the connection lives in ServiceNsConnection, so this plugin names no
    // Android Service at all.

    override suspend fun onStart() {
        super.onStart()
        syncChangeNotice.showOnce()

        // WorkManager keeps a round when the process ends without onStop: after an app update, a kill by the system or
        // a crash. The rest of that round then runs in this process, with the new state. Its device status step marks
        // the first load as done, although this process loaded nothing, and the start round, queued behind it, then
        // stopped at once. So a round left by an earlier process is cancelled before anything here can start one.
        nsLoadExecutor.cancel()

        lastLoadedSrvModified = readLastLoadedSrvModified()

        setClient()

        receiverDelegate.grabReceiversState()
        scope = CoroutineScope(aapsIoDispatcher + SupervisorJob())
        runningConfigurationPublisher.start(scope)
        preferencesClientPublisher.start(scope)
        // The client-control secrets move to the new key (#5674). If it fails, log it and go on - it must never stop
        // the plugin from starting.
        scope.launch {
            runCatching { clientControlKeyMigration.run() }
                .onFailure { aapsLogger.error(LTag.NSCLIENT, "ClientControl: moving the secrets to the new key failed: ${it.message}", it) }
        }
        // Client: probe the master the moment the WS (re)connects — the pong clears the offline banner
        // fast, and the bundled config re-fetch picks up anything missed while disconnected.
        if (config.AAPSCLIENT) {
            scope.launch {
                wsConnectedFlow.collect { connected ->
                    if (!connected) return@collect
                    // A pairing secret still to be replaced: the hello with a key exchange goes out now. Before the
                    // probe, and awaited: the master takes the counters in order, so a hello signed before a ping it
                    // has already taken would be refused as a replay.
                    when (clientControlRoundTrip.sendHelloIfDue()) {
                        null                              -> Unit
                        ClientControlSendResult.Success -> nsClientRepository.addLog("► CLIENTCTL", "hello with a new key")
                        else                              -> aapsLogger.warn(LTag.NSCLIENT, "ClientControl: hello not sent, trying again with the next probe")
                    }
                    requestMasterProbe()
                }
            }
        }
        rxBus.toFlow(EventAppExit::class)
            .collectResilient(scope, aapsLogger, LTag.NSCLIENT) {
                nsConnection.stop()
                nsLoadExecutor.cancel()
            }
        receiverDelegate.connectivityStatusFlow
            .drop(1) // skip initial value
            .collectResilient(scope, aapsLogger, LTag.NSCLIENT) { ev ->
                nsClientRepository.addLog("● CONNECTIVITY", ev.blockingReason)
                if (ev.connected && isAllowed) {
                    if (!nsConnection.hasLiveSocket)
                        setClient() // (re)create client and WS; WS_CONNECT callback will trigger executeLoop
                    executeLoop("CONNECTIVITY")
                    // Trigger upload of data that accumulated while offline.
                    // executeLoop may skip when WS is enabled and initial load is done,
                    // but pending outbound data still needs to be pushed.
                    executeUpload("CONNECTIVITY")
                } else if (ev.connected && !isAllowed) {
                    if (nsConnection.hasLiveSocket) nsConnection.stop()
                }
                nsClientRepository.updateStatus(status)
            }
        val restartOnChange: suspend (Any) -> Unit = {
            nsConnection.stop()
            // Release the HTTP engine before dropping the reference. The Retrofit client leaked
            // quietly here; a Ktor engine holds real connections, so it is closed explicitly.
            nsAndroidClient?.close()
            nsAndroidClient = null
            setClient()
            nsClientRepository.updateUrl(preferences.get(StringKey.NsClientUrl))
        }
        nsClientRepository.updateUrl(preferences.get(StringKey.NsClientUrl))
        // Re-run watchdog: when WorkManager's unique job goes idle, fire any pending follow-up.
        // Replaces the old `forceNew=true` Thread.sleep(5000) busy-wait. A loop subsumes an
        // upload (DataSyncWorker is the loop's last step), so loop wins if both are pending.
        // Unit tests give a mocked executor, so nothing here needs WorkManager.
        nsLoadExecutor.idle
            .onEach {
                when {
                    pendingLoop.compareAndSet(true, false)   -> {
                        pendingUpload.store(false)
                        executeLoop("PENDING_RERUN")
                    }

                    pendingUpload.compareAndSet(true, false) -> executeUpload("PENDING_RERUN")
                }
            }
            .launchIn(scope)

        // Resilient collection (from dev). forceNew args dropped: this branch replaced the
        // forceNew mechanism with the WorkManager re-run watchdog above (see executeUpload).
        // Against the values the client was made with, not drop(1): a value written between setClient() above and this
        // subscription is the first one seen, and drop(1) lost it. The client then kept the old address until the next
        // start (a fresh client set up from a QR code sent its hello to "https://api/...").
        preferences.observe(StringKey.NsClientAccessToken).filter { it != clientAccessToken }
            .collectResilient(scope, aapsLogger, LTag.NSCLIENT, block = restartOnChange)
        preferences.observe(StringKey.NsClientUrl).filter { it != clientUrl }
            .collectResilient(scope, aapsLogger, LTag.NSCLIENT, block = restartOnChange)
        // Turning client control on, or choosing Nightscout as the BG source, must start the WebSocket now, and the
        // opposite must close it. It fires only on a real change, because a needless restart drops client-control
        // commands sent during the reconnect.
        observeWebsocketNeeded().drop(1).collectResilient(scope, aapsLogger, LTag.NSCLIENT, block = restartOnChange)
        preferences.observe(NsclientBooleanKey.NsPaused).drop(1).collectResilient(scope, aapsLogger, LTag.NSCLIENT, block = restartOnChange)
        preferences.observe(BooleanKey.NsClientNotificationsFromAlarms).drop(1).collectResilient(scope, aapsLogger, LTag.NSCLIENT, block = restartOnChange)
        preferences.observe(BooleanKey.NsClientNotificationsFromAnnouncements).drop(1).collectResilient(scope, aapsLogger, LTag.NSCLIENT, block = restartOnChange)
        preferences.observe(LongNonKey.LocalProfileLastChange).drop(1)
            .collectResilient(scope, aapsLogger, LTag.NSCLIENT) { executeUpload("PROFILE_CHANGE") }
        persistenceLayer.observeAnyChange()
            // HR/SC writes come from the watch; this plugin doesn't upload them — skip to avoid reconnect-flush storm.
            .filter { types -> types.any { it != HR::class && it != SC::class } }
            .collectResilient(scope, aapsLogger, LTag.NSCLIENT) { types -> executeUpload("DB_CHANGED(${types.joinToString { it.simpleName ?: "?" }})") }
        profileRepository.profile.drop(1)
            .collectResilient(scope, aapsLogger, LTag.NSCLIENT) { executeUpload("profileRepository.profile changed") }

        // The tick. One coroutine that sleeps between rounds, rather than a Runnable reposting
        // itself on a Handler thread: the delay between rounds is still decided by the round that
        // just ran, and the last glucose value is now read with a plain suspend call instead of
        // runBlocking on that thread. Cancelled with the scope in onStop.
        scope.launch {
            delay(T.mins(2).msecs())
            while (isActive) {
                var refreshInterval = T.mins(5).msecs()
                if (nsClientSource.isEnabled())
                    persistenceLayer.getLastGlucoseValue()?.let {
                        // if last value is older than 5 min or there is no bg
                        if (it.timestamp < dateUtil.now() - T.mins(5).plus(T.secs(20)).msecs()) {
                            refreshInterval = T.mins(1).msecs()
                        }
                    }
                if (needsPolling())
                    executeLoop("MAIN_LOOP")
                else
                    nsClientRepository.addLog("● TICK", "")
                delay(refreshInterval)
            }
        }
    }

    /**
     * Whether this phone keeps a WebSocket to Nightscout.
     *
     * A client always does: Nightscout is its BG source, and it should show new data at once. A master only
     * when it needs one: for client control, because commands come only over the WebSocket, and when
     * Nightscout is its BG source, because without it each BG would reach the loop up to 5 minutes late.
     * Otherwise the master checks Nightscout every 5 minutes. That uses less battery than an open socket, which
     * wakes the phone for each ping of the server. NS alarms and announcements come over the WebSocket too,
     * so a master gets them only in these cases.
     */
    val websocketNeeded: Boolean
        get() = config.AAPSCLIENT || preferences.get(BooleanKey.AllowClientControl) || nsClientSource.isEnabled()

    /** [websocketNeeded] now, and again after each change of what it is made of: the switch and the BG source. */
    private fun observeWebsocketNeeded(): Flow<Boolean> =
        combine(
            preferences.observe(BooleanKey.AllowClientControl),
            rxBus.toFlow(EventConfigBuilderChange::class).map { }.onStart { emit(Unit) }
        ) { _, _ -> websocketNeeded }
            .distinctUntilChanged()

    /** The note under the NS alarm and announcement switches while they cannot work: they need the WebSocket. */
    private fun websocketNote(): String? = if (websocketNeeded) null else rh.gs(SyncStrings.ns_alarms_need_websocket)

    /**
     * Whether data has to be fetched from Nightscout by polling, because no websocket delivers it.
     *
     * True when this phone does not need a websocket ([websocketNeeded]), when the platform has none at
     * all (a desktop client would otherwise wait for pushes that can never arrive), and when the socket is
     * not connected right now. The last case matters because a Nightscout host whose websocket does not
     * work would otherwise give no data at all. While the socket is up, a poll would only repeat what the
     * pushes already deliver.
     */
    @VisibleForTesting
    internal fun needsPolling(): Boolean =
        !websocketNeeded || !nsConnection.supportsWebsocket || !nsConnection.connected.value

    /**
     * WS-push entry for client-control envelopes. NSClientV3Service routes settings-collection
     * create/update events here. The receiver verifies every envelope and — when the master toggle is off —
     * rejects cleanly with a signed ACK (one place) rather than silently
     * dropping it, which would time a client out into a false "master offline" alarm in the toggle race window.
     *
     * Runs in the caller's coroutine and returns when the receiver has written the ACK. The frame handler counts
     * that coroutine as Nightscout work, so on Android the CPU stays awake until then. A bolus then runs in the
     * command queue, which has its own wake lock. Before, this launched a second coroutine and returned at once,
     * so the count ended too early.
     */
    suspend fun handleClientControlSettingsEvent(identifier: String, doc: JsonObject) {
        withContext(aapsIoDispatcher) {
            runCatching { clientControlReceiver.onSettingsDocChanged(identifier, doc) }
                .onFailure { aapsLogger.error(LTag.NSCLIENT, "ClientControl WS dispatch failed for $identifier: ${it.message}", it) }
        }
    }

    /**
     * WS-push entry for a master→client command ACK (client side). NSClientV3Service routes
     * `aaps_clientcontrol_ack_<clientId>` settings events here. Synchronous parse/verify/emit — the
     * round-trip coordinator only re-publishes to an in-process flow, no IO.
     */
    suspend fun handleClientControlAckEvent(doc: JsonObject) {
        runCatching { clientControlRoundTrip.onAckDoc(doc) }
            .onFailure { aapsLogger.error(LTag.NSCLIENT, "ClientControl ACK dispatch failed: ${it.message}", it) }
    }

    /**
     * WS-push entry for a master→client bolus-progress frame (client side). NSClientV3Service routes
     * `aaps_clientcontrol_progress_<clientId>` settings events here; feeds the client's own BolusProgressData.
     */
    suspend fun handleClientControlProgressEvent(doc: JsonObject) {
        runCatching { clientControlRoundTrip.onProgressDoc(doc) }
            .onFailure { aapsLogger.error(LTag.NSCLIENT, "ClientControl progress dispatch failed: ${it.message}", it) }
    }

    @Volatile private var lastProbeAt = 0L

    // See [NsClient.requestMasterProbe]. Client-only, WS-up-only, rate-limited. Fires a ping (its pong
    // bumps the liveness clock → banner clears) and re-fetches the running-config docs (in case a live
    // push was missed while out of contact). Uses [reachableScope] so it's safe to call before/around
    // service restarts.
    override fun requestMasterProbe() {
        if (!config.AAPSCLIENT || !nsConnection.connected.value) return
        val now = dateUtil.now()
        if (now - lastProbeAt < PROBE_MIN_INTERVAL_MS) return
        lastProbeAt = now
        reachableScope.launch {
            // A hello that did not go out is tried again here too, before the ping: a new client stays offline
            // without it, so the screen asks for this probe again and again.
            runCatching {
                clientControlRoundTrip.sendHelloIfDue()
                clientControlRoundTrip.sendPing()
            }.onFailure { aapsLogger.error(LTag.NSCLIENT, "ClientControl ping failed: ${it.message}") }
        }
        // Pull any config we missed while disconnected (the worker no-ops on master / GETs both docs on client).
        nsLoadExecutor.runDetached(NsLoadStep.SETTINGS)
    }

    fun scheduleIrregularExecution(refreshToken: Boolean = false) {
        if (refreshToken) {
            scope.launch { executeLoop("REFRESH TOKEN") }
            return
        }
        if (config.AAPSCLIENT || nsClientSource.isEnabled()) {
            var origin = "5_MIN_AFTER_BG"
            var toTime = lastLoadedSrvModified.collections.entries + T.mins(5).plus(T.secs(10)).msecs()
            if (toTime < dateUtil.now()) {
                toTime = dateUtil.now() + T.mins(1).plus(T.secs(0)).msecs()
                origin = "1_MIN_OLD_DATA"
            }
            // A delayed one-shot. Successive calls stack up, exactly as the Handler posts did, and
            // the scope cancels them all on stop. Note that executeLoop's isRunning check is NOT
            // atomic with the enqueue after it, so two calls arriving together can both start a
            // round. That costs a redundant REPLACE and a repeated fetch, nothing worse: rows
            // already read stay staged in StoreDataForDb until they reach the database.
            scope.launch {
                delay(toTime - dateUtil.now())
                executeLoop(origin)
            }
            nsClientRepository.addLog("● NEXT", dateUtil.dateAndTimeAndSecondsString(toTime))
        }
    }

    override suspend fun onStop() {
        runningConfigurationPublisher.stop()
        preferencesClientPublisher.stop()
        // Cancel and then WAIT. cancel() only asks: a coroutine keeps running until it reaches its
        // next suspension point, so without the join the stop returns while background work is still
        // alive and touching things the caller is about to tear down. NonCancellable so a cancelled
        // caller still completes the stop, and a timeout so a child that ignores cancellation cannot
        // hold the stop open for ever.
        withContext(NonCancellable) {
            val scopeJob = scope.coroutineContext.job
            if (withTimeoutOrNull(STOP_JOIN_TIMEOUT_MS) { scopeJob.cancelAndJoin() } == null)
                aapsLogger.warn(LTag.NSCLIENT, "Background work did not stop within $STOP_JOIN_TIMEOUT_MS ms")
        }
        nsConnection.stop()
        nsLoadExecutor.cancel()
        super.onStop()
    }

    /**
     * Cancels everything this plugin started, including the app-lifetime [reachableScope] that
     * [onStop] deliberately leaves running so `masterReachable` survives a service restart.
     *
     * For tests only. A test builds a plugin per test method, and a scope that outlives the method
     * goes on calling mocks that Mockito has already disabled. The throw then lands on whatever
     * test starts next, far away from the test that actually caused it.
     */
    @VisibleForTesting
    suspend fun shutdownForTest() {
        onStop()
        withContext(NonCancellable) {
            withTimeoutOrNull(STOP_JOIN_TIMEOUT_MS) { reachableScope.coroutineContext.job.cancelAndJoin() }
        }
    }

    // The rights this phone needs: a master writes every collection, a client only reads and writes to settings.
    override val hasWritePermission: Boolean
        get() = nsAndroidClient?.lastStatus?.apiPermissions?.let { if (config.AAPSCLIENT) it.isClient() else it.isFull() } == true
    override val connected: Boolean get() = nsAndroidClient?.lastStatus != null

    // Canonical WS-state holder. It lives on NsConnection, the singleton that survives service
    // rebinds, so UI subscribers persist across them.
    override val wsConnectedFlow: StateFlow<Boolean> get() = nsConnection.connected

    // Heartbeat from master's devicestatus stream. Stays 0L until the first batch arrives; combined
    // with freshness(pristine=false) this FAILS CLOSED at boot — masterReachable stays false until a
    // first master heartbeat positively confirms the master is alive, instead of optimistically
    // enabling. (A 0L seed + pristine=true, or any non-zero seed, would let a client that boots while
    // the master is offline edit for the whole stale window and silently lose those edits; the WS term
    // can't catch that, since WS is client↔NS, not client↔master.) On AAPSCLIENT, NSDeviceStatusHandler
    // bumps this from the newest devicestatus's own created_at — but ONLY for a LIVE WS push (live=true),
    // never the catch-up/initial worker load, so a stale historical devicestatus pulled at boot can't mark
    // a long-offline master alive. So the client waits for the master's first real-time devicestatus.
    private val _lastDevicestatusReceivedAt = MutableStateFlow(0L)
    override val lastDevicestatusReceivedAt: StateFlow<Long> = _lastDevicestatusReceivedAt.asStateFlow()

    // [heartbeatAt] is the master's devicestatus created_at (publish time), not receipt time. Monotonic —
    // keep the newest known heartbeat; a batch may deliver an older record after a newer one.
    internal fun bumpDevicestatusHeartbeat(heartbeatAt: Long) {
        // Atomic CAS: a heartbeat and a pong can bump concurrently from different WS threads; a two-step
        // read-compare-write would lose the later timestamp. update {} retries until the max wins.
        _lastDevicestatusReceivedAt.update { maxOf(it, heartbeatAt) }
        bumpMasterSignal(heartbeatAt)
    }

    // Unified liveness clock: the newest of ANY authenticated, real-time master signal — a devicestatus
    // heartbeat, a verified Client-Control ACK/pong, or a live config republish. [masterReachable]'s
    // freshness term reads THIS (not devicestatus alone), so an active PING-PONG clears the offline
    // banner without waiting for the next devicestatus push. Same fail-closed seed (0L) + pristine=false.
    private val _lastMasterSignalAt = MutableStateFlow(0L)

    /** Bump the liveness clock from a real-time master signal (pong / live republish / heartbeat). Monotonic. */
    internal fun bumpMasterSignal(at: Long) {
        // Atomic CAS (see bumpDevicestatusHeartbeat): concurrent bumps from WS threads must not lose the later one.
        _lastMasterSignalAt.update { maxOf(it, at) }
    }

    /**
     * Force [masterReachable] offline by staling the liveness clock. Called when a client-control action
     * gets no ack (Unconfirmed): we don't actually know the master is alive, so flip offline — that drives
     * the app-level probe to ping + re-pull, reconciling the real state instead of leaving a stale guess.
     * Self-heals: a pong/heartbeat bumps the clock fresh again within seconds if the master is up.
     */
    internal suspend fun markMasterUnreachable() {
        _lastMasterSignalAt.value = 0L
    }

    // Grace before flagging offline on a WS drop — swallows brief flaps (reconnect storms during NS
    // restarts), short enough that a real outage surfaces in seconds.
    private val wsDisconnectGraceMs = 5_000L

    // Heartbeat staleness threshold (~1.8 loop cycles): one missed devicestatus publication of grace.
    private val heartbeatStaleMs = 9 * 60_000L
    private val heartbeatTickMs = 60_000L

    // App-lifetime scope for [masterReachable] — independent of the restartable [scope] so the derived
    // signal (and its freshness ticker) survives service stop/start.
    private val reachableScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    // See [NsClient.masterReachable]. Master: always reachable. Client: ALL of — live WS (falling-edge
    // grace), a fresh master devicestatus heartbeat, a current Client-Control pairing, and not being
    // orphaned (master still lists us in its authorizedClients roster). The pairing + authorized terms
    // matter because a client→master edit rides the signed Client-Control channel: an unpaired (but
    // NS-connected) client looks "reachable" yet has every edit dropped (nextSignedEnvelope returns null
    // when unpaired), and a revoked/orphaned client would have its commands rejected by the master.
    // NsClientControlClientId is the canonical paired marker (see ClientPairingRepository.isPaired),
    // observed so pairing/unpairing updates live; OrphanDetector.authorized is the roster signal
    // (optimistic until a doc proves us excluded). The heartbeat term uses pristine=false so a client
    // FAILS CLOSED before its first master heartbeat (disabled until the master is positively confirmed
    // alive — see the _lastDevicestatusReceivedAt seed above) and times out to stale if heartbeats later
    // stop. Single shared flow (WhileSubscribed) — consumers no longer each rebuild the combine on their own scope.
    @OptIn(ExperimentalCoroutinesApi::class)
    override val masterReachable: StateFlow<Boolean> =
        if (!config.AAPSCLIENT) MutableStateFlow(true).asStateFlow()
        else combine(
            wsConnectedFlow.transformLatest { connected ->
                if (connected) emit(true) else {
                    delay(wsDisconnectGraceMs); emit(false)
                }
            },
            _lastMasterSignalAt.freshness(thresholdMs = heartbeatStaleMs, scope = reachableScope, tickMs = heartbeatTickMs, pristine = false, now = dateUtil::now),
            preferences.observe(StringNonKey.NsClientControlClientId).map { it.isNotEmpty() },
            orphanDetector.authorized,
            // Master's "allow client control" switch, synced master→client.
            // Off ⇒ master rejects commands, so block fast here instead.
            preferences.observe(BooleanKey.AllowClientControl)
        ) { ws, fresh, paired, authorized, controlAllowed ->
            val reachable = ws && fresh && paired && authorized && controlAllowed
            // Diagnostic (lazy — string built only when NSCLIENT logging is on): shows WHICH term gates.
            // heartbeatAgeMs > heartbeatStaleMs (9 min) ⇒ fresh=false.
            aapsLogger.debug(LTag.NSCLIENT) { "masterReachable=$reachable (ws=$ws fresh=$fresh paired=$paired authorized=$authorized controlAllowed=$controlAllowed heartbeatAgeMs=${dateUtil.now() - lastDevicestatusReceivedAt.value})" }
            reachable
        }
            // Seed FALSE (fail-closed): before the combine first computes — and on a cold start / WS
            // resubscribe — the client must not momentarily report the master "reachable" and flash edit
            // controls open. The combine settles to the real value within a tick of subscription.
            .stateIn(reachableScope, SharingStarted.WhileSubscribed(5000), false)

    // See [NsClient.pairedFlow]. STABLE pairing marker (flips only on pair/unpair) — kept separate from
    // the flapping [masterReachable] so persistent chrome (nav tabs, Manage entries, search visibility)
    // can HIDE mutating UI on an unpaired client without churn. Master: always paired. Client: observe the
    // canonical NsClientControlClientId marker (same term masterReachable uses on line ~557). Seeded with
    // the SYNCHRONOUS current value (not false) so a [PreferenceVisibilityContext] read sees the correct
    // .value even before any collector subscribes.
    override val masterOrPairedClientFlow: StateFlow<Boolean> =
        if (!config.AAPSCLIENT) MutableStateFlow(true).asStateFlow()
        else preferences.observe(StringNonKey.NsClientControlClientId)
            .map { it.isNotEmpty() }
            .stateIn(reachableScope, SharingStarted.WhileSubscribed(5000), preferences.get(StringNonKey.NsClientControlClientId).isNotEmpty())

    // See [NsClient.masterControlAllowed]. Master: always true. Client: true unless paired AND the master's
    // synced "allow client control" switch is off — so an UNPAIRED client shows the generic unreachable banner,
    // not this one. UI-only (the offline banner picks its message from this); masterReachable folds the same
    // term in directly. Seed true so the initial/unpaired state never flashes the control-disabled message.
    override val masterControlAllowed: StateFlow<Boolean> =
        if (!config.AAPSCLIENT) MutableStateFlow(true).asStateFlow()
        else combine(
            preferences.observe(StringNonKey.NsClientControlClientId).map { it.isNotEmpty() },
            preferences.observe(BooleanKey.AllowClientControl)
        ) { paired, control -> !paired || control }
            .stateIn(reachableScope, SharingStarted.WhileSubscribed(5000), true)

    // See [NsClient.clientRole]. Master: always Admin. Client: the role the pairing came with, then the one
    // OrphanDetector stores from the master's roster; an empty store (a pairing without a role, roster not seen
    // yet) reads as ReadOnly, so it shows as little as possible until the master says more. Eagerly, because the
    // visibility context reads `.value` with no collector of its own.
    override val clientRole: StateFlow<ClientRole> =
        if (!config.AAPSCLIENT) MutableStateFlow(ClientRole.Admin).asStateFlow()
        else preferences.observe(StringNonKey.NsClientControlRole)
            .map { storedClientRole(it) }
            .stateIn(reachableScope, SharingStarted.Eagerly, storedClientRole(preferences.get(StringNonKey.NsClientControlRole)))

    private fun storedClientRole(name: String): ClientRole = if (name.isEmpty()) ClientRole.ReadOnly else ClientRole.of(name)

    override val pairedClientCountFlow: StateFlow<Int> by lazy {
        if (config.AAPSCLIENT) MutableStateFlow(0).asStateFlow()
        else authorizedClientsRepository.observe()
            .map { list -> list.count { it.state == ClientState.Active } }
            // Seeded with 0 rather than a synchronous count: current() suspends now, and it also
            // prunes, so it was doing a write to produce a seed value. preferences.observe() emits
            // the stored value as soon as this is collected, so the real count lands immediately
            // instead of on the next change.
            .stateIn(reachableScope, SharingStarted.WhileSubscribed(5000), 0)
    }

    private fun setClient() {
        if (nsAndroidClient == null) {
            val url = preferences.get(StringKey.NsClientUrl)
            val accessToken = preferences.get(StringKey.NsClientAccessToken)
            nsAndroidClient = NSAndroidClientImpl(
                baseUrl = nsClientBaseUrl(url),
                accessToken = accessToken,
                logging = l.findByName(LTag.NSCLIENT.tag).enabled && (config.isEngineeringMode() || config.isDev()),
                logger = { msg -> aapsLogger.debug(LTag.HTTP, msg) }
            )
            clientUrl = url
            clientAccessToken = accessToken
        }
        // start() is idempotent: it connects if nothing is up, and re-checks the sockets if
        // something already is. It also keeps the websocketNeeded check, so this stays one call.
        nsConnection.start("setClient")
        rxBus.send(EventSWSyncStatus(status))
    }

    override fun resend(reason: String) {
        // If WS is up, download is triggered by changes in NS. Thus, uploadOnly
        // Exception is after reset to full sync (initialLoadFinished == false), where
        // older data must be loaded directly and then continue over WS
        if (initialLoadFinished && !needsPolling())
            executeUpload("START $reason")
        else
            executeLoop("START $reason")
    }

    override fun pause(newState: Boolean) {
        // Cancel any in-flight WorkManager job so a stuck worker can't keep
        // workIsRunning() == true after unpause and silently block all uploads
        // (every DB_CHANGED would otherwise just log "Already running").
        if (newState) nsLoadExecutor.cancel()
        preferences.put(NsclientBooleanKey.NsPaused, newState)
    }

    override fun detectedNsVersion(): String? = nsAndroidClient?.lastStatus?.version

    override val address: String get() = preferences.get(StringKey.NsClientUrl)

    override fun isFirstLoad(collection: NsClient.Collection) =
        when (collection) {
            NsClient.Collection.ENTRIES    -> lastLoadedSrvModified.collections.entries == 0L
            NsClient.Collection.TREATMENTS -> lastLoadedSrvModified.collections.treatments == 0L
            NsClient.Collection.FOODS      -> lastLoadedSrvModified.collections.food == 0L
            NsClient.Collection.PROFILE    -> lastLoadedSrvModified.collections.profile == 0L
            NsClient.Collection.SETTINGS   -> lastLoadedSrvModified.collections.settings == 0L
        }

    override fun updateLatestBgReceivedIfNewer(latestReceived: Long) {
        if (isFirstLoad(NsClient.Collection.ENTRIES)) firstLoadContinueTimestamp.collections.entries = latestReceived
    }

    override fun updateLatestTreatmentReceivedIfNewer(latestReceived: Long) {
        if (isFirstLoad(NsClient.Collection.TREATMENTS)) firstLoadContinueTimestamp.collections.treatments = latestReceived
    }

    override suspend fun resetToFullSync() {
        firstLoadContinueTimestamp = LastModified(LastModified.Collections())
        lastLoadedSrvModified = LastModified(LastModified.Collections())
        lastLoadedDeviceStatusSrvModified = 0L
        initialLoadFinished = false
        storeLastLoadedSrvModified()
        dataSyncSelectorV3.resetToNextFullSync()
        fullSyncRequested.store(true)
    }

    override fun handleClearAlarm(originalAlarm: NSAlarm, silenceTimeInMilliseconds: Long) {
        if (!isEnabled()) return
        nsConnection.acknowledgeAlarm(originalAlarm, silenceTimeInMilliseconds)
    }

    // --- Bounded retry for transient NS UPDATE failures ---
    // A 404 on an UPDATE previously fell through to `return true`, advancing the per-collection sync
    // cursor and permanently dropping the change. Worst case: NS returns 404 to a PATCH issued ~1-2s
    // after the record's CREATE (NS read-after-write lag — the just-created treatment is briefly not
    // visible to find-by-identifier), so e.g. a SUSPENDED_BY_PUMP duration-cut is lost and every
    // follower stays stuck "Pump suspended". Now a 404 on a real UPDATE keeps the cursor in place and
    // retries on a later sync cycle (by then NS has the record), bounded per nsId so a permanently
    // failing record can't wedge its collection's cursor. Keyed by nsId (globally-unique), not a
    // single slot, because doUpload() runs all collections in one pass and several share a handler.
    // Deliberately NOT retried: 400 (deterministic bad request) and deletions (the NS SDK reports a
    // successful idempotent delete as 404, see NSAndroidClientImpl.updateXxx).
    // A 410 (Gone) is not retried either: NS keeps a deleted document as deleted and never takes an
    // update for it. Before, it went to the error branch, the cursor stayed, and the same PATCH was
    // sent on every sync cycle for ever, so nothing after it in that collection was uploaded. The
    // document is not created again: someone deleted it on NS.
    private val failedUpdateCounts = HashMap<String, Int>()
    private val maxUpdateRetries = 5

    /**
     * @return true  -> retry: caller must `return false` so the sync cursor is NOT advanced
     *         false -> nothing to retry (not an UPDATE / a deletion / no id) or retries exhausted:
     *                  caller proceeds normally and the cursor advances
     */
    private fun retryUpdateLater(operation: Operation, id: String?, isDeletion: Boolean): Boolean {
        if (operation != Operation.UPDATE || isDeletion || id.isNullOrEmpty()) return false
        val count = (failedUpdateCounts[id] ?: 0) + 1
        if (count >= maxUpdateRetries) {
            nsClientRepository.addLog("◄ GIVE_UP", "$id after $count attempts")
            failedUpdateCounts.remove(id)
            return false
        }
        failedUpdateCounts[id] = count
        return true
    }

    /** Clear retry bookkeeping once an UPDATE for [id] finally succeeds. */
    private fun clearUpdateRetry(operation: Operation, id: String?) {
        if (operation == Operation.UPDATE && !id.isNullOrEmpty()) failedUpdateCounts.remove(id)
    }

    suspend fun nsAdd(collection: String, dataPair: DataSyncSelector.DataPair, progress: String, profile: Profile? = null): Boolean =
        dbOperation(collection, dataPair, progress, Operation.CREATE, profile)

    suspend fun nsUpdate(collection: String, dataPair: DataSyncSelector.DataPair, progress: String, profile: Profile? = null): Boolean =
        dbOperation(collection, dataPair, progress, Operation.UPDATE, profile)

    enum class Operation { CREATE, UPDATE }

    // suspend + delay, not SystemClock.sleep: every caller is a coroutine, so this used to block a
    // thread for no reason, and SystemClock does not exist outside Android.
    private suspend fun slowDown() {
        if (preferences.get(BooleanKey.NsClientSlowSync)) delay(250) else delay(10)
    }

    private suspend fun dbOperationProfileStore(collection: String = "profile", dataPair: DataSyncSelector.DataPair, progress: String): Boolean {
        val data = (dataPair as DataSyncSelector.PairProfileStore).value
        try {
            nsClientRepository.addLog("► ADD $collection", "Sent ${dataPair::class.simpleName} $progress", data)
            nsAndroidClient?.createProfileStore(data)?.let { result ->
                when (result.response) {
                    200  -> nsClientRepository.addLog("◄ UPDATED", "OK ProfileStore")
                    201  -> nsClientRepository.addLog("◄ ADDED", "OK ProfileStore")
                    404  -> nsClientRepository.addLog("◄ NOT_FOUND", "${dataPair.value::class.simpleName} ${result.errorResponse}")

                    else -> {
                        nsClientRepository.addLog("◄ ERROR", "${result.errorResponse}")
                        return config.isEnabled(ExternalOptions.IGNORE_NS_V3_ERRORS)
                    }
                }
                slowDown()
                return true
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.NSCLIENT, "Upload exception", e)
            return false
        }
        return false
    }

    private suspend fun dbOperationDeviceStatus(collection: String = "devicestatus", dataPair: DataSyncSelector.PairDeviceStatus, progress: String): Boolean {
        try {
            val data = dataPair.value.toNSDeviceStatus()
            nsClientRepository.addLog("► ADD $collection", "Sent ${dataPair::class.simpleName} $progress", Json {}.encodeToJsonElement(data))
            nsAndroidClient?.createDeviceStatus(data)?.let { result ->
                when (result.response) {
                    200  -> nsClientRepository.addLog("◄ UPDATED", "OK ${dataPair.value::class.simpleName}")
                    201  -> nsClientRepository.addLog("◄ ADDED", "OK ${dataPair.value::class.simpleName} ${result.identifier}")
                    404  -> nsClientRepository.addLog("◄ NOT_FOUND", "${dataPair.value::class.simpleName} ${result.errorResponse}")

                    else -> {
                        nsClientRepository.addLog("◄ ERROR", "${result.errorResponse} ")
                        return config.isEnabled(ExternalOptions.IGNORE_NS_V3_ERRORS)
                    }
                }
                result.identifier?.let {
                    dataPair.value.ids.nightscoutId = it
                    storeDataForDb.addToNsIdDeviceStatuses(dataPair.value)
                    preferences.put(BooleanNonKey.ObjectivesPumpStatusIsAvailableInNS, true)
                }
                slowDown()
                return true
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.NSCLIENT, "Upload exception", e)
            return false
        }
        return false
    }

    private suspend fun dbOperationEntries(collection: String = "entries", dataPair: DataSyncSelector.PairGlucoseValue, progress: String, operation: Operation): Boolean {
        val call = when (operation) {
            Operation.CREATE -> nsAndroidClient?.let { return@let it::createSgv }
            Operation.UPDATE -> nsAndroidClient?.let { return@let it::updateSvg }
        }
        try {
            val data = dataPair.value.toNSSvgV3()
            val id = dataPair.value.ids.nightscoutId
            nsClientRepository.addLog(
                when (operation) {
                    Operation.CREATE -> "► ADD $collection"
                    Operation.UPDATE -> "► UPDATE $collection"
                },
                when (operation) {
                    Operation.CREATE -> "Sent ${dataPair::class.simpleName} $progress"
                    Operation.UPDATE -> "Sent ${dataPair::class.simpleName} $id $progress"
                },
                Json {}.encodeToJsonElement(data)
            )
            call?.let { it(data) }?.let { result ->
                when (result.response) {
                    200  -> {
                        nsClientRepository.addLog("◄ UPDATED", "OK ${dataPair.value::class.simpleName}")
                        clearUpdateRetry(operation, id)
                    }

                    201  -> nsClientRepository.addLog("◄ ADDED", "OK ${dataPair.value::class.simpleName}")
                    400  -> nsClientRepository.addLog("◄ FAIL", "${dataPair.value::class.simpleName} ${result.errorResponse}")
                    410  -> nsClientRepository.addLog("◄ GONE", "${dataPair.value::class.simpleName} ${result.errorResponse}")

                    404  -> {
                        nsClientRepository.addLog("◄ NOT_FOUND", "${dataPair.value::class.simpleName} ${result.errorResponse}")
                        if (!config.isEnabled(ExternalOptions.IGNORE_NS_V3_ERRORS) &&
                            retryUpdateLater(operation, id, isDeletion = !dataPair.value.isValid)
                        ) return false
                    }

                    else -> {
                        nsClientRepository.addLog("◄ ERROR", "${result.errorResponse} ")
                        return config.isEnabled(ExternalOptions.IGNORE_NS_V3_ERRORS)
                    }
                }
                result.identifier?.let {
                    dataPair.value.ids.nightscoutId = it
                    storeDataForDb.addToNsIdGlucoseValues(dataPair.value)
                }
                slowDown()
                return true
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.NSCLIENT, "Upload exception", e)
            return false
        }
        return false
    }

    private suspend fun dbOperationCalibrations(collection: String = "entries", dataPair: DataSyncSelector.PairCalibrationEntry, progress: String, operation: Operation): Boolean {
        val call = when (operation) {
            Operation.CREATE -> nsAndroidClient?.let { return@let it::createCalibration }
            Operation.UPDATE -> nsAndroidClient?.let { return@let it::updateCalibration }
        }
        try {
            val data = dataPair.value.toNSMbgV3()
            val id = dataPair.value.ids.nightscoutId
            nsClientRepository.addLog(
                when (operation) {
                    Operation.CREATE -> "► ADD $collection"
                    Operation.UPDATE -> "► UPDATE $collection"
                },
                when (operation) {
                    Operation.CREATE -> "Sent ${dataPair::class.simpleName} $progress"
                    Operation.UPDATE -> "Sent ${dataPair::class.simpleName} $id $progress"
                },
                Json {}.encodeToJsonElement(data)
            )
            call?.let { it(data) }?.let { result ->
                when (result.response) {
                    200  -> {
                        nsClientRepository.addLog("◄ UPDATED", "OK ${dataPair.value::class.simpleName}")
                        clearUpdateRetry(operation, id)
                    }

                    201  -> nsClientRepository.addLog("◄ ADDED", "OK ${dataPair.value::class.simpleName}")
                    400  -> nsClientRepository.addLog("◄ FAIL", "${dataPair.value::class.simpleName} ${result.errorResponse}")
                    410  -> nsClientRepository.addLog("◄ GONE", "${dataPair.value::class.simpleName} ${result.errorResponse}")

                    404  -> {
                        nsClientRepository.addLog("◄ NOT_FOUND", "${dataPair.value::class.simpleName} ${result.errorResponse}")
                        if (!config.isEnabled(ExternalOptions.IGNORE_NS_V3_ERRORS) &&
                            retryUpdateLater(operation, id, isDeletion = !dataPair.value.isValid)
                        ) return false
                    }

                    else -> {
                        nsClientRepository.addLog("◄ ERROR", "${result.errorResponse} ")
                        return config.isEnabled(ExternalOptions.IGNORE_NS_V3_ERRORS)
                    }
                }
                result.identifier?.let {
                    dataPair.value.ids.nightscoutId = it
                    storeDataForDb.addToNsIdCalibrationEntries(dataPair.value)
                }
                slowDown()
                return true
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.NSCLIENT, "Upload exception", e)
            return false
        }
        return false
    }

    private suspend fun dbOperationFood(collection: String = "food", dataPair: DataSyncSelector.PairFood, progress: String, operation: Operation): Boolean {
        val call = when (operation) {
            Operation.CREATE -> nsAndroidClient?.let { return@let it::createFood }
            Operation.UPDATE -> nsAndroidClient?.let { return@let it::updateFood }
        }
        try {
            val data = dataPair.value.toNSFood()
            val id = dataPair.value.ids.nightscoutId
            nsClientRepository.addLog(
                when (operation) {
                    Operation.CREATE -> "► ADD $collection"
                    Operation.UPDATE -> "► UPDATE $collection"
                },
                when (operation) {
                    Operation.CREATE -> "Sent ${dataPair::class.simpleName} $progress"
                    Operation.UPDATE -> "Sent ${dataPair::class.simpleName} $id $progress"
                },
                Json {}.encodeToJsonElement(data)
            )
            call?.let { it(data) }?.let { result ->
                when (result.response) {
                    200  -> {
                        nsClientRepository.addLog("◄ UPDATED", "OK ${dataPair.value::class.simpleName}")
                        clearUpdateRetry(operation, id)
                    }

                    201  -> nsClientRepository.addLog("◄ ADDED", "OK ${dataPair.value::class.simpleName}")
                    400  -> nsClientRepository.addLog("◄ FAIL", "${dataPair.value::class.simpleName} ${result.errorResponse}")
                    410  -> nsClientRepository.addLog("◄ GONE", "${dataPair.value::class.simpleName} ${result.errorResponse}")

                    404  -> {
                        nsClientRepository.addLog("◄ NOT_FOUND", "${dataPair.value::class.simpleName} ${result.errorResponse}")
                        if (!config.isEnabled(ExternalOptions.IGNORE_NS_V3_ERRORS) &&
                            retryUpdateLater(operation, id, isDeletion = !dataPair.value.isValid)
                        ) return false
                    }

                    else -> {
                        nsClientRepository.addLog("◄ ERROR", "${result.errorResponse}")
                        return config.isEnabled(ExternalOptions.IGNORE_NS_V3_ERRORS)
                    }
                }
                result.identifier?.let {
                    dataPair.value.ids.nightscoutId = it
                    storeDataForDb.addToNsIdFoods(dataPair.value)
                }
                slowDown()
                return true
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.NSCLIENT, "Upload exception", e)
            return false
        }
        return false
    }

    private suspend fun dbOperationTreatments(collection: String = "treatments", dataPair: DataSyncSelector.DataPair, progress: String, operation: Operation, profile: Profile?): Boolean {
        val call = when (operation) {
            Operation.CREATE -> nsAndroidClient?.let { return@let it::createTreatment }
            Operation.UPDATE -> nsAndroidClient?.let { return@let it::updateTreatment }
        }
        when (dataPair) {
            is DataSyncSelector.PairBolus                  -> dataPair.value.toNSBolus()
            is DataSyncSelector.PairCarbs                  -> dataPair.value.toNSCarbs()
            is DataSyncSelector.PairBolusCalculatorResult  -> dataPair.value.toNSBolusWizard()
            is DataSyncSelector.PairTemporaryTarget        -> dataPair.value.toNSTemporaryTarget()
            is DataSyncSelector.PairTherapyEvent           -> dataPair.value.toNSTherapyEvent()

            is DataSyncSelector.PairTemporaryBasal         -> {
                profile ?: return true
                dataPair.value.toNSTemporaryBasal(profile)
            }

            is DataSyncSelector.PairExtendedBolus          -> {
                profile ?: return true
                dataPair.value.toNSExtendedBolus(profile)
            }

            is DataSyncSelector.PairProfileSwitch          -> dataPair.value.toNSProfileSwitch(dateUtil, decimalFormatter)
            is DataSyncSelector.PairEffectiveProfileSwitch -> dataPair.value.toNSEffectiveProfileSwitch(dateUtil)
            is DataSyncSelector.PairRunningMode            -> dataPair.value.toNSOfflineEvent()
            else                                           -> null
        }?.let { data ->
            try {
                val id = if (dataPair.value is HasIDs) (dataPair.value as HasIDs).ids.nightscoutId else ""
                nsClientRepository.addLog(
                    when (operation) {
                        Operation.CREATE -> "► ADD $collection"
                        Operation.UPDATE -> "► UPDATE $collection"
                    },
                    when (operation) {
                        Operation.CREATE -> "Sent ${dataPair::class.simpleName} $progress"
                        Operation.UPDATE -> "Sent ${dataPair::class.simpleName} $id $progress"
                    },
                    Json.encodeToJsonElement(data)
                )
                call?.let { it(data) }?.let { result ->
                    when (result.response) {
                        200  -> {
                            nsClientRepository.addLog("◄ UPDATED", "OK ${dataPair.value::class.simpleName}")
                            clearUpdateRetry(operation, id)
                        }

                        201  -> nsClientRepository.addLog("◄ ADDED", "OK ${dataPair.value::class.simpleName}")
                        400  -> nsClientRepository.addLog("◄ FAIL", "${dataPair.value::class.simpleName} ${result.errorResponse}")
                        410  -> nsClientRepository.addLog("◄ GONE", "${dataPair.value::class.simpleName} ${result.errorResponse}")

                        404  -> {
                            nsClientRepository.addLog("◄ NOT_FOUND", "${dataPair.value::class.simpleName} ${result.errorResponse}")
                            if (!config.isEnabled(ExternalOptions.IGNORE_NS_V3_ERRORS) &&
                                retryUpdateLater(operation, id, isDeletion = (dataPair.value as? HasIDs)?.isValid == false)
                            ) return false
                        }

                        else -> {
                            nsClientRepository.addLog("◄ ERROR", "${result.errorResponse} ")
                            return config.isEnabled(ExternalOptions.IGNORE_NS_V3_ERRORS)
                        }
                    }
                    result.identifier?.let {
                        when (dataPair) {
                            is DataSyncSelector.PairBolus                  -> {
                                dataPair.value.ids.nightscoutId = it
                                storeDataForDb.addToNsIdBoluses(dataPair.value)
                            }

                            is DataSyncSelector.PairCarbs                  -> {
                                dataPair.value.ids.nightscoutId = it
                                storeDataForDb.addToNsIdCarbs(dataPair.value)
                            }

                            is DataSyncSelector.PairBolusCalculatorResult  -> {
                                dataPair.value.ids.nightscoutId = it
                                storeDataForDb.addToNsIdBolusCalculatorResults(dataPair.value)
                            }

                            is DataSyncSelector.PairTemporaryTarget        -> {
                                dataPair.value.ids.nightscoutId = it
                                storeDataForDb.addToNsIdTemporaryTargets(dataPair.value)
                            }

                            is DataSyncSelector.PairTherapyEvent           -> {
                                dataPair.value.ids.nightscoutId = it
                                storeDataForDb.addToNsIdTherapyEvents(dataPair.value)
                            }

                            is DataSyncSelector.PairTemporaryBasal         -> {
                                dataPair.value.ids.nightscoutId = it
                                storeDataForDb.addToNsIdTemporaryBasals(dataPair.value)
                            }

                            is DataSyncSelector.PairExtendedBolus          -> {
                                dataPair.value.ids.nightscoutId = it
                                storeDataForDb.addToNsIdExtendedBoluses(dataPair.value)
                            }

                            is DataSyncSelector.PairProfileSwitch          -> {
                                dataPair.value.ids.nightscoutId = it
                                storeDataForDb.addToNsIdProfileSwitches(dataPair.value)
                            }

                            is DataSyncSelector.PairEffectiveProfileSwitch -> {
                                dataPair.value.ids.nightscoutId = it
                                storeDataForDb.addToNsIdEffectiveProfileSwitches(dataPair.value)
                            }

                            is DataSyncSelector.PairRunningMode            -> {
                                dataPair.value.ids.nightscoutId = it
                                storeDataForDb.addToNsIdRunningModes(dataPair.value)
                            }

                            else                                           -> {
                                throw IllegalArgumentException()
                            }
                        }
                    }
                    slowDown()
                    return true
                }
            } catch (e: Exception) {
                nsClientRepository.addLog("◄ ERROR", e.message)
                aapsLogger.error(LTag.NSCLIENT, "Upload exception", e)
                return false
            }
        }
        return false
    }

    private suspend fun dbOperation(collection: String, dataPair: DataSyncSelector.DataPair, progress: String, operation: Operation, profile: Profile?): Boolean =
        when (collection) {
            "profile"      -> dbOperationProfileStore(dataPair = dataPair, progress = progress)
            "devicestatus" -> dbOperationDeviceStatus(dataPair = dataPair as DataSyncSelector.PairDeviceStatus, progress = progress)
            // entries collection carries both sgv (PairGlucoseValue) and AAPS calibration (PairCalibrationEntry)
            "entries"      -> when (dataPair) {
                is DataSyncSelector.PairCalibrationEntry -> dbOperationCalibrations(dataPair = dataPair, progress = progress, operation = operation)
                else                                     -> dbOperationEntries(dataPair = dataPair as DataSyncSelector.PairGlucoseValue, progress = progress, operation = operation)
            }

            "food"         -> dbOperationFood(dataPair = dataPair as DataSyncSelector.PairFood, progress = progress, operation = operation)
            "treatments"   -> dbOperationTreatments(dataPair = dataPair, progress = progress, operation = operation, profile = profile)
            "settings"     -> dbOperationSettings(dataPair = dataPair, progress = progress, operation = operation)

            else           -> false
        }

    @Suppress("UNUSED_PARAMETER")
    private fun dbOperationSettings(dataPair: DataSyncSelector.DataPair, progress: String, operation: Operation): Boolean {
        // Skeleton stub. Payload/identifier/upload trigger not defined yet — see NS API3 settings collection.
        aapsLogger.debug(LTag.NSCLIENT, "dbOperationSettings: no-op ($operation, $progress)")
        nsClientRepository.addLog("► SETTINGS", "no-op")
        return true
    }

    fun storeLastLoadedSrvModified() {
        preferences.put(NsclientStringKey.V3LastModified, Json.encodeToString(LastModified.serializer(), lastLoadedSrvModified))
    }

    /**
     * The saved load times, read in onStart. A failure here stopped the whole plugin from starting, so it must not throw:
     * - A key it does not know is skipped. Until #5675 the food time was saved as "foods", and a strict read of it failed.
     * - Text that cannot be read at all gives zero times, as on a new phone, and the next round is a first load.
     */
    internal fun readLastLoadedSrvModified(): LastModified =
        runCatching { savedStateJson.decodeFromString(LastModified.serializer(), preferences.get(NsclientStringKey.V3LastModified)) }
            .getOrElse { error ->
                aapsLogger.error(LTag.NSCLIENT, "Saved load times cannot be read, starting from zero", error)
                LastModified(LastModified.Collections())
            }

    internal fun executeLoop(origin: String) {
        // After the first load, data comes over the websocket while it is up; the loop is needed only without it.
        if (initialLoadFinished && !needsPolling()) return
        if (preferences.get(NsclientBooleanKey.NsPaused)) {
            nsClientRepository.addLog("● RUN", "paused  $origin")
            return
        }
        if (!isAllowed) {
            nsClientRepository.addLog("● RUN", "$blockingReason $origin")
            return
        }
        if (nsLoadExecutor.isRunning) {
            // Don't drop: queue a follow-up. Observer in onStart fires it on idle.
            pendingLoop.store(true)
            nsClientRepository.addLog("● RUN", "Already running $origin (queued loop)")
            return
        }
        nsClientRepository.addLog("● RUN", "Starting next round $origin")
        // compareAndSet, not a lock: the same test-and-clear the pending flags above use. It is what
        // makes "was a full sync requested" and "claim it" one step.
        if (fullSyncRequested.compareAndSet(true, false)) {
            doingFullSync = true
            nsClientRepository.addLog("● RUN", "Full sync is requested")
        }
        nsClientRepository.updateStatus(status)
        nsLoadExecutor.runChain(
            listOf(
                NsLoadStep.STATUS,
                NsLoadStep.LAST_MODIFICATION,
                NsLoadStep.BG,
                NsLoadStep.TREATMENTS,
                NsLoadStep.FOODS,
                NsLoadStep.PROFILE_STORE,
                // No-op stub. When filled in, must update lastLoadedSrvModified.collections.settings,
                // otherwise isFirstLoad(SETTINGS) stays true forever.
                NsLoadStep.SETTINGS,
                NsLoadStep.DEVICE_STATUS,
                // Last on purpose: a loop subsumes an upload, which is why a pending loop wins over
                // a pending upload in the idle watchdog.
                NsLoadStep.DATA_SYNC
            )
        )
    }

    fun endFullSync() {
        doingFullSync = false
    }

    internal fun executeUpload(origin: String) {
        if (preferences.get(NsclientBooleanKey.NsPaused)) {
            nsClientRepository.addLog("● RUN", "paused")
            return
        }
        if (!isAllowed) {
            nsClientRepository.addLog("● RUN", blockingReason)
            return
        }
        if (nsLoadExecutor.isRunning) {
            // Don't drop: queue a follow-up. Observer in onStart fires it on idle.
            pendingUpload.store(true)
            nsClientRepository.addLog("● RUN", "Already running $origin (queued upload)")
            return
        }
        nsClientRepository.addLog("● RUN", "Starting upload $origin")
        nsLoadExecutor.runReplacing(NsLoadStep.DATA_SYNC)
    }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "ns_client_v3_settings",
        title = SyncStrings.ns_client_v3_title,
        items = listOf(
            StringKey.NsClientUrl,
            StringKey.NsClientAccessToken,
            PreferenceSubScreenDef(
                key = "ns_client_alarm_options",
                title = SyncStrings.ns_alarm_options,
                items = listOf(
                    BooleanKey.NsClientNotificationsFromAlarms.withNote { websocketNote() },
                    BooleanKey.NsClientNotificationsFromAnnouncements.withNote { websocketNote() },
                    IntKey.NsClientAlarmStaleData,
                    IntKey.NsClientUrgentAlarmStaleData
                )
            ),
            // Remote control: the master's allow/stop switch. The rich control lives on the Authorized clients
            // screen (with the paired-client list); this category exposes the same key on the settings screen so it
            // is reachable from search (otherwise the key has no parent screen and search dumps the user in full
            // preferences). Empty on a client — the key is hidden there (showInNsClientMode = false).
            PreferenceSubScreenDef(
                key = "ns_client_remote_control",
                title = SyncStrings.ns_remote_control_options,
                items = listOf(
                    BooleanKey.AllowClientControl
                )
            ),
            PreferenceSubScreenDef(
                key = "ns_client_connection_options",
                title = SyncStrings.connection_settings_title,
                items = listOf(
                    BooleanKey.NsClientUseCellular,
                    BooleanKey.NsClientUseRoaming,
                    BooleanKey.NsClientUseWifi,
                    StringKey.NsClientWifiSsids,
                    BooleanKey.NsClientUseOnBattery,
                    BooleanKey.NsClientUseOnCharging
                )
            ),
            PreferenceSubScreenDef(
                key = "ns_client_advanced",
                title = CoreUiStrings.advanced_settings_title,
                items = listOf(
                    BooleanKey.NsClientLogAppStart,
                    BooleanKey.NsClientCreateAnnouncementsFromErrors,
                    BooleanKey.NsClientCreateAnnouncementsFromCarbsReq,
                    BooleanKey.NsClientSlowSync
                )
            )
        ),
        icon = pluginDescription.icon
    )
}
