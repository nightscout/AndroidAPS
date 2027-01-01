package app.aaps.plugins.configuration.configBuilder

import app.aaps.core.data.model.TE
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.aps.APS
import app.aaps.core.interfaces.aps.Sensitivity
import app.aaps.core.interfaces.calibration.Calibration
import app.aaps.core.interfaces.configuration.AppExit
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.configuration.PLUGIN_SETTLE_WAIT
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.EnforcedState
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventAppExit
import app.aaps.core.interfaces.rx.events.EventConfigBuilderChange
import app.aaps.core.interfaces.smoothing.Smoothing
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.activeBgSourceOrNull
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.keys.BooleanComposedKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.plugins.configuration.ConfigurationStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// Scoped, so every caller shares one config builder.
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class ConfigBuilderImpl(
    private val aapsLogger: AAPSLogger,
    private val rh: TextResolver,
    private val preferences: Preferences,
    private val rxBus: RxBus,
    private val activePlugin: ActivePlugin,
    private val uel: UserEntryLogger,
    private val pumpSync: PumpSync,
    private val appExit: AppExit,
    private val config: Config,
    private val persistenceLayer: PersistenceLayer
) : ConfigBuilder {

    private val scope = CoroutineScope(Dispatchers.Default + Job())

    override fun initialize(): List<Job> {
        // Collected and returned, not dropped: these are only scheduled, so without waiting for them the
        // caller carries on against plugins that are enabled but not yet started. That is the difference
        // that made the two start paths give different guarantees (plan bug 12) - applyConfiguration below
        // waits, this one left it to the caller and nobody did it.
        val started = loadSettings() + applyEnforcedPluginStates()
        // Seed the synthetic ActivePlugin mirror from the local selection — MASTER ONLY. On a client this is
        // intentionally skipped: now that these keys are Bidirectional, a startup put would publish the
        // client's (possibly stale) local selection and clobber the master. The client's mirror is instead
        // driven by the master's push and by the client's own gated switches (both already non-clobbering).
        if (!config.AAPSCLIENT) regenerateActivePluginKeys()
        startActivePluginObservers()   // adopt sync-driven selection changes (master↔client)
        observeSensorLifetime()
        return started
    }

    override suspend fun applyConfiguration() {
        // Same three steps as initialize(), but the plugin jobs are collected and waited for.
        val sourceBefore = activePlugin.activeBgSourceOrNull()
        val started = loadSettings() + applyEnforcedPluginStates()
        onBgSourceChanged(sourceBefore)   // an imported configuration can select another BG source
        if (!config.AAPSCLIENT) regenerateActivePluginKeys()
        startActivePluginObservers()
        observeSensorLifetime()
        // Bounded, because a plugin's onStop/onStart may itself wait on something - a pump driver
        // disconnecting, for one - and the caller of this holds the command queue while it runs. A
        // plugin that will not settle must not take the queue down with it; the timeout logs and
        // moves on, leaving that plugin to finish in its own time.
        val settled = withTimeoutOrNull(PLUGIN_SETTLE_WAIT) { started.joinAll() }
        if (settled == null)
            aapsLogger.warn(LTag.CONFIGBUILDER, "Plugins did not settle within $PLUGIN_SETTLE_WAIT after applying configuration")
        // Tell the app the selection changed. `initialize` has no need to - nothing is on screen yet -
        // but this runs on a live app, and without it the change is invisible: every screen holding the
        // old active plugin keeps drawing it. Importing a file that selects a different pump left the
        // whole UI still showing the previous one, which is what `performPluginSwitch` emits these for.
        rxBus.send(EventConfigBuilderChange())
        _activeSelectionChanges.tryEmit(Unit)
        logPluginStatus()
    }

    // ---- Active-plugin selection as synced keys (PR2: dual-write; the bespoke RunningConfiguration fields
    // still serialize/apply in parallel until a later PR removes them). ----

    /** Synthetic ActivePlugin key per SINGLE-SELECT category; null for multi-select. The type→key NAME map
     *  must live here (StringNonKey is not visible to core:data/PluginType). Exhaustive — no `else`, so adding
     *  a PluginType is a compile-forced decision. This wiring is guarded against the PluginType.singleSelect /
     *  selectionSyncs SSOT in ConfigBuilderImplTest, so the key set and the flags can't drift.
     *  internal (not private) only so that test can reach it. */
    internal fun activePluginKey(type: PluginType): StringNonKey? = when (type) {
        PluginType.APS                                                               -> StringNonKey.ActivePluginAps
        PluginType.SENSITIVITY                                                       -> StringNonKey.ActivePluginSensitivity
        PluginType.SMOOTHING                                                         -> StringNonKey.ActivePluginSmoothing
        PluginType.CALIBRATION                                                       -> StringNonKey.ActivePluginCalibration
        PluginType.PUMP                                                              -> StringNonKey.ActivePluginPump
        PluginType.BGSOURCE                                                          -> StringNonKey.ActivePluginBgSource
        PluginType.GENERAL, PluginType.CONSTRAINTS, PluginType.LOOP, PluginType.SYNC -> null  // multi-select: no single active
    }

    // SSOT = PluginType.selectionSyncs (the activePluginKey wiring is guarded against it in ConfigBuilderImplTest).
    override val syncedSelectionTypes: List<PluginType> = PluginType.entries.filter { it.selectionSyncs }

    // Post-commit refresh signal for the Configuration screen — emitted from performPluginSwitch AFTER the
    // selection is fully applied (plugin state + storeSettings). Deliberately NOT the raw key flow: that
    // fires on putRemote, which on a client→master adoption races the observer's performPluginSwitch, so a
    // consumer would refresh BEFORE the switch and show the previous selection.
    private val _activeSelectionChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val activeSelectionChanges: Flow<Unit> = _activeSelectionChanges.asSharedFlow()

    private fun activeIdOf(type: PluginType): String =
        activePlugin.getSpecificPluginsList(type).firstOrNull { it.isEnabled(type) }?.pluginId ?: ""

    /** Write the synthetic key from the current selection; guarded against no-op writes (avoids spurious publishes). */
    private fun syncActivePluginKey(type: PluginType) {
        val key = activePluginKey(type) ?: return
        val id = activeIdOf(type)
        if (preferences.get(key) != id) preferences.put(key, id)
    }

    private fun regenerateActivePluginKeys() = PluginType.entries.forEach { syncActivePluginKey(it) }

    /** Adopt a sync-driven ActivePlugin change by switching the plugin. Runs on BOTH master and client — the
     *  master must adopt client→master pushes (Bidirectional); a client-only gate is the known automation
     *  regression. Echo is broken by `!isEnabled`: a self-write always names the currently-enabled plugin, so
     *  it self-skips; only a genuinely different (remote) selection switches (setPluginEnabled does the lifecycle). */
    // Cancelled and relaunched on every call, so this is idempotent. It has to be: `applyConfiguration`
    // runs it again on a live app, and a second collector per key would mean every later selection
    // change - including one pushed by the master - ran performPluginSwitch twice, silently, once more
    // for each import the user had done in that session.
    private val activePluginObservers = mutableListOf<Job>()

    private fun startActivePluginObservers() {
        activePluginObservers.forEach { it.cancel() }
        activePluginObservers.clear()
        syncedSelectionTypes.forEach { type ->
            val key = activePluginKey(type) ?: return@forEach
            activePluginObservers += scope.launch {
                preferences.observe(key).drop(1).collect { incoming ->
                    if (incoming.isEmpty()) return@collect
                    val plugin = activePlugin.getSpecificPluginsList(type).firstOrNull { it.pluginId == incoming } ?: return@collect
                    if (!plugin.isEnabled(type)) performPluginSwitch(plugin, true, type)
                }
            }
        }
    }

    /**
     * Brings every plugin's state in line with what this build enforces.
     *
     * Returns the start jobs, for a caller that has to wait for them (see [applyConfiguration]). A forced-off
     * plugin is stopped here for the same reason a forced-on one is started: `isEnabled` already answers
     * correctly either way, but the state has to follow so `onStop` runs and its work is torn down.
     */
    private fun applyEnforcedPluginStates(): List<Job> =
        activePlugin.getPluginsList().mapNotNull { plugin ->
            when (plugin.enforcedState()) {
                EnforcedState.Enabled  -> plugin.setPluginEnabled(plugin.getType(), true)
                EnforcedState.Disabled -> plugin.setPluginEnabled(plugin.getType(), false)
                null                   -> null
            }
        }

    override fun storeSettings(from: String) {
        aapsLogger.debug(LTag.CONFIGBUILDER, "Storing settings from: $from")
        // Jobs ignored on purpose: storeSettings runs on a live app where the selection is already
        // settled, so verify normally elects nothing and schedules nothing. The path that must wait is
        // applyConfiguration, and it goes through loadSettings.
        activePlugin.verifySelectionInCategories()
        for (p in activePlugin.getPluginsList()) {
            val type = p.getType()
            if (p.enforcedState() != null) continue   // enforced: nothing to persist, so lifting it returns the user to their own choice
            savePref(p, type)
        }
    }

    private fun savePref(p: PluginBase, type: PluginType) {
        val composed = composedKeyFor(p, type)
        preferences.put(BooleanComposedKey.ConfigBuilderEnabled, composed, value = p.isEnabled())
        aapsLogger.debug(LTag.CONFIGBUILDER, "Storing: " + BooleanComposedKey.ConfigBuilderEnabled.composeKey(composed) + ":" + p.isEnabled())
    }

    /** Returns the start/stop jobs, for a caller that has to wait for them (see [applyConfiguration]). */
    private fun loadSettings(): List<Job> {
        aapsLogger.debug(LTag.CONFIGBUILDER, "Loading stored settings")
        val jobs = activePlugin.getPluginsList().mapNotNull { p -> loadPref(p, p.getType()) }
        // verifySelectionInCategories elects the active plugin per category, and electing one enables it.
        // Its jobs belong in the same list, or applyConfiguration would wait only for the plugins loadPref
        // touched and carry on while a plugin elected here was still starting.
        return jobs + activePlugin.verifySelectionInCategories()
    }

    private fun loadPref(p: PluginBase, type: PluginType): Job? {
        val composed = composedKeyFor(p, type)
        val existing = preferences.getIfExists(BooleanComposedKey.ConfigBuilderEnabled, composed)
        val job =
            if (existing != null) p.setPluginEnabled(type, existing)
            else if (p.getType() == type && p.enforcedState() == EnforcedState.Enabled) p.setPluginEnabled(type, true)
            else null
        aapsLogger.debug(LTag.CONFIGBUILDER, "Loaded: " + BooleanComposedKey.ConfigBuilderEnabled.composeKey(composed) + ":" + p.isEnabled(type))
        return job
    }

    private fun logPluginStatus() {
        for (p in activePlugin.getPluginsList()) {
            aapsLogger.debug(
                LTag.CONFIGBUILDER, p.name + ":" +
                    (if (p.isEnabled(PluginType.GENERAL)) " GENERAL" else "") +
                    (if (p.isEnabled(PluginType.SENSITIVITY)) " SENSITIVITY" else "") +
                    (if (p.isEnabled(PluginType.APS)) " APS" else "") +
                    (if (p.isEnabled(PluginType.PUMP)) " PUMP" else "") +
                    (if (p.isEnabled(PluginType.CONSTRAINTS)) " CONSTRAINTS" else "") +
                    (if (p.isEnabled(PluginType.LOOP)) " LOOP" else "") +
                    (if (p.isEnabled(PluginType.BGSOURCE)) " BGSOURCE" else "") +
                    (if (p.isEnabled(PluginType.SYNC)) " SYNC" else "") +
                    (if (p.isEnabled(PluginType.SMOOTHING)) " SMOOTHING" else "") +
                    if (p.isEnabled(PluginType.CALIBRATION)) " CALIBRATION" else ""
            )
        }
    }

    override suspend fun requestPluginSwitch(plugin: PluginBase, enabled: Boolean, type: PluginType): String? {
        return when {
            plugin.getType() == PluginType.PUMP && plugin.name != rh.gs(CoreUiStrings.virtual_pump) -> {
                val allowHardwarePump = preferences.get(BooleanNonKey.AllowHardwarePump)
                if (allowHardwarePump) {
                    switchPump(plugin, enabled, type)
                    null
                } else {
                    rh.gs(ConfigurationStrings.allow_hardware_pump_text)
                }
            }

            plugin.getType() == PluginType.PUMP                                                                 -> {
                switchPump(plugin, enabled, type)
                null
            }

            else                                                                                                -> {
                performPluginSwitch(plugin, enabled, type)
                null
            }
        }
    }

    /**
     * AAPS forgets the old pump before the new driver starts. A driver can write a record while it starts, as the note of
     * an alert. With the old pump still registered, that record was refused and the user was told that data comes from a
     * different pump.
     *
     * A switch that has started goes on to its end, also when the caller is cancelled, as by a closed screen: else the old
     * pump would be forgotten and still be the active one.
     */
    private suspend fun switchPump(plugin: PluginBase, enabled: Boolean, type: PluginType) = withContext(NonCancellable) {
        pumpSync.connectNewPump()
        performPluginSwitch(plugin, enabled, type)
    }

    override suspend fun confirmPumpPluginSwitch(plugin: PluginBase, enabled: Boolean, type: PluginType) {
        switchPump(plugin, enabled, type)
        preferences.put(BooleanNonKey.AllowHardwarePump, true)
        scope.launch {
            uel.log(
                action = Action.HW_PUMP_ALLOWED,
                source = Sources.ConfigBuilder,
                note = plugin.name,
                value = ValueWithUnit.SimpleString(plugin.pluginDescription.pluginName?.let { rh.gsNotLocalised(it) } ?: plugin.pluginId)
            )
        }
        aapsLogger.debug(LTag.PUMP, "First time HW pump allowed!")
    }

    override fun performPluginSwitch(changedPlugin: PluginBase, enabled: Boolean, type: PluginType) {
        if (!config.AAPSCLIENT) {
            if (enabled && !changedPlugin.isEnabled()) {
                scope.launch {
                    uel.log(
                        Action.PLUGIN_ENABLED, Sources.ConfigBuilder, null,
                        ValueWithUnit.SimpleString(changedPlugin.pluginDescription.pluginName?.let { rh.gsNotLocalised(it) } ?: changedPlugin.pluginId)
                    )
                }
            } else if (!enabled) {
                scope.launch {
                    uel.log(
                        Action.PLUGIN_DISABLED, Sources.ConfigBuilder, null,
                        ValueWithUnit.SimpleString(changedPlugin.pluginDescription.pluginName?.let { rh.gsNotLocalised(it) } ?: changedPlugin.pluginId)
                    )
                }
            }
        }
        val sourceBefore = activePlugin.activeBgSourceOrNull()
        changedPlugin.setPluginEnabled(type, enabled)
        processOnEnabledCategoryChanged(changedPlugin, type)
        storeSettings("RemoteConfiguration")
        onBgSourceChanged(sourceBefore)   // after storeSettings: the new source is active only once the selection is verified
        syncActivePluginKey(type)   // mirror the new selection into the synced ActivePlugin key (echo-guarded)
        rxBus.send(EventConfigBuilderChange())
        _activeSelectionChanges.tryEmit(Unit)   // post-commit: refresh the Configuration screen after the switch is applied
        logPluginStatus()
    }

    private var sensorLifetimeObserver: Job? = null

    /**
     * Keeps the lifetime the active BG source reports in `IntNonKey.SensorLifetimeHours`, so no driver writes the key.
     * Written only when it changes: it syncs out. An unknown lifetime (0) keeps the last one, see
     * [BgSource.sensorLifetimeHours]. Safe to call again: the observer before it ends. Master only, as [onBgSourceChanged].
     */
    private fun observeSensorLifetime() {
        sensorLifetimeObserver?.cancel()
        if (config.AAPSCLIENT) return
        val source = activePlugin.activeBgSourceOrNull() ?: return
        sensorLifetimeObserver = scope.launch {
            source.sensorLifetimeHours.collect { hours ->
                if (hours > 0 && preferences.get(IntNonKey.SensorLifetimeHours) != hours) preferences.put(IntNonKey.SensorLifetimeHours, hours)
            }
        }
    }

    /**
     * What belongs to the BG source in use, when the active source really changed.
     *
     * - The sensor lifetime becomes the new source's ([BgSource.sensorLifetimeHours], 0 when it does not know it), so
     *   the sensor age limits of the old sensor do not stay.
     * - A calibration pairs a finger stick with a reading of the BG source in use at that time. Another source gives
     *   other readings, so the pairs no longer fit it. The pairs of the current sensor session are marked invalid: the
     *   calibration plugin uses only those. Older ones it never uses again, and without a session start it corrects
     *   nothing.
     *
     * Master only. A client has no source of its own: the lifetime reaches it with the synced settings, the invalid
     * entries through Nightscout. No confirmation: switching the source is the user's own decision, and the pairs are
     * useless after it. Each entry is logged as removed, with the new source as the note.
     */
    private fun onBgSourceChanged(sourceBefore: BgSource?) {
        if (config.AAPSCLIENT) return
        val sourceAfter = activePlugin.activeBgSourceOrNull()
        if (sourceBefore == null || sourceAfter == null || sourceBefore === sourceAfter) return
        sensorLifetimeObserver?.cancel()
        preferences.put(IntNonKey.SensorLifetimeHours, sourceAfter.sensorLifetimeHours.value)
        observeSensorLifetime()
        val note = (sourceAfter as? PluginBase)?.let { plugin -> plugin.pluginDescription.pluginName?.let { rh.gsNotLocalised(it) } ?: plugin.pluginId }
        scope.launch {
            val sessionStart = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SENSOR_CHANGE)?.timestamp ?: return@launch
            val entries = persistenceLayer.getValidCalibrationEntriesSince(sessionStart)
            if (entries.isNotEmpty()) aapsLogger.info(LTag.CONFIGBUILDER, "BG source changed to $note: ${entries.size} calibrations reset")
            entries.forEach { persistenceLayer.invalidateCalibrationEntry(it.id, Action.CALIBRATION_REMOVED, Sources.ConfigBuilder, note, emptyList()) }
        }
    }

    override fun processOnEnabledCategoryChanged(changedPlugin: PluginBase, type: PluginType) {
        var pluginsInCategory: ArrayList<PluginBase>? = null
        when {
            type == PluginType.SENSITIVITY -> pluginsInCategory = activePlugin.getSpecificPluginsListByInterface(Sensitivity::class)
            type == PluginType.SMOOTHING   -> pluginsInCategory = activePlugin.getSpecificPluginsListByInterface(Smoothing::class)
            type == PluginType.CALIBRATION -> pluginsInCategory = activePlugin.getSpecificPluginsListByInterface(Calibration::class)
            type == PluginType.APS         -> pluginsInCategory = activePlugin.getSpecificPluginsListByInterface(APS::class)
            type == PluginType.BGSOURCE    -> pluginsInCategory = activePlugin.getSpecificPluginsListByInterface(BgSource::class)
            type == PluginType.PUMP        -> pluginsInCategory = activePlugin.getSpecificPluginsListByInterface(Pump::class)
            // Process only NSClients
            changedPlugin is NsClient      -> pluginsInCategory = activePlugin.getSpecificPluginsListByInterface(NsClient::class)

            else                           -> { // do nothing
            }
        }
        if (pluginsInCategory != null) {
            val newSelection = changedPlugin.isEnabled(type)
            if (newSelection) { // new plugin selected -> disable others
                for (p in pluginsInCategory) {
                    if (p.name == changedPlugin.name) {
                        // this is new selected
                    } else {
                        p.setPluginEnabled(type, false)
                    }
                }
            } else if (type.singleSelect) {
                // a single-select category must always keep exactly one enabled — re-enable the first.
                // (the only multi-select type reaching here is SYNC, via the NsClient case above.)
                pluginsInCategory[0].setPluginEnabled(type, true)
            }
        }
    }

    override fun exitApp(from: String, source: Sources, launchAgain: Boolean) {
        rxBus.send(EventAppExit())
        aapsLogger.debug(LTag.CORE, "Exiting ... Requester: $from")
        uel.log(Action.EXIT_AAPS, source)
        appExit.exit(launchAgain)
    }


    /**
     * The preference key a plugin is stored under: "<type>_<simple class name>".
     *
     * **A stored format.** This was `javaClass.simpleName`, which does not exist outside the JVM.
     * `KClass.simpleName` gives the same string for a named class - which every plugin is - so the
     * keys an existing install already wrote keep resolving. The two only diverge for anonymous
     * classes, where the old form gives "" and this gives null; a plugin cannot be one.
     */
    private fun composedKeyFor(p: PluginBase, type: PluginType): String =
        type.name + "_" + (p::class.simpleName ?: "")

}
