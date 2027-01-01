package app.aaps.plugins.configuration.configBuilder

import app.aaps.core.data.model.SceneLifecycle
import app.aaps.core.data.pump.defs.SentPumpModel
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.alerts.EatReminder
import app.aaps.core.interfaces.alerts.EatReminderState
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.RunningConfigurationKeys
import app.aaps.core.interfaces.configuration.appInitializedFlow
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.pump.defs.PumpModels
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventConfigBuilderChange
import app.aaps.core.interfaces.scenes.ActiveSceneSnapshot
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.interfaces.source.CgmSensorState
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.interfaces.source.activeBgSourceOrNull
import app.aaps.core.interfaces.source.readsSensorItself
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.LongNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.BooleanNonPreferenceKey
import app.aaps.core.keys.interfaces.DoubleNonPreferenceKey
import app.aaps.core.keys.interfaces.IntNonPreferenceKey
import app.aaps.core.keys.interfaces.NonPreferenceKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.StringNonPreferenceKey
import app.aaps.core.keys.interfaces.SyncChannel
import app.aaps.core.keys.interfaces.UnitDoublePreferenceKey
import app.aaps.core.nssdk.interfaces.RunningConfiguration
import app.aaps.core.nssdk.localmodel.configuration.NSActiveScene
import app.aaps.core.nssdk.localmodel.configuration.NSEatReminder
import app.aaps.core.nssdk.localmodel.configuration.NSRunningConfiguration
import app.aaps.core.objects.extensions.toJson
import app.aaps.core.objects.extensions.toScene
import app.aaps.plugins.configuration.ConfigurationStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@ContributesBinding(AppScope::class, binding = binding<RunningConfiguration>())
@ContributesBinding(AppScope::class, binding = binding<RunningConfigurationKeys>())
@SingleIn(AppScope::class)
@Inject
class RunningConfigurationImpl(
    private val activePlugin: ActivePlugin,
    private val activeSceneSync: ActiveSceneSync,
    private val preferences: Preferences,
    private val aapsLogger: AAPSLogger,
    private val config: Config,
    private val pumpSync: PumpSync,
    private val notificationManager: NotificationManager,
    private val nsClientRepository: NSClientRepository,
    private val constraintsChecker: ConstraintsChecker,
    private val eatReminder: EatReminder,
    private val dateUtil: DateUtil,
    private val rxBus: RxBus,
    private val nsClientSource: NSClientSource,
    private val pumpModels: PumpModels
) : RunningConfiguration, RunningConfigurationKeys {

    // Omit null fields so the frequently-published hot doc stays small. A newer master may send fields we do not know.
    private val wireJson = Json {
        explicitNulls = false
        ignoreUnknownKeys = true
    }

    /** The sensor state in the hot doc built last, as the clients get it. Null before the first one. */
    private val sentSensorState = MutableStateFlow<CgmSensorState?>(null)

    // called in AAPS mode only
    override fun configuration(): JsonObject {
        // Before init completes no pump is selected yet, and activePump.isInitialized() would throw
        // "No pump selected" (PluginStore.activePumpInternal) instead of returning false. Treat
        // "app not initialized" as the one state with nothing to send and return the empty doc —
        // RunningConfigurationPublisher skips an empty payload and retries once init completes.
        if (!config.appInitialized) return JsonObject(emptyMap())
        val pumpInterface = activePlugin.activePump

        // Plugin selection + settings + scene definitions all ride the generic key-sync path now
        // (ActivePlugin* keys + the flat syncedPrefs cold block).
        return buildJsonObject {
            put("syncedPrefs", buildSyncedPrefs())
            // A pump that is not initialized (a pod change, nothing paired yet) only leaves out what comes from the
            // pump. A client keeps its own values then. The rest must still go out: without the client-control switch
            // in syncedPrefs and the roster, a client shows a master that is online as offline.
            if (pumpInterface.isInitialized()) {
                put("pump", pumpInterface.model().description)
                put("pumpModel", wireJson.encodeToJsonElement(SentPumpModel.serializer(), SentPumpModel(pumpInterface.model())))
                // Mirror the master's active-pump faking flag READ-ONLY to clients (so a follower's VirtualPump shows the
                // right EB capability + interprets emulated-temp EBs correctly) — computed here on the master, never on the client.
                // Reads activePump (the wrapper, which delegates to the real pump on the master); applyCold instead casts
                // activePumpInternal because a client only has VirtualPump (not the PumpWithConcentration wrapper).
                // Stays a real JSON boolean, as it was with org.json - everything under syncedPrefs is a string, this is not.
                put("isFakingTempsByExtendedBoluses", pumpInterface.isFakingTempsByExtendedBoluses)
            }
            // Computed from cold settings (the autosens and dynamic ISF switches, the APS plugin), so it goes in the cold
            // doc, which is sent when they change. The hot doc is sent only when the scene changes.
            put("usedAutosensOnMainPhone", constraintsChecker.isAutosensModeEnabled().value())
            // A client has the urgent low alarm only when this is true. A switch of the BG source sends the cold doc again.
            put("readsSensorItself", activePlugin.readsSensorItself())
            // A client offers Calibration from it. Without a BG source a calibration goes to AAPS, as on this phone.
            put("calibrationMode", (activePlugin.activeBgSourceOrNull()?.calibrationMode ?: CalibrationMode.AAPS).name)
            put("version", config.VERSION_NAME)
        }
    }

    // called in AAPS mode only — the small "hot" doc: the active scene, the "time to eat" timer, if any, the BG alarm
    // silences given for every phone (step 2f), and what the BG source tells about its sensors.
    override fun hotConfiguration(): JsonObject = buildJsonObject {
        activeSceneSync.activeSceneSnapshot()?.let { snapshot ->
            // Serialize from the wire DTO so the field set stays in lockstep with
            // [NSActiveScene] (no hand-maintained put() list to drift). explicitNulls=false
            // keeps the doc small by omitting not-yet-resolved NS ids.
            val wire = NSActiveScene(
                sceneId = snapshot.sceneId,
                activatedAt = snapshot.activatedAt,
                durationMs = snapshot.durationMs,
                lifecycle = snapshot.lifecycle.name,
                ttNsId = snapshot.ttNsId,
                psNsId = snapshot.psNsId,
                rmNsId = snapshot.rmNsId,
                teNsId = snapshot.teNsId,
                chainSkipReason = snapshot.chainSkipReason,
                scene = snapshot.scene?.toJson()
            )
            // Straight to a JsonElement now - the old code went through text only because org.json
            // could not read a kotlinx tree.
            put("activeScene", wireJson.encodeToJsonElement(NSActiveScene.serializer(), wire))
        }
        eatReminder.state.value?.let {
            val wire = NSEatReminder(startedAt = it.startedAt, endsAt = it.endsAt, durationMs = it.durationMs)
            put("eatReminder", wireJson.encodeToJsonElement(NSEatReminder.serializer(), wire))
        }
        // As the master keeps them, the master's own and the ones its clients sent; a client checks each one again
        (runCatching { Json.parseToJsonElement(preferences.get(StringNonKey.AlertSharedSilences)) }.getOrNull() as? JsonArray)
            ?.takeIf { it.isNotEmpty() }
            ?.let { put("alertSilences", it) }
        activeSensorState().value.forClients()
            .also { sentSensorState.value = it }
            .takeIf { it != CgmSensorState() }
            ?.let { put("sensorState", wireJson.encodeToJsonElement(CgmSensorState.serializer(), it)) }
    }

    private fun activeSensorState() = activePlugin.activeBgSourceOrNull()?.sensorState ?: CgmSensorState.NONE

    // The BG source is looked up when the app is ready: the publisher starts while the plugins are still being loaded, and
    // the start sends no EventConfigBuilderChange.
    // Compared with the last doc, not with the last state seen here: a change during the upload at the start is not lost.
    // Before the first doc nothing is sent from here, because that doc carries the state anyway.
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun hotChanges(): Flow<Unit> =
        config.appInitializedFlow
            .filter { it }
            .flatMapLatest { rxBus.toFlow(EventConfigBuilderChange::class).map { }.onStart { emit(Unit) } }
            .flatMapLatest { activeSensorState() }
            .combine(sentSensorState) { now, sent -> sent != null && !isSameForClients(sent, now.forClients()) }
            .filter { it }
            .map { }

    // All cold-synced values (plugin selection, plugin settings, scene/quick-wizard/automation/insulin
    // definitions) are declared via SyncSpec — a change to any republishes the cold doc. Their domain
    // objects self-reload from the key, so there's no reloadInternalState hook.
    override fun observableKeys(): List<NonPreferenceKey> = coldSyncKeys()

    /** Plain preference keys declared to ride the cold running-config doc via [SyncChannel.Cold]. */
    private fun coldSyncKeys(): List<NonPreferenceKey> =
        preferences.getSyncKeys().filter { it.sync?.channel == SyncChannel.Cold }

    // Flat {keyString: valueAsString} block of cold synced prefs. Values serialized as strings so the
    // wire stays a Map<String, String> regardless of the key's underlying type. Boolean/String/Int/
    // UnitDouble are supported (see the `when` below); other types are skipped with a warning.
    //
    // Sync the persisted value via get(..., forSync = true): the user's stored setting, falling back to the
    // COMPUTED default (calculatedDefaultValue) when unset, but WITHOUT simple-mode presentation forcing.
    // Rationale: simple-mode / defaultedBySM is a per-device presentation choice, so the underlying user setting
    // must travel and each device re-applies its own mode logic on read — hence NOT the full effective getter.
    // But a plain raw read would publish the literal default for computed-default keys
    // (AutosensPeriod, …), mis-telling clients the master's operative value; forSync uses the computed default instead.
    // Every value here is written as a JSON *string*, including numbers and booleans. That is the
    // existing wire format and the client parses it back that way, so it is kept as is.
    private fun buildSyncedPrefs(): JsonObject = buildJsonObject {
        coldSyncKeys().forEach { key ->
            when (key) {
                is BooleanNonPreferenceKey -> put(key.key, preferences.get(key, forSync = true).toString())
                is StringNonPreferenceKey  -> put(key.key, preferences.get(key))
                is IntNonPreferenceKey     -> put(key.key, preferences.get(key, forSync = true).toString())
                is DoubleNonPreferenceKey  -> put(key.key, preferences.get(key).toString())   // no computed default → raw
                is UnitDoublePreferenceKey -> put(key.key, preferences.getRaw(key).toString())   // raw mg/dl, 1:1
                else                       -> aapsLogger.warn(LTag.CORE, "syncedPrefs: unsupported key type for ${key.key}")
            }
        }
    }

    // Apply master-published synced prefs on the client. "Master wins": adopt verbatim via putRemote
    // (which suppresses the client→master echo and floors the modified stamp; the wire carries no
    // per-key lastModified yet). A later client edit out-stamps it via max(stored+1, now()).
    /**
     * `putRemote(key, value, 0L)`: the trailing `0L` is the lastModified stamp. Passing `0L` floors
     * the stamp to the minimum so any later user edit (stamped with `max(stored+1, now())`) always
     * out-wins this remotely-adopted value under last-write-wins.
     */
    private fun applySyncedPrefs(prefs: Map<String, String>) {
        prefs.forEach { (keyString, valueString) ->
            val key = preferences.get(keyString) ?: return@forEach
            when (key) {
                is BooleanNonPreferenceKey -> valueString.toBooleanStrictOrNull()?.let { preferences.putRemote(key, it, 0L) }
                is StringNonPreferenceKey  -> preferences.putRemote(key, valueString, 0L)
                is IntNonPreferenceKey     -> valueString.toIntOrNull()?.let { preferences.putRemote(key, it, 0L) }
                is DoubleNonPreferenceKey  -> valueString.toDoubleOrNull()?.let { preferences.putRemote(key, it, 0L) }
                is UnitDoublePreferenceKey -> valueString.toDoubleOrNull()?.let { preferences.putRemote(key, it, 0L) }   // raw mg/dl
                else                       -> aapsLogger.warn(LTag.CORE, "syncedPrefs: unsupported key type for $keyString")
            }
        }
    }

    // Runtime state — published to the separate "hot" doc, not the cold config doc.
    override fun hotKeys(): List<NonPreferenceKey> = listOf(StringNonKey.ActiveScene, StringNonKey.EatReminder, StringNonKey.AlertSharedSilences)

    /**
     * Warns when this client runs another AAPS version than the master. The master's settings doc comes with every
     * push and every settings load, many times a day, so the warning is posted at most once a day: posted each
     * time, it came back right after the user dismissed it. When the versions match again, a warning still shown
     * goes away, and the next difference is told at once.
     */
    private fun checkVersion(masterVersion: String) {
        if (sameAppVersion(config.VERSION_NAME, masterVersion)) {
            if (preferences.get(LongNonKey.NsClientVersionWarnedAt) != 0L) {
                notificationManager.dismiss(NotificationId.NSCLIENT_VERSION_DOES_NOT_MATCH)
                preferences.put(LongNonKey.NsClientVersionWarnedAt, 0L)
            }
            return
        }
        val now = dateUtil.now()
        // A warning "in the future" means the clock went back: warn now rather than stay quiet for longer than a day
        if (now - preferences.get(LongNonKey.NsClientVersionWarnedAt) in 0 until VERSION_WARNING_INTERVAL_MS) return
        notificationManager.post(NotificationId.NSCLIENT_VERSION_DOES_NOT_MATCH, ConfigurationStrings.nsclient_version_does_not_match)
        preferences.put(LongNonKey.NsClientVersionWarnedAt, now)
    }

    // called in NSClient mode only — apply the cold config doc (everything except the hot state).
    override suspend fun applyCold(configuration: NSRunningConfiguration) {
        if (!config.AAPSCLIENT) {
            aapsLogger.error(LTag.CORE, "applyCold called on non-client build — ignored")
            return
        }

        configuration.version?.let { masterVersion ->
            nsClientRepository.addLog("◄ VERSION", "Received AAPS version $masterVersion")
            checkVersion(masterVersion)
        }
        // APS/Sensitivity/Smoothing/Calibration selection is adopted via the synced ActivePlugin* keys
        // (applied below in syncedPrefs → ConfigBuilder's key observer performs the switch).

        configuration.pump?.let { name ->
            val sentModel = configuration.pumpModel?.toString().orEmpty()
            val isOtherPump = preferences.get(StringKey.VirtualPumpType) != name
            // The same pump can come with other limits, after an update of the master.
            if (isOtherPump || preferences.get(StringNonKey.MasterPumpModel) != sentModel) {
                // Before the name: the virtual pump reads both when the name changes.
                preferences.put(StringNonKey.MasterPumpModel, sentModel)
                if (isOtherPump) preferences.put(StringKey.VirtualPumpType, name)
                // The driver's own description: through the concentration wrapper it is a copy when the
                // insulin is not U100, and the change would be lost.
                activePlugin.activePumpInternal.pumpDescription.fillFor(pumpModels.ofMaster(name, sentModel))
                aapsLogger.debug(LTag.CORE, "Changing pump type to $name")
            }
            if (isOtherPump) pumpSync.connectNewPump(endRunning = false) // do not end running TBRs, we call this only to accept data properly
        }

        configuration.syncedPrefs?.let { applySyncedPrefs(it) }
        // Read-only mirror of the master's active-pump faking flag onto this client's VirtualPump. Applied verbatim
        // (incl. false, so turning it off on the master propagates); null = older master → leave the client flag as-is.
        // activePumpInternal (the real plugin) — NOT activePump, which is a PumpWithConcentration wrapper that isn't a VirtualPump.
        configuration.isFakingTempsByExtendedBoluses?.let { (activePlugin.activePumpInternal as? VirtualPump)?.fakeDataDetected = it }
        configuration.usedAutosensOnMainPhone?.let { preferences.put(BooleanNonKey.AutosensUsedOnMainPhone, it) }
        // Nothing in the doc is false, and not "keep the last one": a master that does not send it has no CGM driver
        preferences.put(BooleanNonKey.MasterReadsSensor, configuration.readsSensorItself == true)
        // Empty from an older master: the client then offers Calibration only with the calibration plugin, as before
        preferences.put(StringNonKey.MasterCalibrationMode, configuration.calibrationMode.orEmpty())
    }

    // called in NSClient mode only — apply the hot doc (what runs now on the master).
    // Kept separate from [applyCold] so a cold-doc apply (which carries nothing of it) never clears it.
    override fun applyHot(configuration: NSRunningConfiguration) {
        if (!config.AAPSCLIENT) {
            aapsLogger.error(LTag.CORE, "applyHot called on non-client build — ignored")
            return
        }
        // activeScene: null on the wire means "no scene active" — clear locally.
        // Always pass through (even null) so master-side dismissal propagates.
        activeSceneSync.applyActiveScene(configuration.activeScene?.toSnapshot())
        // Same for the timer: null means none (or an older master that does not send it).
        eatReminder.applyRemote(configuration.eatReminder?.let { EatReminderState(startedAt = it.startedAt, endsAt = it.endsAt, durationMs = it.durationMs) })
        // The master's BG alarm silences given for every phone; the BG alarms apply each new one (null: none)
        preferences.put(StringNonKey.AlertSharedSilences, configuration.alertSilences?.toString() ?: "[]")
        // What the master's BG source tells about its sensors (null: nothing). One we cannot read is shown as nothing too.
        nsClientSource.showMasterSensorState(configuration.sensorState?.toSensorState() ?: CgmSensorState())
    }

    private fun JsonObject.toSensorState(): CgmSensorState? =
        runCatching { wireJson.decodeFromJsonElement(CgmSensorState.serializer(), this) }
            .onFailure { aapsLogger.error(LTag.CORE, "The sensor state of the master cannot be read", it) }
            .getOrNull()

    private fun NSActiveScene.toSnapshot() =
        ActiveSceneSnapshot(
            sceneId = sceneId,
            activatedAt = activatedAt,
            durationMs = durationMs,
            // null on the wire = pre-lifecycle master, treat as ACTIVE.
            // Forward-compat: an unknown lifecycle string (newer master adds a value this build doesn't
            // know) → valueOf returns null via runCatching → falls through to ACTIVE as well.
            lifecycle = lifecycle?.let { runCatching { SceneLifecycle.valueOf(it) }.getOrNull() }
                ?: SceneLifecycle.ACTIVE,
            ttNsId = ttNsId,
            psNsId = psNsId,
            rmNsId = rmNsId,
            teNsId = teNsId,
            chainSkipReason = chainSkipReason,
            scene = scene?.toScene()
        )

}

/** How often a client warns at most that its AAPS version differs from the master's. */
private val VERSION_WARNING_INTERVAL_MS = T.days(1).msecs()

/**
 * The ending a build flavour adds to the version name (see app/build.gradle.kts): "-pumpcontrol", "-aapsclient",
 * "-aapsclient2", "-aapsclient3". The full build has none.
 */
private val FLAVOUR_ENDING = Regex("""-(pumpcontrol|aapsclient\d*)$""")

/**
 * True when [client] and [master] are the same AAPS version. The flavour ending is not part of the version, so it is
 * left out on both sides: "4.0.2-dev-a-aapsclient" and "4.0.2-dev-a-pumpcontrol" match. The rest must be equal.
 * Before, the client checked only that its name starts with the master's: a pump control master never matched,
 * and "4.0.10" passed for a master on "4.0.1".
 */
internal fun sameAppVersion(client: String, master: String): Boolean =
    client.replace(FLAVOUR_ENDING, "") == master.replace(FLAVOUR_ENDING, "")
