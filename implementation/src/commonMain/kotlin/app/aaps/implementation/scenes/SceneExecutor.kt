package app.aaps.implementation.scenes

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.PS
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneAction
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.data.ui.ConfirmationLine
import app.aaps.core.data.ui.ConfirmationRole
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventProfileChangeRequested
import app.aaps.core.interfaces.scenes.SceneChainResolver
import app.aaps.core.interfaces.scenes.SceneChange
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.extensions.profileNames
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.formatMinutesAsDuration
import app.aaps.implementation.profile.ProfileSwitchSilentGate
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Executes scene activation and deactivation.
 * Captures prior state before activation for revert on deactivation.
 */
@SingleIn(AppScope::class)
@Inject
class SceneExecutor(
    private val persistenceLayer: PersistenceLayer,
    private val profileFunction: ProfileFunction,
    private val profileRepository: ProfileRepository,
    private val preferences: Preferences,
    private val activeSceneManager: ActiveSceneManager,
    private val uel: UserEntryLogger,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger,
    private val rh: TextResolver,
    private val rxBus: RxBus,
    private val loop: Loop,
    private val activePlugin: ActivePlugin,
    private val profileUtil: ProfileUtil,
    private val translator: Translator,
    private val profileSwitchSilentGate: ProfileSwitchSilentGate,
    private val notificationManager: NotificationManager,
    private val sceneExpiryScheduler: SceneExpiryScheduler,
    private val sceneChainResolver: SceneChainResolver
) {

    /** Something prepared and waiting for its commit. [owner] is the clientId of the paired client it was prepared for (null: the master itself); only that one may commit it. */
    private interface Parked {

        val parkedAt: Long
        val owner: String?
    }

    /** A parked scene activation awaiting [commitScene] — the two-step master-authoritative path. */
    private data class ParkedScene(val scene: Scene, val durationMinutes: Int, override val parkedAt: Long, override val owner: String?) : Parked

    /**
     * A parked change of the running scene awaiting [commitChange]. It is for the scene that ran when it was prepared,
     * [sceneId] started at [activatedAt]: when another one runs at the commit, the change is not for it. Both null: no
     * scene ran, and the change starts the Ongoing scene, unless one started meanwhile.
     */
    private data class ParkedChange(
        val change: SceneChange, val sceneId: String?, val activatedAt: Long?, override val parkedAt: Long, override val owner: String?
    ) : Parked

    /**
     * Consume-once parks keyed by bolusId (their OWN id-space, separate from the `pending` slot of `MasterActionExecutorImpl`,
     * so a scene commit and a bolus commit can never drain each other). [takeFor] is atomic → no double-activate.
     *
     * A `ConcurrentHashMap` before, which does not exist outside the JVM. The guarantee that matters here is
     * that a commit either gets the parked scene or gets nothing, so a plain map behind one lock is the same
     * promise; there is no per-entry contention to lose, at most a couple of parks at a time.
     */
    private class ParkingLot<T : Parked> {

        private val lock = AapsLock()
        private val slots = mutableMapOf<Long, T>()

        fun park(id: Long, parked: T) {
            lock.withLock { slots[id] = parked }
        }

        /** What is parked under [id] for [owner], removed; null (and left in place) for anyone else - ids are guessable. */
        fun takeFor(id: Long, owner: String?): T? = lock.withLock {
            if (slots[id]?.owner == owner) slots.remove(id) else null
        }

        /** Drops parks older than [cutoff], so a prepare the user walked away from cannot be committed later. */
        fun evictParkedBefore(cutoff: Long) {
            lock.withLock { slots.entries.removeAll { it.value.parkedAt < cutoff } }
        }
    }

    private val pendingScenes = ParkingLot<ParkedScene>()
    private val pendingChanges = ParkingLot<ParkedChange>()

    /**
     * Single source of truth for "can this scene activate right now?".
     * Returns null if activation is allowed, otherwise a localized reason
     * describing why it is blocked. Callable from UI for disable state and
     * called defensively by [activate] so non-UI paths (automation rules,
     * future callers) can't bypass the gate.
     *
     * Note: does NOT check [Scene.isEnabled] — that is the user's on/off
     * toggle, surfaced separately in the UI.
     */
    suspend fun validateActivation(scene: Scene): String? {
        if (loop.runningMode().pausesLoopExecution())
            return rh.gs(InterfacesStrings.pump_disconnected)
        if (!activePlugin.activePump.isInitialized() || profileFunction.getProfile() == null)
            return rh.gs(CoreUiStrings.pump_not_initialized_profile_not_set)
        if (scene.actions.isEmpty())
            return rh.gs(CoreUiStrings.scene_no_actions)
        val profileList = profileRepository.profileNames()
        for (action in scene.actions) {
            if (action is SceneAction.ProfileSwitch && action.profileName.isNotEmpty() &&
                action.profileName !in profileList
            ) return rh.gs(CoreUiStrings.scene_profile_not_found, action.profileName)
        }
        return null
    }

    /**
     * Two-step PREPARE (master side): gate the scene, AUTHOR the confirmation lines from its actions (so the client
     * renders the master's exact confirmation, not a client-built one), and park it consume-once. Nothing is
     * activated — a [commitScene] with the returned bolusId does that. Mirrors [MasterActionExecutor.prepareBatch].
     */
    suspend fun prepareScene(scene: Scene, durationMinutes: Int?, owner: String? = null): MasterActionExecutor.PrepareResult {
        validateActivation(scene)?.let { return MasterActionExecutor.PrepareResult.Error(it) }
        val effective = durationMinutes ?: scene.defaultDurationMinutes
        val bolusId = dateUtil.now()
        // Trim abandoned parks (user cancelled / app killed) so a stale prepare can't be committed minutes later.
        pendingScenes.evictParkedBefore(bolusId - PARK_TTL_MS)
        pendingScenes.park(bolusId, ParkedScene(scene, effective, bolusId, owner))
        return MasterActionExecutor.PrepareResult.Preview(
            insulin = 0.0, carbs = 0, bolusId = bolusId,
            lines = buildSceneLines(scene, effective), advisorApplies = false, advisorLines = emptyList()
        )
    }

    /**
     * Two-step COMMIT (master side): drain the parked scene matching [bolusId] EXACTLY once and activate it. A re-sent
     * commit finds the slot drained → [MasterActionExecutor.ConfirmResult.NoPending] (no double-activate). An activation
     * failure rides back through [onError]. Mirrors [MasterActionExecutor.confirm].
     */
    suspend fun commitScene(bolusId: Long, onError: (MasterActionExecutor.Failure) -> Unit, owner: String? = null): MasterActionExecutor.ConfirmResult {
        val parked = pendingScenes.takeFor(bolusId, owner) ?: return MasterActionExecutor.ConfirmResult.NoPending
        val result = activate(parked.scene, parked.durationMinutes)
        if (!result.success) onError(MasterActionExecutor.Failure(result.errorMessage ?: rh.gs(CoreUiStrings.scene_some_actions_failed)))
        return MasterActionExecutor.ConfirmResult.Delivered
    }

    /**
     * Two-step PREPARE of a [change] of the running scene: checked, its confirmation written here, and parked
     * consume-once. Nothing changes before [commitChange]. Mirrors [prepareScene].
     *
     * With no scene running, the change starts the Ongoing scene ([ongoingScene]): made of the change, never in the list
     * of scenes, and it always ends, so [SceneChange.endsAt] is needed. Then it runs like any other scene.
     */
    suspend fun prepareChange(change: SceneChange, owner: String? = null): MasterActionExecutor.PrepareResult {
        val now = dateUtil.now()
        if (change.isEmpty) return MasterActionExecutor.PrepareResult.NoAction
        val state = activeSceneManager.getActiveState()?.takeIf { it.isRunning(now) }
        changeRefusal(state, change, now)?.let { return MasterActionExecutor.PrepareResult.Error(it) }
        val lines = if (state != null) buildChangeLines(state, change)
        else {
            val endsAt = change.endsAt ?: return MasterActionExecutor.PrepareResult.Error(rh.gs(CoreUiStrings.scene_ongoing_needs_end))
            val scene = ongoingScene(change)
            validateActivation(scene)?.let { return MasterActionExecutor.PrepareResult.Error(it) }
            buildSceneLines(scene, ongoingMinutes(endsAt, now))
        }
        pendingChanges.evictParkedBefore(now - PARK_TTL_MS)
        pendingChanges.park(now, ParkedChange(change, state?.scene?.id, state?.activatedAt, now, owner))
        return MasterActionExecutor.PrepareResult.Preview(
            insulin = 0.0, carbs = 0, bolusId = now,
            lines = lines, advisorApplies = false, advisorLines = emptyList()
        )
    }

    /** Two-step COMMIT: applies the change parked under [id] exactly once. Mirrors [commitScene]. */
    suspend fun commitChange(id: Long, onError: (MasterActionExecutor.Failure) -> Unit, owner: String? = null): MasterActionExecutor.ConfirmResult {
        val parked = pendingChanges.takeFor(id, owner) ?: return MasterActionExecutor.ConfirmResult.NoPending
        val result = change(parked)
        if (!result.success) onError(MasterActionExecutor.Failure(result.errorMessage ?: rh.gs(CoreUiStrings.scene_some_actions_failed)))
        return MasterActionExecutor.ConfirmResult.Delivered
    }

    /** Why [change] cannot be made to the scene of [state], or start the Ongoing scene when [state] is null; null when it can */
    private suspend fun changeRefusal(state: ActiveSceneState?, change: SceneChange, now: Long): String? {
        val newEnd = change.endsAt
        val target = change.targetMgdl
        val endsAt = newEnd ?: state?.endsAt
        if (newEnd != null) {
            if (state != null && state.endsAt == null) return rh.gs(CoreUiStrings.scene_change_no_end)
            if (newEnd <= now) return rh.gs(CoreUiStrings.scene_change_end_not_later)
            if (T.msecs(newEnd - now).mins().toDouble() !in Constants.ACTION_DURATION) return rh.gs(CoreUiStrings.valueoutofrange, rh.gs(CoreUiStrings.duration))
        }
        if (target != null && target !in Constants.TT_RANGE_MGDL)
            return rh.gs(CoreUiStrings.valueoutofrange, rh.gs(CoreUiStrings.scene_editor_target))
        change.profilePercentage?.let { percentage ->
            if (percentage.toDouble() !in Constants.CPP_PERCENTAGE_RANGE) return rh.gs(CoreUiStrings.valueoutofrange, rh.gs(CoreUiStrings.scene_editor_percentage))
            // The same checks the switch itself runs: the store, the insulin, the pump's basal limits
            val store = profileRepository.profile.value ?: return rh.gs(CoreUiStrings.scene_no_profile_store)
            val iCfg = profileFunction.getRunningOrRequestedICfg() ?: return rh.gs(CoreUiStrings.profile_switch_no_insulin)
            val current = state?.scene?.actions?.filterIsInstance<SceneAction.ProfileSwitch>()?.firstOrNull()
            val name = current?.profileName?.ifEmpty { null } ?: profileFunction.getOriginalProfileName()
            val minutes = endsAt?.let { remainingMinutes(it, now) } ?: 0
            profileFunction.profileSwitchRefusal(store, name, minutes, percentage, current?.timeShiftHours ?: 0, iCfg)?.let { return it }
        }
        return null
    }

    /**
     * Applies a change parked by [prepareChange], to the scene it was prepared for.
     *
     * The end: only the end of the scene's records moves ([PersistenceLayer.changeRecordsEnd]), and the expiry moves
     * with it, so the follow-up scene starts later or earlier too. The pump is not set again for it.
     * A new percentage or target: a new record from now to the end. The new profile switch is written before the old
     * one is cut, so the profile from before the scene is never asked for in between; the pump is set once.
     * SMB: only the scene's own setting changes, see [app.aaps.core.interfaces.aps.SmbSwitch].
     */
    private suspend fun change(parked: ParkedChange): SceneExecutionResult {
        val now = dateUtil.now()
        val running = activeSceneManager.getActiveState()?.takeIf { it.isRunning(now) }
        if (parked.sceneId == null) return startOngoing(parked.change, running, now)
        val state = running?.takeIf { it.scene.id == parked.sceneId && it.activatedAt == parked.activatedAt }
            ?: return SceneExecutionResult(success = false, errorMessage = rh.gs(CoreUiStrings.scene_no_active))
        val change = parked.change
        val newEnd = change.endsAt
        val endsAt = newEnd ?: state.endsAt
        // 0: no end, for the profile switch and the temp target below
        val minutes = endsAt?.let { remainingMinutes(it, now) } ?: 0
        var scene = state.scene
        var records = state.scopedRecords
        val actionResults = mutableListOf<SceneExecutionResult.ActionResult>()

        if (newEnd != null) persistenceLayer.changeRecordsEnd(records.ttId, records.psId, records.rmId, records.teId, newEnd)

        change.profilePercentage?.let { percentage ->
            val current = scene.actions.filterIsInstance<SceneAction.ProfileSwitch>().firstOrNull()
            val action = current?.copy(percentage = percentage) ?: SceneAction.ProfileSwitch(profileName = "", percentage = percentage)
            val result = executeAction(action, minutes, now)
            actionResults += result
            if (result.success && result.recordId != null) {
                records.psId?.takeIf { it != result.recordId }?.let { old ->
                    silencedProfileWrite(wroteRow = { it.updated.isNotEmpty() }) {
                        persistenceLayer.cancelProfileSwitch(id = old, timestamp = now, action = Action.PROFILE_SWITCH, source = Sources.Scene)
                    }
                }
                records = records.copy(psId = result.recordId, psNsId = null)
                scene = scene.withAction(action)
            }
        }

        change.targetMgdl?.let { target ->
            val current = scene.actions.filterIsInstance<SceneAction.TempTarget>().firstOrNull()
            val action = current?.copy(targetMgdl = target) ?: SceneAction.TempTarget(reason = TT.Reason.CUSTOM, targetMgdl = target)
            // Cuts the scene's target and starts the new one
            val result = executeAction(action, minutes, now)
            actionResults += result
            if (result.success && result.recordId != null) {
                records = records.copy(ttId = result.recordId, ttNsId = null)
                scene = scene.withAction(action)
            }
        }

        change.smb?.let { scene = scene.withAction(SceneAction.SmbToggle(enabled = it)) }

        // The new records were made in whole minutes: let them end exactly with the scene
        if (endsAt != null && (records.psId != state.scopedRecords.psId || records.ttId != state.scopedRecords.ttId))
            persistenceLayer.changeRecordsEnd(records.ttId.takeIf { it != state.scopedRecords.ttId }, records.psId.takeIf { it != state.scopedRecords.psId }, null, null, endsAt)

        val changed = state.copy(scene = scene, durationMs = if (endsAt != null) endsAt - state.activatedAt else state.durationMs, scopedRecords = records)
        activeSceneManager.setActive(changed)
        if (newEnd != null) sceneExpiryScheduler.schedule(scene.name, newEnd - now)

        uel.log(
            action = Action.SCENE_CHANGED,
            source = Sources.Scene,
            note = scene.name,
            listValues = listOfNotNull(
                ValueWithUnit.SimpleString(scene.name),
                change.profilePercentage?.let { ValueWithUnit.Percent(it) },
                change.targetMgdl?.let { ValueWithUnit.Mgdl(it) },
                change.endsAt?.let { ValueWithUnit.Timestamp(it) }
            )
        )
        val allSuccess = actionResults.all { it.success }
        return SceneExecutionResult(
            success = allSuccess,
            actionResults = actionResults,
            errorMessage = if (!allSuccess) actionResults.firstNotNullOfOrNull { it.errorMessage } ?: rh.gs(CoreUiStrings.scene_some_actions_failed) else null
        )
    }

    /** Starts the Ongoing scene prepared when no scene ran, unless one started meanwhile */
    private suspend fun startOngoing(change: SceneChange, running: ActiveSceneState?, now: Long): SceneExecutionResult {
        if (running != null) return SceneExecutionResult(success = false, errorMessage = rh.gs(CoreUiStrings.scene_ongoing_other_started))
        val endsAt = change.endsAt?.takeIf { it > now }
            ?: return SceneExecutionResult(success = false, errorMessage = rh.gs(CoreUiStrings.scene_change_end_not_later))
        return activate(ongoingScene(change), ongoingMinutes(endsAt, now))
    }

    /** The Ongoing scene: what [change] sets, under the reserved [Scene.ONGOING_ID], with no follow-up */
    private fun ongoingScene(change: SceneChange): Scene = Scene(
        id = Scene.ONGOING_ID,
        name = rh.gs(CoreUiStrings.scene_ongoing),
        icon = Scene.ONGOING_ICON,
        actions = listOfNotNull(
            change.profilePercentage?.let { SceneAction.ProfileSwitch(profileName = "", percentage = it) },
            change.targetMgdl?.let { SceneAction.TempTarget(reason = TT.Reason.CUSTOM, targetMgdl = it) },
            change.smb?.let { SceneAction.SmbToggle(enabled = it) }
        ),
        isDeletable = false
    )

    /** Whole minutes from [now] to [endsAt], rounded up: the Ongoing scene ends at the minute that was set, not one before */
    private fun ongoingMinutes(endsAt: Long, now: Long): Int = maxOf(1, ((endsAt - now + T.mins(1).msecs() - 1) / T.mins(1).msecs()).toInt())

    /** The confirmation of a change: the scene, then only what changes */
    private fun buildChangeLines(state: ActiveSceneState, change: SceneChange): List<ConfirmationLine> = buildList {
        add(ConfirmationLine(ConfirmationRole.SCENE, state.scene.name))
        change.endsAt?.let {
            add(ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(InterfacesStrings.confirmation_line, rh.gs(CoreUiStrings.scene_change_ends), dateUtil.timeString(it))))
        }
        change.profilePercentage?.let { percentage ->
            val current = state.scene.actions.filterIsInstance<SceneAction.ProfileSwitch>().firstOrNull()
            add(ConfirmationLine(ConfirmationRole.NORMAL, sceneActionLine(current?.copy(percentage = percentage) ?: SceneAction.ProfileSwitch(profileName = "", percentage = percentage))))
        }
        change.targetMgdl?.let { add(ConfirmationLine(ConfirmationRole.NORMAL, sceneActionLine(SceneAction.TempTarget(reason = TT.Reason.CUSTOM, targetMgdl = it)))) }
        change.smb?.let { add(ConfirmationLine(ConfirmationRole.NORMAL, sceneActionLine(SceneAction.SmbToggle(enabled = it)))) }
    }

    /** Whole minutes from [now] to [endsAt], at least one: a record made for them ends at the scene's end or just before */
    private fun remainingMinutes(endsAt: Long, now: Long): Int = maxOf(1, T.msecs(endsAt - now).mins().toInt())

    /** The scene with [action] in place of its action of the same kind, or added */
    private fun Scene.withAction(action: SceneAction): Scene {
        val index = actions.indexOfFirst { it::class == action::class }
        return copy(actions = if (index >= 0) actions.toMutableList().also { it[index] = action } else actions + action)
    }

    /**
     * The master-authored confirmation lines for a scene — name + duration + one line per action
     * (authored ONCE here), and the follow-up that starts when it ends, so the wearer knows what
     * they are setting in motion before they confirm. The catalog check is enough here: whether
     * the follow-up can run is decided when this scene ends, not now.
     */
    private fun buildSceneLines(scene: Scene, durationMinutes: Int): List<ConfirmationLine> = buildList {
        add(ConfirmationLine(ConfirmationRole.SCENE, scene.name))
        if (durationMinutes > 0)
            add(ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(InterfacesStrings.confirmation_line, rh.gs(CoreUiStrings.duration), formatMinutesAsDuration(durationMinutes, rh))))
        scene.actions.forEach { add(ConfirmationLine(ConfirmationRole.NORMAL, sceneActionLine(it))) }
        // The same "→ X" the Scenes list shows, in the scene colour on both the phone and the watch
        sceneChainResolver.resolveCatalogChainTarget(scene)?.let { add(ConfirmationLine(ConfirmationRole.SCENE, rh.gs(CoreUiStrings.scene_chain_indicator, it.name))) }
    }

    private fun sceneActionLine(action: SceneAction): String = when (action) {
        is SceneAction.TempTarget      -> rh.gs(CoreUiStrings.scene_action_tt, profileUtil.fromMgdlToStringWithUnits(action.targetMgdl))
        is SceneAction.ProfileSwitch   -> if (action.profileName.isNotEmpty())
            rh.gs(CoreUiStrings.scene_action_profile, action.profileName, action.percentage)
        else
            rh.gs(CoreUiStrings.scene_action_profile_pct_only, action.percentage)
        is SceneAction.SmbToggle       -> if (action.enabled) rh.gs(CoreUiStrings.scene_action_smb_on) else rh.gs(CoreUiStrings.scene_action_smb_off)
        is SceneAction.LoopModeChange  -> rh.gs(CoreUiStrings.scene_action_running_mode, translator.translate(action.mode))
        is SceneAction.CarePortalEvent -> rh.gs(CoreUiStrings.scene_action_careportal, translator.translate(action.type))
    }

    /**
     * Activate a scene: capture prior state, execute all actions, persist active state.
     * @param scene The scene to activate
     * @param durationMinutes Override duration in minutes (0 = indefinite)
     * @return Result of the execution
     */
    suspend fun activate(scene: Scene, durationMinutes: Int = scene.defaultDurationMinutes): SceneExecutionResult {

        // Defensive precondition gate — covers automation rules and races
        // where UI state lagged behind reality. UI normally disables the entry
        // point, but never trust the caller.
        validateActivation(scene)?.let { reason ->
            aapsLogger.warn(LTag.UI, "activate() blocked: $reason (scene='${scene.name}')")
            return SceneExecutionResult(success = false, errorMessage = reason)
        }

        // Wind down any currently active scene first.
        // - Not yet expired: full revert (TT/PS/RM cancel, SMB restore) so SceneA's effects don't
        //   leak past SceneB's start.
        // - Already expired: its expiry worker is either running right now (chained activation —
        //   we are inside that worker) or already finished, and onExpiry() has already reverted
        //   non-duration actions. Calling cancelUniqueWork on the running worker would cancel our
        //   own coroutine scope, so we just clear the state. REPLACE policy on the new
        //   scheduleExpiryWorker handles any leftover work.
        if (activeSceneManager.isActive()) {
            val previouslyExpired = activeSceneManager.isExpired()
            if (!previouslyExpired) {
                deactivate()
            } else {
                activeSceneManager.clearActive()
            }
        }

        val now = dateUtil.now()
        val durationMs = T.mins(durationMinutes.toLong()).msecs()

        // Execute each action
        val actionResults = mutableListOf<SceneExecutionResult.ActionResult>()
        for (action in scene.actions) {
            val result = executeAction(action, durationMinutes, now)
            actionResults.add(result)
        }

        // Capture record IDs of what we just created — used for chip detection and to spot manual
        // overrides at revert time. NS ids fill in asynchronously as records get uploaded.
        val scopedRecords = ActiveSceneState.ScopedRecords(
            ttId = actionResults.firstOrNull { it.action is SceneAction.TempTarget }?.recordId,
            psId = actionResults.firstOrNull { it.action is SceneAction.ProfileSwitch }?.recordId,
            rmId = actionResults.firstOrNull { it.action is SceneAction.LoopModeChange }?.recordId,
            teId = actionResults.firstOrNull { it.action is SceneAction.CarePortalEvent }?.recordId
        )

        val activeState = ActiveSceneState(
            scene = scene,
            activatedAt = now,
            durationMs = durationMs,
            scopedRecords = scopedRecords
        )
        activeSceneManager.setActive(activeState)

        // Schedule expiry notification if duration-based
        if (durationMs > 0) sceneExpiryScheduler.schedule(scene.name, durationMs)

        // Log user entry
        uel.log(
            action = Action.SCENE_ACTIVATED,
            source = Sources.Scene,
            note = scene.name,
            listValues = listOf(
                ValueWithUnit.SimpleString(scene.name),
                ValueWithUnit.Minute(durationMinutes)
            )
        )

        val allSuccess = actionResults.all { it.success }
        return SceneExecutionResult(
            success = allSuccess,
            actionResults = actionResults,
            errorMessage = if (!allSuccess) rh.gs(CoreUiStrings.scene_some_actions_failed) else null
        )
    }

    /**
     * Deactivate the currently active scene: revert prior state.
     * @return Result of the deactivation
     */
    suspend fun deactivate(): SceneExecutionResult {
        val activeState = activeSceneManager.getActiveState()
            ?: return SceneExecutionResult(success = false, errorMessage = rh.gs(CoreUiStrings.scene_no_active))

        val now = dateUtil.now()
        val actionResults = mutableListOf<SceneExecutionResult.ActionResult>()

        // Revert each action type based on prior state
        for (action in activeState.scene.actions) {
            val result = revertAction(action, activeState, now)
            actionResults.add(result)
        }

        // Clear active state and cancel expiry worker
        activeSceneManager.clearActive()
        sceneExpiryScheduler.cancel()

        // Log user entry
        uel.log(
            action = Action.SCENE_DEACTIVATED,
            source = Sources.Scene,
            note = activeState.scene.name,
            listValues = listOf(ValueWithUnit.SimpleString(activeState.scene.name))
        )

        val allSuccess = actionResults.all { it.success }
        return SceneExecutionResult(
            success = allSuccess,
            actionResults = actionResults,
            errorMessage = if (!allSuccess) rh.gs(CoreUiStrings.scene_some_reverts_failed) else null
        )
    }

    /**
     * Called when scene duration expires. Reverts only non-duration actions (SMB toggle)
     * since duration-based actions (TT, Profile, LoopMode) already expired on their own.
     * Marks the scene as expired so the banner shows "Dismiss" instead of "End Scene".
     */
    suspend fun onExpiry() {
        val activeState = activeSceneManager.getActiveState()
        if (activeState == null) {
            return
        }

        val now = dateUtil.now()

        // Revert actions whose effect does NOT end on its own once the duration elapses:
        //  - SmbToggle: only for a scene started by a version that still wrote the "Enable SMB" checkbox;
        //    its value from before is put back once. Today's scenes do not write it, see SmbSwitch.
        //  - ProfileSwitch: the timed ProfileSwitch record expires, but the EffectiveProfileSwitch it
        //    produced does NOT — an EPS has no end, getEffectiveProfileSwitchActiveAt() selects the latest
        //    EPS by timestamp, so the base profile only resumes once a NEW base-profile EPS exists.
        //    revertAction() creates it now (cancelProfileSwitch + EventProfileChangeRequested), exactly as
        //    deactivate() does, instead of leaving it to the master's next KeepAliveWorker pass — that pass
        //    can be up to ~5 min late and is skipped entirely while the pump is disconnected, widening the
        //    window during which a reconnecting client mirrors no active profile ("no profile set").
        // TT / LoopMode / CarePortal records self-expire via their own timestamp+duration queries.
        for (action in activeState.scene.actions) {
            if (action is SceneAction.SmbToggle || action is SceneAction.ProfileSwitch) {
                revertAction(action, activeState, now)
            }
        }

        // Mark as expired (keep state for banner display) instead of clearing.
        // Lifecycle change rides the existing RunningConfigurationPublisher cycle to clients.
        activeSceneManager.markExpired()

        // Log
        uel.log(
            action = Action.SCENE_DEACTIVATED,
            source = Sources.Scene,
            note = activeState.scene.name,
            listValues = listOf(ValueWithUnit.SimpleString(activeState.scene.name))
        )
    }

    /**
     * Dismiss the expired scene banner. No revert — everything already handled by onExpiry.
     *
     * The end itself raises no notification - the banner says it, and that is the one thing to confirm.
     * Only when the scene actually performed a ProfileSwitch is there a card to clear: the
     * single-instance "Basal profile in pump updated" one ([NotificationId.PROFILE_SET_OK]) that its
     * revert can raise. That card is meant to be silenced (#4959); the scoped dismiss here is a no-op
     * when suppression works and a cleanup when it leaks. Reading the active state before
     * [ActiveSceneManager.clearActive] is required — it is gone afterwards.
     */
    fun dismiss() {
        val hadProfileSwitch = activeSceneManager.getActiveState()
            ?.scene?.actions?.any { it is SceneAction.ProfileSwitch } == true
        activeSceneManager.clearActive()
        if (hadProfileSwitch) notificationManager.dismiss(NotificationId.PROFILE_SET_OK)
    }

    /**
     * Runs a scene-driven ProfileSwitch DB mutation ([block]) with the [ProfileSwitchSilentGate] armed, and
     * GUARANTEES the one-shot gate is disarmed again on every path that produces no observeChanges(ProfileSwitch)
     * emission: the write reported "no row changed" ([wroteRow] returns false) or threw. Only a real row change
     * leaves the gate armed — to be consumed by the emission that change triggers. Without this, a no-op or
     * throwing scene write would leak silence onto the NEXT unrelated profile switch (issue #4959 follow-up).
     * [block] is inlined into the caller's coroutine, so it may suspend.
     */
    private inline fun <T> silencedProfileWrite(wroteRow: (T) -> Boolean, block: () -> T): T {
        profileSwitchSilentGate.markNextSilent()
        val result = try {
            block()
        } catch (e: Exception) {
            profileSwitchSilentGate.consumeSilent()
            throw e
        }
        if (!wroteRow(result)) profileSwitchSilentGate.consumeSilent()
        return result
    }

    private suspend fun executeAction(
        action: SceneAction,
        sceneDurationMinutes: Int,
        now: Long
    ): SceneExecutionResult.ActionResult {
        return try {
            when (action) {
                is SceneAction.TempTarget      -> {
                    val ttDuration = if (sceneDurationMinutes > 0) T.mins(sceneDurationMinutes.toLong()).msecs() else Long.MAX_VALUE
                    val tempTarget = TT(
                        timestamp = now,
                        duration = ttDuration,
                        reason = action.reason,
                        lowTarget = action.targetMgdl,
                        highTarget = action.targetMgdl
                    )
                    val result = persistenceLayer.insertAndCancelCurrentTemporaryTarget(
                        temporaryTarget = tempTarget,
                        action = Action.TT,
                        source = Sources.Scene,
                        note = null,
                        listValues = listOf(
                            ValueWithUnit.Mgdl(action.targetMgdl),
                            ValueWithUnit.Minute(sceneDurationMinutes)
                        )
                    )
                    SceneExecutionResult.ActionResult(action, success = true, recordId = result.inserted.firstOrNull()?.id)
                }

                is SceneAction.ProfileSwitch   -> {
                    val store = profileRepository.profile.value
                    // Use the BASE profile name as fallback — getProfileName() returns the display name
                    // including temp-% suffix (e.g. "Test (60%)"), which doesn't exist in the profile store.
                    val profileName = action.profileName.ifEmpty { profileFunction.getOriginalProfileName() }
                    // The switch has to record an insulin. A scene runs unattended, so with nothing in force there is
                    // nobody to ask — fail the action rather than stamp an arbitrary catalogue entry onto it.
                    val iCfg = profileFunction.getRunningOrRequestedICfg()
                    if (store != null && iCfg != null) {
                        // Scene-driven profile write: suppress the central "Basal profile in pump updated"
                        // notification for the pump write this insert triggers (issue #4959). createProfileSwitch
                        // wrote a PS row (and will emit) iff it returns non-null; silencedProfileWrite resets the
                        // gate on the null / throwing paths.
                        val ps = silencedProfileWrite(wroteRow = { it != null }) {
                            profileFunction.createProfileSwitch(
                                profileStore = store,
                                profileName = profileName,
                                durationInMinutes = sceneDurationMinutes,
                                percentage = action.percentage,
                                timeShiftInHours = action.timeShiftHours,
                                timestamp = now,
                                action = Action.PROFILE_SWITCH,
                                source = Sources.Scene,
                                note = null,
                                listValues = listOf(
                                    ValueWithUnit.SimpleString(action.profileName),
                                    ValueWithUnit.Percent(action.percentage),
                                    ValueWithUnit.Minute(sceneDurationMinutes)
                                ),
                                iCfg = iCfg
                            )
                        }
                        // Also when another change event leads to the pump write, see ProfileSwitchSilentGate.markSilent
                        ps?.let { profileSwitchSilentGate.markSilent(it.id, now) }
                        SceneExecutionResult.ActionResult(
                            action = action,
                            success = ps != null,
                            recordId = ps?.id,
                            errorMessage = if (ps == null) "createProfileSwitch returned null for '$profileName'" else null
                        )
                    } else if (store == null) {
                        SceneExecutionResult.ActionResult(action, success = false, errorMessage = rh.gs(CoreUiStrings.scene_no_profile_store))
                    } else {
                        SceneExecutionResult.ActionResult(action, success = false, errorMessage = rh.gs(CoreUiStrings.profile_switch_no_insulin))
                    }
                }

                // Nothing to write: while the scene runs, its SMB setting is the switch in force, see SmbSwitch.
                // The "Enable SMB" checkbox is not touched, so nothing has to be put back at the end.
                is SceneAction.SmbToggle       -> SceneExecutionResult.ActionResult(action, success = true)

                is SceneAction.LoopModeChange  -> {
                    val result = persistenceLayer.insertOrUpdateRunningMode(
                        runningMode = RM(
                            timestamp = now,
                            mode = action.mode,
                            autoForced = false,
                            duration = T.mins(sceneDurationMinutes.toLong()).msecs()
                        ),
                        action = Action.RUNNING_MODE,
                        source = Sources.Scene,
                        listValues = listOf(ValueWithUnit.SimpleString(action.mode.name))
                    )
                    SceneExecutionResult.ActionResult(action, success = true, recordId = result.inserted.firstOrNull()?.id)
                }

                is SceneAction.CarePortalEvent -> {
                    val teDuration = if (sceneDurationMinutes > 0) T.mins(sceneDurationMinutes.toLong()).msecs() else Long.MAX_VALUE
                    val te = TE(
                        timestamp = now,
                        type = action.type,
                        duration = teDuration,
                        note = action.note,
                        enteredBy = "AAPS",
                        glucoseUnit = GlucoseUnit.MGDL
                    )
                    val result = persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
                        therapyEvent = te,
                        action = Action.CAREPORTAL,
                        source = Sources.Scene,
                        note = action.note,
                        listValues = listOf(
                            ValueWithUnit.TEType(action.type),
                            ValueWithUnit.Minute(sceneDurationMinutes)
                        )
                    )
                    SceneExecutionResult.ActionResult(action, success = true, recordId = result.inserted.firstOrNull()?.id)
                }
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.UI, "Failed to execute scene action: $action", e)
            SceneExecutionResult.ActionResult(action, success = false, errorMessage = e.message)
        }
    }

    private suspend fun revertAction(
        action: SceneAction,
        state: ActiveSceneState,
        now: Long
    ): SceneExecutionResult.ActionResult {
        val scoped = state.scopedRecords
        return try {
            when (action) {
                is SceneAction.TempTarget      -> {
                    // Check if scene's TT is still active (not manually overridden)
                    val currentTt = persistenceLayer.getTemporaryTargetActiveAt(now)
                    if (scoped.ttId != null && currentTt?.id == scoped.ttId) {
                        persistenceLayer.cancelCurrentTemporaryTargetIfAny(
                            timestamp = now,
                            action = Action.CANCEL_TT,
                            source = Sources.Scene,
                            note = null,
                            listValues = emptyList()
                        )
                    } else {
                        aapsLogger.info(LTag.UI, "Skipping TT revert — TT was changed during scene")
                    }
                    SceneExecutionResult.ActionResult(action, success = true)
                }

                is SceneAction.ProfileSwitch   -> {
                    // Shorten the scene's PS so its window ends now; the resolver picks up
                    // any underlying temp/permanent PS automatically (mirrors TT/RM revert).
                    // Override-protection: if neither the requested switch nor the active EPS is the
                    // scene's PS, the user changed profile during the scene — leave their choice alone.
                    // The requested switch counts too: until the pump has set the scene's PS, the EPS is
                    // still the one from before. An insulin change during the scene is not a change of
                    // profile: ActiveSceneManager follows the copy it makes of the scene's PS. Asked here,
                    // not left to its change event, which may not have run yet, or not at all when the app
                    // was killed in between.
                    val psId = activeSceneManager.followInsulinCopyNow() ?: scoped.psId
                    val requested = persistenceLayer.getProfileSwitchActiveAt(now)
                    val currentEps = persistenceLayer.getEffectiveProfileSwitchActiveAt(now)

                    if (psId != null && (requested?.id == psId || currentEps?.originalPsId == psId)) {
                        restoreProfileBeforeScene(requested?.takeIf { it.id == psId }, state, now)?.let { reason ->
                            return SceneExecutionResult.ActionResult(action, success = false, errorMessage = reason)
                        }
                        // Scene revert is an internal/automatic write — suppress the central "Basal profile in
                        // pump updated" notification (issue #4959). Two triggers reach onProfileChanged for this
                        // revert: cancelProfileSwitch's observeChanges(PS) emission (silenced by the armed gate) AND
                        // the explicit silent=true event below (which guarantees the revert write even if cancel was
                        // a no-op). cancelProfileSwitch changed a row (and will emit) iff its result has updates;
                        // silencedProfileWrite resets the gate on the no-op / throwing paths.
                        silencedProfileWrite(wroteRow = { it.updated.isNotEmpty() }) {
                            persistenceLayer.cancelProfileSwitch(
                                id = psId,
                                timestamp = now,
                                action = Action.PROFILE_SWITCH,
                                source = Sources.Scene,
                                note = null,
                                listValues = emptyList()
                            )
                        }
                        // The switch now in force is the one the pump gets: its write is the scene's too
                        persistenceLayer.getProfileSwitchActiveAt(now)?.let { profileSwitchSilentGate.markSilent(it.id, now) }
                        rxBus.send(EventProfileChangeRequested(silent = true))
                    } else {
                        aapsLogger.info(LTag.UI, "Skipping profile revert — profile was changed during scene")
                    }
                    SceneExecutionResult.ActionResult(action, success = true)
                }

                is SceneAction.SmbToggle       -> {
                    // A scene ends its SMB setting by ending. Only one started by a version that still wrote the
                    // checkbox has a value from before to put back.
                    state.priorSmb?.let { preferences.put(BooleanKey.ApsUseSmb, it) }
                    SceneExecutionResult.ActionResult(action, success = true)
                }

                is SceneAction.LoopModeChange  -> {
                    // Check if scene's running mode is still active (not manually overridden)
                    val currentRm = persistenceLayer.getRunningModeActiveAt(now)
                    if (scoped.rmId != null && currentRm.id == scoped.rmId) {
                        persistenceLayer.cancelRunningMode(
                            id = scoped.rmId!!,
                            timestamp = now,
                            action = Action.RUNNING_MODE,
                            source = Sources.Scene,
                            listValues = emptyList()
                        )
                    } else {
                        aapsLogger.info(LTag.UI, "Skipping loop mode revert — mode was changed during scene")
                    }
                    SceneExecutionResult.ActionResult(action, success = true)
                }

                is SceneAction.CarePortalEvent -> {
                    // Cut the scene's TE so its window ends at scene end (mirrors TT/PS/RM revert).
                    // For temp scenes the duration was already finite; for indefinite scenes it
                    // was Long.MAX_VALUE and gets shortened here. Skips if id missing (legacy
                    // state where TE id wasn't captured).
                    //
                    // No override-protection check (unlike PS/RM): TE has no "currently active"
                    // concept (multiple TEs coexist; no getActiveTherapyEventAt query). The
                    // transaction's own guards (invalid / started-after / already-finished)
                    // catch invalidations. Edit-during-scene of the TE's duration is a known
                    // minor gap — deemed acceptable since CarePortal events are stamps, not
                    // typically edited mid-scene.
                    scoped.teId?.let { teId ->
                        persistenceLayer.cancelTherapyEvent(
                            id = teId,
                            timestamp = now,
                            action = Action.CAREPORTAL,
                            source = Sources.Scene,
                            note = null,
                            listValues = emptyList()
                        )
                    }
                    SceneExecutionResult.ActionResult(action, success = true)
                }
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.UI, "Failed to revert scene action: $action", e)
            SceneExecutionResult.ActionResult(action, success = false, errorMessage = e.message)
        }
    }

    /**
     * An indefinite scene's profile switch is permanent, so an insulin change during the scene has no switch under it
     * to give the new insulin to: it only copies the scene's switch. Cutting that copy would bring back the scene's own
     * switch, or the profile from before the scene with the old insulin (#5081). So the profile from before the scene
     * is written again with the insulin of the copy, before the copy is cut. It is the newest switch then, so cutting
     * the copy changes nothing more, and the pump sets the profile only once.
     *
     * It is a copy of the switch from before the scene, not of the profile store's version, so a profile renamed or
     * edited during the scene does not matter.
     *
     * Only for a copy: a permanent [sceneSwitch] newer than the scene's start. The scene's own switch has the insulin
     * of the scene's start, which is not a reason to change the insulin under it.
     *
     * Returns why it could not be done, or null. Then the scene's switch is not cut, because a percentage that stays is
     * better than an old insulin, and a notification says so: the End Scene dialog does not show the result.
     */
    private suspend fun restoreProfileBeforeScene(sceneSwitch: PS?, state: ActiveSceneState, now: Long): String? {
        if (sceneSwitch == null || sceneSwitch.duration != 0L || sceneSwitch.timestamp <= state.activatedAt) return null
        val before = persistenceLayer.getPermanentProfileSwitchActiveAt(state.activatedAt - 1)
        val restored = if (before == null) null else {
            silencedProfileWrite(wroteRow = { it != null }) {
                profileFunction.createProfileSwitchLike(
                    original = before,
                    timestamp = now,
                    duration = 0L,
                    iCfg = sceneSwitch.iCfg,
                    action = Action.PROFILE_SWITCH,
                    source = Sources.Scene,
                    note = null,
                    listValues = listOf(ValueWithUnit.SimpleString(before.profileName), ValueWithUnit.Percent(before.percentage))
                )
            }
        }
        if (restored != null) {
            profileSwitchSilentGate.markSilent(restored.id, now)
            return null
        }
        val reason = if (before == null) rh.gs(CoreUiStrings.scene_no_profile_before)
        else profileFunction.profileSwitchLikeRefusal(before, now, 0L, sceneSwitch.iCfg) ?: rh.gs(CoreUiStrings.invalid_profile)
        aapsLogger.error(LTag.UI, "Scene '${state.scene.name}': the profile from before it was not written, its switch ${sceneSwitch.id} stays: $reason")
        notificationManager.post(
            id = NotificationId.SCENE_PROFILE_NOT_RESTORED,
            text = rh.gs(CoreUiStrings.scene_profile_not_restored, state.scene.name, reason),
            validMinutes = 0
        )
        return reason
    }

    companion object {

        // A parked (prepared-but-not-committed) scene older than this is discarded on the next prepare — an
        // abandoned confirmation can't be committed long after the fact. Comfortably covers the round-trip window.
        private const val PARK_TTL_MS = 2L * 60L * 1000L
    }
}
