package app.aaps.ui.compose.scenesSheet

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneAction
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.automation.Automation
import app.aaps.core.interfaces.automation.AutomationIconData
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.rx.events.EventLoopUpdateGui
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.interfaces.scenes.SceneActions
import app.aaps.core.interfaces.scenes.SceneStore
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.CoreUiStrings
import app.aaps.ui.compose.scenes.sceneSummaryWithChain
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class AutomationActionItem(
    val eventId: String,
    val title: String,
    val firstActionIcon: AutomationIconData?,
    val actionsDescription: List<String> = emptyList(),
    val triggerIcons: List<AutomationIconData> = emptyList(),
    val actionIcons: List<AutomationIconData> = emptyList(),
    /** Localized reason why this item is currently not activatable, or null if it is. */
    val activationReason: String? = null
)

@Immutable
data class SceneSheetItem(
    val id: String,
    val name: String,
    /** "3 actions, 2 h → Cooldown", the same line as Manage → Scenes. */
    val summary: String,
    val iconKey: String,
    /** Localized reason why this scene is currently not activatable, or null if it is. */
    val activationReason: String? = null
)

/**
 * The card at the top of the sheet: the running scene with its values, or with none running the Ongoing scene, which
 * starts from what the phone has now ([ongoing]).
 */
@Immutable
data class SceneCardState(
    val ongoing: Boolean,
    val name: String,
    val iconKey: String,
    val base: SceneValues,
    val units: GlucoseUnit,
    /** Where the target starts when the scene sets none: the target of the profile */
    val startTargetMgdl: Double,
    /** Localized reason why nothing can be applied now, or null when it can */
    val disabledReason: String? = null
)

@Immutable
data class ScenesUiState(
    val items: List<AutomationActionItem> = emptyList(),
    val sceneItems: List<SceneSheetItem> = emptyList(),
    val sceneCard: SceneCardState? = null
)

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class ScenesViewModel(
    private val automation: Automation,
    private val activePlugin: ActivePlugin,
    private val loop: Loop,
    private val profileFunction: ProfileFunction,
    private val config: Config,
    private val rxBus: RxBus,
    private val sceneRepository: SceneStore,
    private val sceneActions: SceneActions,
    private val rh: TextResolver,
    private val nsClient: NsClient,
    private val activeSceneSync: ActiveSceneSync,
    private val smbSwitch: SmbSwitch,
    private val profileUtil: ProfileUtil,
    private val persistenceLayer: PersistenceLayer,
    private val dateUtil: DateUtil
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScenesUiState())
    val uiState: StateFlow<ScenesUiState> = _uiState.asStateFlow()

    /** AAPSCLIENT-only WS-reachability signal — overlays "Master disconnected" on every gate. */
    private val masterReachable: StateFlow<Boolean> = nsClient.masterReachable

    init {
        setupEventListeners()
        refreshState()
    }

    private fun setupEventListeners() {
        // RxBus flows are hot and don't replay, so initial subscription doesn't refresh —
        // init { refreshState() } below covers the cold start.
        rxBus.toFlow(EventRefreshOverview::class)
            .onEach { refreshState() }.launchIn(viewModelScope)
        // StateFlow — drop(1) since init{} already reads current automation events; only react to changes.
        automation.events.drop(1)
            .onEach { refreshState() }.launchIn(viewModelScope)
        // Pump init / loop mode / profile load can flip the automation gate.
        // Without these, transient "no profile / pump disconnected" windows
        // would wipe automation items and never restore them until another
        // event (e.g. editing a scene) re-fired refreshState.
        rxBus.toFlow(EventPumpStatusChanged::class)
            .onEach { refreshState() }.launchIn(viewModelScope)
        rxBus.toFlow(EventLoopUpdateGui::class)
            .onEach { refreshState() }.launchIn(viewModelScope)
        rxBus.toFlow(EventInitializationChanged::class)
            .onEach { refreshState() }.launchIn(viewModelScope)
        // StateFlow — drop(1) since init{} already reads current scenes; only react to changes.
        sceneRepository.scenesFlow
            .drop(1).onEach { refreshState() }.launchIn(viewModelScope)
        // Reachability flips need to re-render — same path as a scene/automation refresh.
        masterReachable
            .drop(1).onEach { refreshState() }.launchIn(viewModelScope)
        // The card shows the running scene, and the SMB in force when it starts the Ongoing one
        activeSceneSync.activeSceneState
            .drop(1).onEach { refreshState() }.launchIn(viewModelScope)
        smbSwitch.observe()
            .drop(1).onEach { refreshState() }.launchIn(viewModelScope)
    }

    fun refreshState() {
        viewModelScope.launch {
            // On AAPSCLIENT, master-disconnected overrides every per-scene / per-automation
            // gate — the action can't reach master regardless of what the local validator says.
            val masterOfflineReason: String? =
                if (!masterReachable.value)
                    rh.gs(if (!nsClient.masterControlAllowed.value) CoreUiStrings.scene_lock_reason_control_disabled else CoreUiStrings.scene_lock_reason_master_offline)
                else null

            // Scenes are *definitions* — show them regardless of pump/loop/profile state.
            // Per-scene activation gating is computed via the shared validator and
            // surfaced as activationReason; the UI renders disabled scenes dimmed
            // with the reason as a subtitle. SceneExecutor.activate() also gates
            // defensively, so non-UI callers can't bypass.
            val scenes = sceneRepository.getScenes().filter { it.isEnabled }.map { scene ->
                SceneSheetItem(
                    id = scene.id,
                    name = scene.name,
                    summary = sceneSummaryWithChain(scene, rh, sceneRepository::getScene),
                    iconKey = scene.icon,
                    activationReason = masterOfflineReason ?: sceneActions.validateActivation(scene)
                )
            }

            // Automation user actions DO depend on a runnable runtime. Instead of
            // hiding items under bad conditions, show them disabled with a reason
            // — same UX as scenes. Watch-only mode still hides them entirely since
            // they belong on the watch face in that configuration.
            val watchOnly = config.isEnabled(ExternalOptions.SHOW_USER_ACTIONS_ON_WATCH_ONLY)
            val automationReason: String? = when {
                watchOnly                                -> null  // hidden, not disabled
                masterOfflineReason != null              -> masterOfflineReason
                loop.runningMode().pausesLoopExecution() -> rh.gs(InterfacesStrings.pump_disconnected)
                !activePlugin.activePump.isInitialized() ||
                    profileFunction.getProfile() == null -> rh.gs(CoreUiStrings.pump_not_initialized_profile_not_set)

                else                                     -> null
            }

            // Read directly from the flow's current snapshot — same source we already collect for
            // refresh triggers, so the displayed list matches the value that caused the refresh.
            // (Previously called automation.userEvents() which re-snapshots independently and was
            // also pre-filtering isEnabled — making the inline filter partly redundant.)
            // Automation executes on master only — a client never lists runnable user actions.
            val items = if (watchOnly || !automation.executionEnabled) emptyList()
            else automation.events.value.filter { it.userAction && it.isEnabled && it.canRun() }.map { event ->
                AutomationActionItem(
                    eventId = event.id,
                    title = event.title,
                    firstActionIcon = event.firstActionIcon(),
                    actionsDescription = event.actionsDescription(),
                    triggerIcons = event.triggerIcons().toList(),
                    actionIcons = event.actionIcons().toList(),
                    activationReason = automationReason
                )
            }

            _uiState.update { it.copy(items = items, sceneItems = scenes, sceneCard = sceneCard(masterOfflineReason)) }
        }
    }

    /**
     * The running scene's values, or with no scene running what the phone has now. A value the scene does not set shows
     * what applies now: the profile percentage, the SMB in force. Its target shows none, and a step sets one from the
     * target of the profile.
     */
    private suspend fun sceneCard(masterOfflineReason: String?): SceneCardState? {
        val now = dateUtil.now()
        val profile = profileFunction.getProfile() ?: return null
        val state = activeSceneSync.getActiveState()?.takeIf { it.isRunning(now) }
        val smbInForce = smbSwitch.inForce().isOn
        if (state != null) {
            val actions = state.scene.actions
            return SceneCardState(
                ongoing = false,
                name = state.scene.name,
                iconKey = state.scene.icon,
                base = SceneValues(
                    endsAt = state.endsAt,
                    percentage = actions.filterIsInstance<SceneAction.ProfileSwitch>().firstOrNull()?.percentage ?: profile.percentage,
                    targetMgdl = actions.filterIsInstance<SceneAction.TempTarget>().firstOrNull()?.targetMgdl,
                    smb = actions.filterIsInstance<SceneAction.SmbToggle>().firstOrNull()?.enabled ?: smbInForce
                ),
                units = profileUtil.units,
                startTargetMgdl = profile.getTargetMgdl(),
                disabledReason = masterOfflineReason
            )
        }
        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(now)
        return SceneCardState(
            ongoing = true,
            name = rh.gs(CoreUiStrings.scene_ongoing),
            iconKey = Scene.ONGOING_ICON,
            // No end yet: the card sets one, an hour from when it opens
            base = SceneValues(endsAt = null, percentage = profile.percentage, targetMgdl = tempTarget?.let { (it.lowTarget + it.highTarget) / 2 }, smb = smbInForce),
            units = profileUtil.units,
            startTargetMgdl = profile.getTargetMgdl(),
            disabledReason = masterOfflineReason
                ?: if (loop.runningMode().pausesLoopExecution()) rh.gs(InterfacesStrings.pump_disconnected)
                else if (!activePlugin.activePump.isInitialized()) rh.gs(CoreUiStrings.pump_not_initialized_profile_not_set)
                else null
        )
    }

    /** Clock time of [mills], for the end of the scene */
    fun formatTime(mills: Long): String = dateUtil.timeString(mills)

    /** [mgdl] in the user's units, with the unit */
    fun formatTarget(mgdl: Double): String = profileUtil.fromMgdlToStringWithUnits(mgdl)

    /** Now, for the card's end time */
    fun now(): Long = dateUtil.now()

}
