package app.aaps.core.interfaces.configuration

import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.plugin.PluginBase
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow

interface ConfigBuilder {

    /**
     * Single-select plugin categories whose active selection syncs between master and client (the SSOT
     * mapping lives in the implementation). The client Configuration screen uses this to decide which
     * categories to expose for viewing / reachability-gated selection — derived here so it can't drift.
     */
    val syncedSelectionTypes: List<PluginType>

    /**
     * Emits whenever a synced active-plugin selection changes — locally or adopted from sync
     * (origin-agnostic; fires on putRemote too). Lets the Configuration screen refresh live.
     */
    val activeSelectionChanges: Flow<Unit>

    /**
     * Called during start of app to load configuration and start enabled plugins.
     *
     * Returns the start jobs. They are only *scheduled* here, so when this returns the plugins have been
     * marked enabled but their `onStart` may not have run yet - and whatever the caller does next
     * (`RunningModeReconciler.start()` reads the active pump) runs against half-started plugins. A caller
     * on the startup path should wait for them; see `MainApp`. [applyConfiguration] does the same wait
     * internally because it has nothing else it could do with the jobs.
     *
     * The return type is the contract: ignoring it is how the two start paths came to give different
     * guarantees (plan bug 12).
     */
    fun initialize(): List<Job>

    /**
     * Re-reads the stored configuration into an app that is **already running**, and returns once the
     * plugins it starts and stops have finished doing so.
     *
     * Same work as [initialize], with the one difference that matters after an import: [initialize]
     * only schedules `onStart` / `onStop`, which is fine on the startup path but not here, where the
     * caller has just waited for an idle pump and must not let commands flow again until the drivers
     * really have been torn down and rebuilt.
     *
     * Safe to call repeatedly on a live app: a plugin whose stored state did not change is left alone
     * rather than cycled.
     */
    suspend fun applyConfiguration()

    /**
     * Store current configuration to SharedPreferences
     */
    fun storeSettings(from: String)

    /**
     * Enable another plugin and fragment and disable currently enabled if they are mutually exclusive
     */
    fun performPluginSwitch(changedPlugin: PluginBase, enabled: Boolean, type: PluginType)

    /**
     * Attempt to switch a plugin, handling pump-specific validation.
     * For pump plugins that are hardware pumps and haven't been allowed yet,
     * returns a warning message string that should be shown in a confirmation dialog.
     *
     * @return null if the switch was performed immediately, or a confirmation message
     *         if user must confirm before proceeding (call [confirmPumpPluginSwitch] on confirm).
     */
    suspend fun requestPluginSwitch(plugin: PluginBase, enabled: Boolean, type: PluginType): String?

    /**
     * Confirm and perform a hardware pump plugin switch after the user acknowledged the warning.
     * Call this after the user confirms in response to [requestPluginSwitch] returning non-null.
     */
    suspend fun confirmPumpPluginSwitch(plugin: PluginBase, enabled: Boolean, type: PluginType)

    /**
     * Make sure plugins configuration is valid after enabling/disabling plugin
     */
    fun processOnEnabledCategoryChanged(changedPlugin: PluginBase, type: PluginType)

    /**
     * Restart application
     */
    fun exitApp(from: String, source: Sources, launchAgain: Boolean)
}
