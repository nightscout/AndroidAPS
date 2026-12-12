package app.aaps.core.interfaces.scenes

import app.aaps.core.data.model.Scene
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Surface exposed to the automation plugin and the wear-sync plugin so scene
 * actions can list, run, enable and disable scenes without depending on :ui.
 */
interface SceneAutomationApi {

    /** All scenes (enabled and disabled). */
    fun getScenes(): List<Scene>

    /** Scene by id, or null if not found. */
    fun getScene(id: String): Scene?

    /** Observable serialized scene list — emits on add / update / delete.
     *  Consumers (e.g. wear-sync) treat this as an opaque "scenes changed" signal. */
    val scenesFlow: StateFlow<String>

    /**
     * Activate a scene. Fails if missing or disabled.
     * @param durationMinutes override duration; null uses the scene's default.
     */
    suspend fun runScene(id: String, durationMinutes: Int? = null): SceneAutomationResult

    /**
     * Two-step PREPARE: resolve scene [id], gate it, and author the master's confirmation lines + park it consume-once.
     * Returns the preview ([MasterActionExecutor.PrepareResult.Preview] = bolusId + lines) or an Error; nothing is
     * activated. Commit via [commitScene] with the returned bolusId. The master is the SSOT for the confirmation.
     * [owner] is the clientId of the paired client that asks (null: the master itself); only it may commit the park.
     */
    suspend fun prepareScene(id: String, durationMinutes: Int? = null, owner: String? = null): MasterActionExecutor.PrepareResult

    /**
     * Two-step COMMIT: activate the parked scene matching [bolusId] EXACTLY once; an activation failure rides [onError].
     * A park prepared for another [owner] is not touched: [MasterActionExecutor.ConfirmResult.NoPending].
     */
    suspend fun commitScene(bolusId: Long, onError: (MasterActionExecutor.Failure) -> Unit, owner: String? = null): MasterActionExecutor.ConfirmResult

    /**
     * Two-step PREPARE of a [change] of the running scene, as for [prepareScene]: the master checks it, writes the
     * confirmation lines and parks it consume-once. Nothing changes before [commitSceneChange].
     */
    suspend fun prepareSceneChange(change: SceneChange, owner: String? = null): MasterActionExecutor.PrepareResult

    /** Two-step COMMIT of a change parked by [prepareSceneChange], exactly once; a failure rides [onError]. */
    suspend fun commitSceneChange(id: Long, onError: (MasterActionExecutor.Failure) -> Unit, owner: String? = null): MasterActionExecutor.ConfirmResult

    /** Set the enabled flag on a scene by id. Fails only if the scene is missing. */
    fun setEnabled(id: String, enabled: Boolean): SceneAutomationResult

    /**
     * Whether a scene is currently active (running, not yet expired).
     *
     * Asks "is a scene in force right now", so an expired scene whose effects are already reverted
     * does NOT count, even while its "ended" banner is still on screen. This is the question the
     * automation gates ask (`TriggerSceneActive`, and through it `ActionRunScene`'s precondition);
     * counting the banner there would block them until the user happens to dismiss it.
     *
     * For "is there a scene the user can act on", use [hasSceneToStop] instead.
     */
    fun isAnySceneActive(): Boolean

    /**
     * Whether the scene [id] is the one running now. An expired scene does not count, the same as
     * in [isAnySceneActive].
     */
    fun isSceneActive(id: String): Boolean

    /**
     * End the scene [id], but only when it is the one running now. Does nothing, and returns
     * Success, when no scene runs, when another scene runs, or when [id] has expired and only its
     * banner is left. The follow-up scene is not started.
     *
     * This is the stop for automation: a rule names the scene it may end, so it cannot end a scene
     * the user started for another reason. For "end whatever runs" use [stopActiveScene].
     */
    suspend fun stopScene(id: String): SceneAutomationResult

    /**
     * Whether [stopActiveScene] has something to act on: a scene that is running, or one that has
     * expired but whose banner has not been dismissed yet (dismissing it is a valid stop).
     *
     * Deliberately wider than [isAnySceneActive], and the same condition [activeFlow] emits — the
     * wear tile is driven by both, so they must agree.
     */
    fun hasSceneToStop(): Boolean

    /** Emits true when there's a stoppable scene state — running OR expired-with-banner.
     *  Used by wear-sync to drive the tile's stop button visibility. Matches [hasSceneToStop]. */
    val activeFlow: Flow<Boolean>

    /** End the active scene (deactivate) or dismiss the expired banner. No-op if nothing active. */
    suspend fun stopActiveScene(): SceneAutomationResult

    /**
     * Deactivate the active scene then activate [targetSceneId] as a chain follow-up.
     * Re-checks canChain preconditions (target enabled, loop running, pump initialized, profile set)
     * at execute time as a TOCTOU guard — drops back to plain deactivate if anything's off.
     * Single canonical place for the "Skip to <X>" choice exposed by the End Scene dialog and the
     * scene.stop client-control command with triggerChain=true.
     */
    suspend fun stopActiveSceneAndStartScene(targetSceneId: String): SceneAutomationResult

    /**
     * Deactivate the active scene, and if it has a configured chain target, fire it — resolving the
     * target from the active scene's own `endAction` internally (no caller-supplied id). A chain that
     * works says so with the new scene's own banner; only one that partly failed posts a notification
     * (SCENE_CHAIN_ERROR). This is the single master-side entry for "stop + chain", shared by the
     * End-Scene dialog and the `scene.stop(triggerChain=true)` command, so the chain behaves
     * identically however it was triggered. Falls back to a plain [stopActiveScene] when there's no
     * chain target.
     */
    suspend fun stopActiveSceneAndChain(): SceneAutomationResult
}

sealed interface SceneAutomationResult {

    data object Success : SceneAutomationResult
    data object SceneNotFound : SceneAutomationResult
    data object SceneDisabled : SceneAutomationResult
    data class Failed(val message: String?) : SceneAutomationResult

    /**
     * Returned only by [SceneAutomationApi.stopActiveSceneAndStartScene] when the chain
     * follow-up actually reached the target (the active scene was deactivated AND the
     * target was activated). Carries action-level detail so callers can present a richer
     * notification than [Failed]'s opaque message would allow.
     *
     * - [failedCount] == 0 → every target action succeeded (treat as success).
     * - [failedCount] > 0  → target was activated but some actions failed (the
     *   "X of Y failed" case the End Scene dialog surfaces as SCENE_CHAIN_ERROR).
     *
     * [endedSceneName] is null only if no scene was actually active at deactivate time
     * (the dialog could have raced an expiry); in that case the chain still ran.
     */
    data class ChainCompleted(
        val endedSceneName: String?,
        val targetSceneName: String,
        val failedCount: Int,
        val totalCount: Int
    ) : SceneAutomationResult
}
