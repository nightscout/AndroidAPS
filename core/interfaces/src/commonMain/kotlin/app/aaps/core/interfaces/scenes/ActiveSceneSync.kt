package app.aaps.core.interfaces.scenes

import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneLifecycle
import kotlinx.coroutines.flow.StateFlow

/**
 * Bridge between the active-scene runtime state and the NS settings sync layer.
 *
 * Master reads [activeSceneSnapshot] to publish; client calls [applyActiveScene] when a
 * snapshot arrives over the wire. Domain-typed (no nssdk dependency) — the consumer
 * (`RunningConfigurationImpl`) maps to/from the NS wire DTO.
 *
 * The snapshot carries the scene itself (with its definition id), activation timing, lifecycle phase, and
 * the **NS identifiers** of records the scene created. Local Room IDs and master-only
 * revert state (`priorSmb`) are deliberately omitted. NS ids may be null while a record
 * is still uploading.
 */
interface ActiveSceneSync {

    /** Observable active-scene runtime state (full domain model), or null when nothing is active.
     *  VM-facing read access so screens don't depend on the concrete `:implementation` manager. */
    val activeSceneState: StateFlow<ActiveSceneState?>

    /** Current active-scene runtime state snapshot (full domain model), or null. */
    fun getActiveState(): ActiveSceneState?

    /** Current active scene as a wire-shaped snapshot, or null when no scene is active. */
    fun activeSceneSnapshot(): ActiveSceneSnapshot?

    /**
     * Apply a snapshot received from the master.
     *
     * Passing null clears the local active-scene state. A snapshot without the scene itself (an
     * older master) with an unknown `sceneId` is treated as
     * "clear" rather than throwing — the scene definition may not have synced yet, and we
     * prefer no banner over a stale one. NS-id → local-Room-id resolution happens
     * asynchronously (suspend lookups internal to the implementer); chips populate when
     * the underlying records are present.
     */
    fun applyActiveScene(snapshot: ActiveSceneSnapshot?)
}

data class ActiveSceneSnapshot(
    val sceneId: String,
    val activatedAt: Long,
    val durationMs: Long,
    val lifecycle: SceneLifecycle = SceneLifecycle.ACTIVE,
    val ttNsId: String? = null,
    val psNsId: String? = null,
    val rmNsId: String? = null,
    val teNsId: String? = null,
    /** Why the follow-up scene did not start, in the master's words; null when none was skipped. */
    val chainSkipReason: String? = null,
    /**
     * The running scene itself: what it does now, which can differ from its definition, and a scene with no
     * definition at all. Null from a master that sends only [sceneId]; then the definition is looked up.
     */
    val scene: Scene? = null
)
