package app.aaps.ui.compose.scenes.wizard

import androidx.compose.runtime.Stable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneAction
import app.aaps.core.data.model.SceneEndAction
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TTPreset
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.scenes.SceneStore
import app.aaps.core.interfaces.tempTargets.toTTPresets
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.extensions.profileNames
import app.aaps.core.objects.extensions.toScenes
import app.aaps.ui.compose.scenes.SceneTemplate
import app.aaps.ui.compose.tempTarget.targetInUnitsForDisplay
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlin.reflect.KClass
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Stable
@AssistedInject
class SceneWizardViewModel(
    @Assisted savedStateHandle: SavedStateHandle,
    private val sceneRepository: SceneStore,
    private val profileRepository: ProfileRepository,
    private val profileUtil: ProfileUtil,
    private val preferences: Preferences,
    private val translator: Translator,
    private val dateUtil: DateUtil,
    private val rh: TextResolver
) : ViewModel() {

    companion object {

        const val STEP_TEMPLATE = 0
        const val STEP_INFO = 1
        const val STEP_PROFILE = 2
        const val STEP_TEMP_TARGET = 3
        const val STEP_SMB = 4
        const val STEP_LOOP_MODE = 5
        const val STEP_CAREPORTAL = 6
        const val STEP_DURATION = 7
        const val STEP_CHAIN = 8
        const val STEP_NAME_ICON = 9

        /** The target of a scene that had none yet, as a new temp target preset has */
        const val DEFAULT_TT_MGDL = 100.0
    }

    /** What the step dots show: [step] of [total], 0-based, counted from the first step that has dots. */
    data class Progress(val step: Int, val total: Int)

    /**
     * The step dots for [state], or null on the template picker, which is not a step. The info step is one only for
     * a new scene from a template: editing starts at the profile step, and a blank scene has no info to show. Before,
     * the dots counted the info step on that step and left it out of the total after it, so a new scene ended on
     * "Step 9 of 8", and an edited one on "Step 8 of 7".
     */
    fun progress(state: WizardState): Progress? {
        val first = if (isEditMode || state.template == SceneTemplate.BLANK) STEP_PROFILE else STEP_INFO
        if (state.currentStep < first) return null
        return Progress(step = state.currentStep - first, total = STEP_NAME_ICON - first + 1)
    }

    data class WizardState(
        val template: SceneTemplate? = null,
        val currentStep: Int = STEP_TEMPLATE,
        // Per-action toggles
        val profileEnabled: Boolean = false,
        val ttEnabled: Boolean = false,
        val smbEnabled: Boolean = false,
        val runningModeEnabled: Boolean = false,
        val carePortalEnabled: Boolean = false,
        // Action configs
        val profileAction: SceneAction.ProfileSwitch = SceneAction.ProfileSwitch(profileName = "", percentage = 100),
        val ttAction: SceneAction.TempTarget = SceneAction.TempTarget(targetMgdl = DEFAULT_TT_MGDL),
        val smbAction: SceneAction.SmbToggle = SceneAction.SmbToggle(enabled = false),
        val runningModeAction: SceneAction.LoopModeChange = SceneAction.LoopModeChange(mode = RM.Mode.CLOSED_LOOP_LGS),
        val carePortalAction: SceneAction.CarePortalEvent = SceneAction.CarePortalEvent(type = TE.Type.EXERCISE),
        // Metadata
        val durationMinutes: Int = 60,
        val chainTargetId: String? = null,
        val name: String = "",
        val icon: String = "star"
    )

    private val editingSceneId: String? = savedStateHandle.get<String>("sceneId")
    val isEditMode: Boolean = editingSceneId != null

    private val _state = MutableStateFlow(WizardState())
    val state: StateFlow<WizardState> = _state.asStateFlow()

    init {
        if (editingSceneId != null) {
            val scene = sceneRepository.getScene(editingSceneId)
            if (scene != null) loadScene(scene)
        }
    }

    private fun loadScene(scene: Scene) {
        val profileAction = scene.actions.filterIsInstance<SceneAction.ProfileSwitch>().firstOrNull()
        val ttAction = scene.actions.filterIsInstance<SceneAction.TempTarget>().firstOrNull()
        val smbAction = scene.actions.filterIsInstance<SceneAction.SmbToggle>().firstOrNull()
        val loopModeAction = scene.actions.filterIsInstance<SceneAction.LoopModeChange>().firstOrNull()
        val carePortalAction = scene.actions.filterIsInstance<SceneAction.CarePortalEvent>().firstOrNull()

        _state.value = WizardState(
            currentStep = STEP_PROFILE,
            profileEnabled = profileAction != null,
            ttEnabled = ttAction != null,
            smbEnabled = smbAction != null,
            runningModeEnabled = loopModeAction != null,
            carePortalEnabled = carePortalAction != null,
            profileAction = profileAction ?: SceneAction.ProfileSwitch(profileName = "", percentage = 100),
            ttAction = ttAction ?: SceneAction.TempTarget(targetMgdl = DEFAULT_TT_MGDL),
            smbAction = smbAction ?: SceneAction.SmbToggle(enabled = false),
            runningModeAction = loopModeAction ?: SceneAction.LoopModeChange(mode = RM.Mode.CLOSED_LOOP_LGS),
            carePortalAction = carePortalAction ?: SceneAction.CarePortalEvent(type = TE.Type.EXERCISE),
            durationMinutes = scene.defaultDurationMinutes,
            chainTargetId = (scene.endAction as? SceneEndAction.ChainScene)?.sceneId
                ?.takeIf { id -> sceneRepository.getScene(id) != null },
            name = scene.name,
            icon = scene.icon
        )
    }

    /** Other existing scenes available as chain targets (all except the one being edited), reactive. */
    val availableChainTargets: StateFlow<List<Scene>> = sceneRepository.scenesFlow
        .map { raw -> raw.toScenes().filter { it.id != editingSceneId } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = sceneRepository.getScenes().filter { it.id != editingSceneId }
        )

    val profileNames: List<String>
        get() = profileRepository.profileNames()

    /** The presets whose target the editor can copy: the fixed ones first, then the user's by name */
    val ttPresets: List<TTPreset>
        get() = preferences.get(StringNonKey.TempTargetPresets).toTTPresets()
            .sortedWith(compareBy<TTPreset> { it.isDeletable }.thenBy { it.name.orEmpty().lowercase() })

    /** The units the target is entered in */
    val units: GlucoseUnit
        get() = profileUtil.units

    /** A target in mg/dL in the user's units, without the unit */
    fun formatBg(mgdl: Double): String =
        profileUtil.fromMgdlToStringInUnits(mgdl)

    /** A target in mg/dL as the editor shows it */
    fun ttTargetInUnits(mgdl: Double): Double =
        profileUtil.targetInUnitsForDisplay(mgdl, units)

    /**
     * The target entered in the editor, in [units]. The value the editor shows already is no change: a target copied
     * from a preset stays the preset's exact mg/dL, and does not become the rounded mmol/L value converted back.
     */
    fun setTtTargetInUnits(value: Double) {
        _state.update {
            if (value == ttTargetInUnits(it.ttAction.targetMgdl)) it
            else it.copy(ttAction = SceneAction.TempTarget(targetMgdl = profileUtil.convertToMgdl(value, units)))
        }
    }

    /** Copies the target of [preset] once. The scene does not follow the preset after that. */
    fun copyTtFromPreset(preset: TTPreset) {
        _state.update { it.copy(ttAction = SceneAction.TempTarget(targetMgdl = preset.targetValue)) }
    }

    fun translateEventType(type: TE.Type): String = translator.translate(type)

    fun selectTemplate(template: SceneTemplate) {
        // KClass.isInstance rather than Class.isInstance: the same test, without JVM reflection.
        val hasAction = { cls: KClass<*> -> template.defaultActions.any { cls.isInstance(it) } }

        // The template's own target; the temp target step can copy the target of a preset
        val ttAction = template.defaultActions.filterIsInstance<SceneAction.TempTarget>().firstOrNull()
            ?: SceneAction.TempTarget(targetMgdl = DEFAULT_TT_MGDL)

        val carePortalAction = template.defaultActions.filterIsInstance<SceneAction.CarePortalEvent>().firstOrNull()
            ?: SceneAction.CarePortalEvent(type = TE.Type.EXERCISE)

        val profileAction = template.defaultActions.filterIsInstance<SceneAction.ProfileSwitch>().firstOrNull()
            ?: SceneAction.ProfileSwitch(profileName = "", percentage = 100)

        val smbAction = template.defaultActions.filterIsInstance<SceneAction.SmbToggle>().firstOrNull()
            ?: SceneAction.SmbToggle(enabled = false)

        val loopModeAction = template.defaultActions.filterIsInstance<SceneAction.LoopModeChange>().firstOrNull()
            ?: SceneAction.LoopModeChange(mode = RM.Mode.CLOSED_LOOP_LGS)

        val templateName = rh.gs(template.nameResId)

        _state.value = WizardState(
            template = template,
            currentStep = if (template == SceneTemplate.BLANK) STEP_PROFILE else STEP_INFO,
            profileEnabled = hasAction(SceneAction.ProfileSwitch::class),
            ttEnabled = hasAction(SceneAction.TempTarget::class),
            smbEnabled = hasAction(SceneAction.SmbToggle::class),
            runningModeEnabled = hasAction(SceneAction.LoopModeChange::class),
            carePortalEnabled = hasAction(SceneAction.CarePortalEvent::class),
            profileAction = profileAction,
            ttAction = ttAction,
            smbAction = smbAction,
            runningModeAction = loopModeAction,
            carePortalAction = carePortalAction,
            durationMinutes = template.defaultDurationMinutes,
            name = if (template == SceneTemplate.BLANK) "" else templateName,
            icon = template.icon
        )
    }

    fun next() {
        _state.update {
            val nextStep = it.currentStep + 1
            if (nextStep <= STEP_NAME_ICON) it.copy(currentStep = nextStep) else it
        }
    }

    fun back() {
        _state.update {
            val prevStep = it.currentStep - 1
            val minStep = if (isEditMode) STEP_PROFILE else STEP_TEMPLATE
            // Skip info step when going back from Blank template
            val target = if (!isEditMode && prevStep == STEP_INFO && it.template == SceneTemplate.BLANK) STEP_TEMPLATE else prevStep
            if (target >= minStep) it.copy(currentStep = target) else it
        }
    }

    fun setProfileEnabled(enabled: Boolean) {
        _state.update { it.copy(profileEnabled = enabled) }
    }

    fun setTtEnabled(enabled: Boolean) {
        _state.update { it.copy(ttEnabled = enabled) }
    }

    fun setSmbEnabled(enabled: Boolean) {
        _state.update { it.copy(smbEnabled = enabled) }
    }

    fun setLoopModeEnabled(enabled: Boolean) {
        _state.update { it.copy(runningModeEnabled = enabled) }
    }

    fun setCarePortalEnabled(enabled: Boolean) {
        _state.update { it.copy(carePortalEnabled = enabled) }
    }

    fun updateProfileAction(action: SceneAction) {
        if (action is SceneAction.ProfileSwitch) _state.update { it.copy(profileAction = action) }
    }

    fun updateSmbAction(action: SceneAction) {
        if (action is SceneAction.SmbToggle) _state.update { it.copy(smbAction = action) }
    }

    fun updateLoopModeAction(action: SceneAction) {
        if (action is SceneAction.LoopModeChange) _state.update { it.copy(runningModeAction = action) }
    }

    fun updateCarePortalAction(action: SceneAction) {
        if (action is SceneAction.CarePortalEvent) _state.update { it.copy(carePortalAction = action) }
    }

    fun setDuration(minutes: Int) {
        _state.update { it.copy(durationMinutes = minutes) }
    }

    fun setChainTarget(targetId: String?) {
        _state.update { it.copy(chainTargetId = targetId) }
    }

    fun setName(name: String) {
        _state.update { it.copy(name = name) }
    }

    fun setIcon(iconKey: String) {
        _state.update { it.copy(icon = iconKey) }
    }

    @OptIn(ExperimentalUuidApi::class)
    fun save(): Boolean {
        val s = _state.value
        if (s.name.isBlank()) return false

        val sceneId = editingSceneId ?: Uuid.random().toString()
        // Defensive: self-chain would infinite-loop on zero-duration scenes.
        // availableChainTargets already filters out editingSceneId, so this is only reachable
        // if state is manipulated outside the wizard UI — keep as a backstop.
        if (s.chainTargetId == sceneId) return false

        val actions = buildList {
            if (s.profileEnabled) add(s.profileAction)
            if (s.ttEnabled) add(s.ttAction)
            if (s.smbEnabled) add(s.smbAction)
            if (s.runningModeEnabled) add(s.runningModeAction)
            if (s.carePortalEnabled) add(s.carePortalAction)
        }

        val endAction = s.chainTargetId?.let { SceneEndAction.ChainScene(it) }
            ?: SceneEndAction.Notification

        val scene = Scene(
            id = sceneId,
            name = s.name,
            icon = s.icon,
            defaultDurationMinutes = s.durationMinutes,
            actions = actions,
            endAction = endAction,
            isDeletable = true
        )
        sceneRepository.saveScene(scene)
        return true
    }

    /**
     * The same split assisted injection expresses everywhere: [SavedStateHandle] comes from the
     * caller, everything else from the graph. MetroViewModelFactory tries the assisted map before the
     * plain one, so the screen still calls metroViewModel() and nothing at the call site says this
     * view model is built differently.
     */
    @ContributesIntoMap(AppScope::class, binding = binding<ViewModelAssistedFactory>())
    @ViewModelAssistedFactoryKey(SceneWizardViewModel::class)
    @AssistedFactory
    fun interface Factory : ViewModelAssistedFactory {

        override fun create(extras: CreationExtras): SceneWizardViewModel = create(extras.createSavedStateHandle())

        fun create(@Assisted savedStateHandle: SavedStateHandle): SceneWizardViewModel
    }
}
