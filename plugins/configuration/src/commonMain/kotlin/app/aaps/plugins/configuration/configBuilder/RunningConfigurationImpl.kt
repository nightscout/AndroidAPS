package app.aaps.plugins.configuration.configBuilder

import app.aaps.core.data.model.SceneLifecycle
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.alerts.EatReminder
import app.aaps.core.interfaces.alerts.EatReminderState
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.RunningConfigurationKeys
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.scenes.ActiveSceneSnapshot
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.keys.BooleanNonKey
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
import app.aaps.plugins.configuration.ConfigurationStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.serialization.json.Json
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
    private val eatReminder: EatReminder
) : RunningConfiguration, RunningConfigurationKeys {

    // Omit null fields so the frequently-published hot doc stays small.
    private val wireJson = Json { explicitNulls = false }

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
            // A client has no sensor of its own, so it cannot work this out. It is sent again when the BG source is
            // switched (a plugin switch) or one of its keys changes, see observableKeys.
            put("calibratesInSensor", activePlugin.activeBgSource.calibratesInSensor())
            put("version", config.VERSION_NAME)
        }
    }

    // called in AAPS mode only — the small "hot" doc: the active scene and the "time to eat" timer, if any.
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
                chainSkipReason = snapshot.chainSkipReason
            )
            // Straight to a JsonElement now - the old code went through text only because org.json
            // could not read a kotlinx tree.
            put("activeScene", wireJson.encodeToJsonElement(NSActiveScene.serializer(), wire))
        }
        eatReminder.state.value?.let {
            val wire = NSEatReminder(startedAt = it.startedAt, endsAt = it.endsAt, durationMs = it.durationMs)
            put("eatReminder", wireJson.encodeToJsonElement(NSEatReminder.serializer(), wire))
        }
    }

    // All cold-synced values (plugin selection, plugin settings, scene/quick-wizard/automation/insulin
    // definitions) are declared via SyncSpec — a change to any republishes the cold doc. Their domain
    // objects self-reload from the key, so there's no reloadInternalState hook.
    // The keys of the BG sources are not synced themselves. They are here because they change `calibratesInSensor`,
    // a value the cold doc carries.
    override fun observableKeys(): List<NonPreferenceKey> = coldSyncKeys() + calibratesInSensorKeys()

    /** From every BG source, not only the active one: this list is read once, and the source can be switched later. */
    private fun calibratesInSensorKeys(): List<NonPreferenceKey> =
        activePlugin.getSpecificPluginsList(PluginType.BGSOURCE).filterIsInstance<BgSource>().flatMap { it.calibratesInSensorKeys() }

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
    // But a plain raw read would publish the literal default for computed-default keys (HardenedMode,
    // AutosensPeriod, …), mis-telling clients the master's operative value; forSync uses the computed default instead.
    // The client-control switch (HardenedMode) follows the same rule: simple mode is synced too, so the client
    // applies the same simple-mode forcing and gets the master's answer.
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
    override fun hotKeys(): List<NonPreferenceKey> = listOf(StringNonKey.ActiveScene, StringNonKey.EatReminder)

    // called in NSClient mode only — apply the cold config doc (everything except the hot state).
    override fun applyCold(configuration: NSRunningConfiguration) {
        if (!config.AAPSCLIENT) {
            aapsLogger.error(LTag.CORE, "applyCold called on non-client build — ignored")
            return
        }

        configuration.version?.let {
            nsClientRepository.addLog("◄ VERSION", "Received AAPS version $it")
            if (config.VERSION_NAME.startsWith(it).not())
                notificationManager.post(NotificationId.NSCLIENT_VERSION_DOES_NOT_MATCH, ConfigurationStrings.nsclient_version_does_not_match)
        }
        // APS/Sensitivity/Smoothing/Calibration selection is adopted via the synced ActivePlugin* keys
        // (applied below in syncedPrefs → ConfigBuilder's key observer performs the switch).

        configuration.pump?.let {
            if (preferences.get(StringKey.VirtualPumpType) != it) {
                preferences.put(StringKey.VirtualPumpType, it)
                // The driver's own description: through the concentration wrapper it is a copy when the
                // insulin is not U100, and the change would be lost.
                activePlugin.activePumpInternal.pumpDescription.fillFor(PumpType.getByDescription(it))
                pumpSync.connectNewPump(endRunning = false) // do not end running TBRs, we call this only to accept data properly
                aapsLogger.debug(LTag.CORE, "Changing pump type to $it")
            }
        }

        configuration.syncedPrefs?.let { applySyncedPrefs(it) }
        // Read-only mirror of the master's active-pump faking flag onto this client's VirtualPump. Applied verbatim
        // (incl. false, so turning it off on the master propagates); null = older master → leave the client flag as-is.
        // activePumpInternal (the real plugin) — NOT activePump, which is a PumpWithConcentration wrapper that isn't a VirtualPump.
        configuration.isFakingTempsByExtendedBoluses?.let { (activePlugin.activePumpInternal as? VirtualPump)?.fakeDataDetected = it }
        configuration.usedAutosensOnMainPhone?.let { preferences.put(BooleanNonKey.AutosensUsedOnMainPhone, it) }
        // Null is an older master that does not send it: then the client must not keep a "true" from another master.
        // Written only when it changes, so a doc that says the same does not wake the observers of the key.
        val calibratesInSensor = configuration.calibratesInSensor == true
        if (preferences.get(BooleanNonKey.SensorCalibrationOnMainPhone) != calibratesInSensor)
            preferences.put(BooleanNonKey.SensorCalibrationOnMainPhone, calibratesInSensor)
    }

    // called in NSClient mode only — apply the hot doc (the active scene and the "time to eat" timer).
    // Kept separate from [applyCold] so a cold-doc apply (which carries neither) never clears them.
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
    }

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
            chainSkipReason = chainSkipReason
        )

}
