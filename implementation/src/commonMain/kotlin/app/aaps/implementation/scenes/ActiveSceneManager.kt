package app.aaps.implementation.scenes

import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.ActiveSceneState.ScopedRecords
import app.aaps.core.data.model.PS
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.SceneLifecycle
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.observeChanges
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.scenes.ActiveSceneSnapshot
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.extensions.toJson
import app.aaps.core.objects.extensions.toScene
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Manages the currently active scene state.
 *
 * Persists to SharedPreferences via [StringNonKey.ActiveScene] and exposes a [StateFlow]
 * for reactive UI updates. Also implements [ActiveSceneSync] so the NS settings publisher
 * can read a wire-shaped snapshot of the running scene, and so the client can apply one.
 *
 * Cross-device chip parity: [ScopedRecords] carries each scoped record's local Room ID
 * AND its NS identifier. A background subscription to record-change flows fills in the
 * missing half whenever it can — on master, the NS id once the record is uploaded; on
 * client, the local Room id once the underlying record syncs. Either side may briefly
 * have only one half populated; chips that depend on the local Room id fade in once it
 * arrives.
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class ActiveSceneManager(
    private val preferences: Preferences,
    private val sceneRepository: SceneRepository,
    private val persistenceLayer: PersistenceLayer,
    private val aapsLogger: AAPSLogger
) : ActiveSceneSync {

    private val scope = CoroutineScope(SupervisorJob() + aapsIoDispatcher)

    private val _activeSceneState = MutableStateFlow<ActiveSceneState?>(null)

    /** Observable active scene state. Lifecycle (ACTIVE / EXPIRED) lives inside the state. */
    override val activeSceneState: StateFlow<ActiveSceneState?> = _activeSceneState.asStateFlow()

    init {
        _activeSceneState.value = loadActiveState()

        // Backfill the missing half of each scoped record id pair as the underlying
        // records change. Symmetric: on master we have Room ids and watch for NS ids
        // to land; on client we have NS ids and watch for matching Room ids to appear.
        scope.launch { persistenceLayer.observeChanges<TT>().collect { reconcileTt(it) } }
        // Resilient: following an insulin copy reads the database, and an exception there must neither crash the
        // app (this scope has no handler) nor stop the collector for good.
        persistenceLayer.observeChanges<PS>().collectResilient(scope, aapsLogger, LTag.UI) { reconcilePs(it) }
        scope.launch { persistenceLayer.observeChanges<RM>().collect { reconcileRm(it) } }
        scope.launch { persistenceLayer.observeChanges<TE>().collect { reconcileTe(it) } }
        // A copy written while the app was not running, or just before it was killed, came with no change event.
        scope.launch {
            try {
                followInsulinCopyNow()
            } catch (e: Exception) {
                aapsLogger.error(LTag.UI, "Following the insulin copy of the scene's profile switch failed", e)
            }
        }
    }

    /** Set the active scene state (called by SceneExecutor on activation) */
    fun setActive(state: ActiveSceneState) {
        _activeSceneState.value = state
        persistActiveState(state)
    }

    /** Mark scene as expired (non-duration actions reverted, banner stays for dismiss).
     *  Called by master only — clients receive the EXPIRED lifecycle via NS sync. */
    fun markExpired() {
        val current = _activeSceneState.value ?: return
        if (current.lifecycle == SceneLifecycle.EXPIRED) return
        val updated = current.copy(lifecycle = SceneLifecycle.EXPIRED)
        _activeSceneState.value = updated
        persistActiveState(updated)
    }

    /**
     * Master only: record why the follow-up scene did not start, so the expired banner can say it.
     * Call after [markExpired] - the scene is still there, only its lifecycle has changed.
     */
    fun setChainSkipReason(reason: String) {
        val current = _activeSceneState.value ?: return
        if (current.chainSkipReason == reason) return
        val updated = current.copy(chainSkipReason = reason)
        _activeSceneState.value = updated
        persistActiveState(updated)
    }

    /** Clear the active scene (called by SceneExecutor on deactivation or dismiss) */
    fun clearActive() {
        _activeSceneState.value = null
        preferences.put(StringNonKey.ActiveScene, "")
    }

    /** Check if any scene is currently active */
    fun isActive(): Boolean = _activeSceneState.value != null

    /** True once [markExpired] has run for the current active scene.
     *  Stays true until [clearActive]. Used by [SceneExpiryWorker] to make
     *  retried runs idempotent — onExpiry's revert + chain-activation must
     *  not happen twice. */
    fun isExpired(): Boolean = _activeSceneState.value?.lifecycle == SceneLifecycle.EXPIRED

    /** Get the current active state */
    override fun getActiveState(): ActiveSceneState? = _activeSceneState.value

    /** Update the scoped record set (called after scene activation to store record IDs) */
    fun updateScopedRecords(scopedRecords: ScopedRecords) {
        val state = _activeSceneState.value ?: return
        if (state.scopedRecords == scopedRecords) return
        val updated = state.copy(scopedRecords = scopedRecords)
        _activeSceneState.value = updated
        persistActiveState(updated)
    }

    // --- ActiveSceneSync ---

    override fun activeSceneSnapshot(): ActiveSceneSnapshot? =
        _activeSceneState.value?.let {
            ActiveSceneSnapshot(
                sceneId = it.scene.id,
                activatedAt = it.activatedAt,
                durationMs = it.durationMs,
                lifecycle = it.lifecycle,
                ttNsId = it.scopedRecords.ttNsId,
                psNsId = it.scopedRecords.psNsId,
                rmNsId = it.scopedRecords.rmNsId,
                teNsId = it.scopedRecords.teNsId,
                chainSkipReason = it.chainSkipReason,
                scene = it.scene
            )
        }

    override fun applyActiveScene(snapshot: ActiveSceneSnapshot?) {
        if (snapshot == null) {
            if (_activeSceneState.value == null) return
            aapsLogger.info(LTag.UI, "ActiveSceneManager.applyActiveScene(null) — clearing")
            clearActive()
            return
        }
        // The scene as it runs on the master. Only an older master sends just the id, to look the definition up.
        val scene = snapshot.scene ?: sceneRepository.getScene(snapshot.sceneId)
        if (scene == null) {
            aapsLogger.info(LTag.UI, "ActiveSceneManager.applyActiveScene: unknown sceneId='${snapshot.sceneId}', clearing")
            if (_activeSceneState.value != null) clearActive()
            return
        }
        // Apply immediately with NS ids only; Room ids resolve asynchronously below.
        val initial = ActiveSceneState(
            scene = scene,
            activatedAt = snapshot.activatedAt,
            durationMs = snapshot.durationMs,
            lifecycle = snapshot.lifecycle,
            priorSmb = null,                 // master-only, never on the wire
            scopedRecords = ScopedRecords(
                ttNsId = snapshot.ttNsId,
                psNsId = snapshot.psNsId,
                rmNsId = snapshot.rmNsId,
                teNsId = snapshot.teNsId
            ),
            chainSkipReason = snapshot.chainSkipReason
        )
        if (initial == _activeSceneState.value) return
        aapsLogger.info(LTag.UI, "ActiveSceneManager.applyActiveScene('${scene.name}' lifecycle=${snapshot.lifecycle})")
        _activeSceneState.value = initial
        persistActiveState(initial)
        scope.launch { resolveRoomIdsForCurrent() }
    }

    private suspend fun resolveRoomIdsForCurrent() {
        val state = _activeSceneState.value ?: return
        val sr = state.scopedRecords
        val ttId = sr.ttId ?: sr.ttNsId?.let { persistenceLayer.getTemporaryTargetByNSId(it)?.id }
        val psId = sr.psId ?: sr.psNsId?.let { persistenceLayer.getProfileSwitchByNSId(it)?.id }
        val rmId = sr.rmId ?: sr.rmNsId?.let { persistenceLayer.getRunningModeByNSId(it)?.id }
        val teId = sr.teId ?: sr.teNsId?.let { persistenceLayer.getTherapyEventByNSId(it)?.id }
        val resolved = sr.copy(ttId = ttId, psId = psId, rmId = rmId, teId = teId)
        if (resolved != sr) updateScopedRecords(resolved)
    }

    // --- Symmetric backfill: fill the missing half of each id pair on record change ---

    private fun reconcileTt(records: List<TT>) {
        val sr = _activeSceneState.value?.scopedRecords ?: return
        val (id, nsId) = pickPair(records, sr.ttId, sr.ttNsId) { it.id to it.ids.nightscoutId } ?: return
        updateScopedRecords(sr.copy(ttId = id, ttNsId = nsId))
    }

    private suspend fun reconcilePs(records: List<PS>) {
        followInsulinCopy(records)
        val sr = _activeSceneState.value?.scopedRecords ?: return
        val (id, nsId) = pickPair(records, sr.psId, sr.psNsId) { it.id to it.ids.nightscoutId } ?: return
        updateScopedRecords(sr.copy(psId = id, psNsId = nsId))
    }

    /**
     * An insulin change while the scene runs puts a copy of the scene's profile switch in force: the same profile,
     * percentage and time shift, and the same end, with the new insulin. From then on the copy is the scene's switch.
     * Before, the scene lost track of it: ending the scene left its percentage running, and the profile chip and the
     * watch no longer showed it as the scene's. Called for each change of profile switches.
     */
    internal suspend fun followInsulinCopy(records: List<PS>) {
        val state = _activeSceneState.value ?: return
        val psId = state.scopedRecords.psId ?: return
        if (records.none { it.id != psId && it.timestamp > state.activatedAt }) return
        follow(state, persistenceLayer.getProfileSwitchesFromTime(state.activatedAt, true))
    }

    /**
     * Follows a copy the database already has, and returns the scene's profile switch id after it. For the end of
     * the scene, which must not depend on the change event having run first, and for the start of the app.
     */
    suspend fun followInsulinCopyNow(): Long? {
        val state = _activeSceneState.value ?: return null
        if (state.scopedRecords.psId == null) return null
        follow(state, persistenceLayer.getProfileSwitchesFromTime(state.activatedAt, true))
        return _activeSceneState.value?.scopedRecords?.psId
    }

    /** Makes the newest copy of the scene's switch in [sinceStart], the switches from the scene's start on, the scene's switch. */
    private fun follow(state: ActiveSceneState, sinceStart: List<PS>) {
        val psId = state.scopedRecords.psId ?: return
        val current = sinceStart.firstOrNull { it.id == psId } ?: return
        val copy = sinceStart.filter { it.id != psId && it.isValid && it.referenceId == null && it.isInsulinCopyOf(current) }
            .maxByOrNull { it.timestamp } ?: return
        // Only while the same scene still has the same switch. The database read took a while, and another scene may
        // have started meanwhile: writing the records read before it would put this scene's temp target and running
        // mode ids onto that scene, whose end would then leave them running.
        var followed: ActiveSceneState? = null
        _activeSceneState.update { now ->
            followed = null
            if (now == null || now.scene.id != state.scene.id || now.activatedAt != state.activatedAt || now.scopedRecords.psId != psId) now
            else now.copy(scopedRecords = now.scopedRecords.copy(psId = copy.id, psNsId = copy.ids.nightscoutId)).also { followed = it }
        }
        followed?.let {
            aapsLogger.info(LTag.UI, "Scene '${state.scene.name}': profile switch ${current.id} replaced by ${copy.id} with the insulin ${copy.iCfg.insulinLabel}")
            persistActiveState(it)
        }
    }

    private fun reconcileRm(records: List<RM>) {
        val sr = _activeSceneState.value?.scopedRecords ?: return
        val (id, nsId) = pickPair(records, sr.rmId, sr.rmNsId) { it.id to it.ids.nightscoutId } ?: return
        updateScopedRecords(sr.copy(rmId = id, rmNsId = nsId))
    }

    private fun reconcileTe(records: List<TE>) {
        val sr = _activeSceneState.value?.scopedRecords ?: return
        val (id, nsId) = pickPair(records, sr.teId, sr.teNsId) { it.id to it.ids.nightscoutId } ?: return
        updateScopedRecords(sr.copy(teId = id, teNsId = nsId))
    }

    /**
     * Find a record matching the half of the pair we already know, return the completed
     * pair if one or both halves can be filled. Returns null when nothing changes:
     * already complete, nothing to match, no record matches, or matched record's NS id
     * is still null (master case waiting for upload).
     */
    private inline fun <T> pickPair(
        records: List<T>,
        knownId: Long?,
        knownNsId: String?,
        idsOf: (T) -> Pair<Long, String?>
    ): Pair<Long, String?>? {
        if (knownId != null && knownNsId != null) return null         // already complete
        if (knownId == null && knownNsId == null) return null         // nothing to match
        val match = records.firstOrNull { r ->
            val (id, nsId) = idsOf(r)
            (knownId != null && id == knownId) || (knownNsId != null && nsId == knownNsId)
        } ?: return null
        val (mId, mNsId) = idsOf(match)
        // Master case (we know Room id): matched record's NS id may still be null — wait.
        if (knownId != null && mNsId == null) return null
        return mId to (knownNsId ?: mNsId)
    }

    // --- Persistence ---

    private fun persistActiveState(state: ActiveSceneState) {
        val json = buildJsonObject {
            put("sceneId", state.scene.id)
            // The scene itself, so it runs on as it was started or changed, also when its definition changes
            put("scene", state.scene.toJson())
            put("activatedAt", state.activatedAt)
            put("durationMs", state.durationMs)
            put("lifecycle", state.lifecycle.name)
            state.priorSmb?.let { put("priorSmb", it) }
            state.chainSkipReason?.let { put("chainSkipReason", it) }
            put("scopedRecords", state.scopedRecords.toJson())
        }
        preferences.put(StringNonKey.ActiveScene, json.toString())
    }

    /**
     * Reads what [persistActiveState] wrote, and what the previous `org.json` version wrote - the field
     * names and the json shape are unchanged, so an upgrade does not lose a running scene. A state stored
     * before the scene itself was kept in it has only `sceneId`, and then the definition is read.
     *
     * Still returns null rather than throwing on anything unreadable. Losing the record means a scene
     * that was running is never reverted, which is worth a log line, but it is not worth failing here.
     */
    private fun loadActiveState(): ActiveSceneState? {
        val raw = preferences.get(StringNonKey.ActiveScene)
        if (raw.isEmpty()) return null
        return try {
            val json = Json.parseToJsonElement(raw).jsonObject
            val sceneId = json.stringOrNull("sceneId") ?: return null
            // A state stored before the scene was kept with it has only the id: then the definition
            val scene = json.stringOrNull("scene")?.toScene() ?: sceneRepository.getScene(sceneId) ?: return null
            ActiveSceneState(
                scene = scene,
                activatedAt = json.longOrNull("activatedAt") ?: return null,
                durationMs = json.longOrNull("durationMs") ?: return null,
                lifecycle = json.stringOrNull("lifecycle")
                    ?.let { runCatching { SceneLifecycle.valueOf(it) }.getOrNull() }
                    ?: SceneLifecycle.ACTIVE,
                priorSmb = json.booleanOrNull("priorSmb"),
                scopedRecords = (json["scopedRecords"] as? JsonObject)?.toScopedRecords() ?: ScopedRecords(),
                chainSkipReason = json.stringOrNull("chainSkipReason")
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Whether this switch is a copy an insulin change made of [original]: newer, with the same profile, percentage and time
 * shift, and the same end. A copy of a permanent switch is permanent as well.
 */
private fun PS.isInsulinCopyOf(original: PS): Boolean =
    timestamp > original.timestamp && profileName == original.profileName && percentage == original.percentage && timeshift == original.timeshift &&
        (if (original.duration == 0L) duration == 0L else duration > 0L && timestamp + duration == original.timestamp + original.duration)

// --- ScopedRecords serialization ---

private fun ScopedRecords.toJson(): JsonObject = buildJsonObject {
    ttId?.let { put("ttId", it) }
    ttNsId?.let { put("ttNsId", it) }
    psId?.let { put("psId", it) }
    psNsId?.let { put("psNsId", it) }
    rmId?.let { put("rmId", it) }
    rmNsId?.let { put("rmNsId", it) }
    teId?.let { put("teId", it) }
    teNsId?.let { put("teNsId", it) }
}

private fun JsonObject.toScopedRecords(): ScopedRecords =
    ScopedRecords(
        ttId = longOrNull("ttId"),
        ttNsId = stringOrNull("ttNsId"),
        psId = longOrNull("psId"),
        psNsId = stringOrNull("psNsId"),
        rmId = longOrNull("rmId"),
        rmNsId = stringOrNull("rmNsId"),
        teId = longOrNull("teId"),
        teNsId = stringOrNull("teNsId")
    )

// A missing key and an explicit null both mean "not recorded", as they did with org.json's has()/isNull().
private fun JsonObject.primitiveOrNull(key: String): JsonPrimitive? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }

private fun JsonObject.longOrNull(key: String): Long? = primitiveOrNull(key)?.content?.toLongOrNull()

private fun JsonObject.stringOrNull(key: String): String? = primitiveOrNull(key)?.content

private fun JsonObject.booleanOrNull(key: String): Boolean? = primitiveOrNull(key)?.content?.toBooleanStrictOrNull()
