package app.aaps.pump.omnipod.common.ui.wizard.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.labelOfInsulin
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.pump.ProfileGateStepHost
import app.aaps.core.ui.compose.pump.activateProfileFromGate
import app.aaps.core.ui.compose.pump.switchToWizardInsulin
import app.aaps.core.ui.compose.siteRotation.SiteLocationStepHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * Activation type: LONG (full 5-step) or SHORT (3-step, resume after prime).
 */
enum class ActivationType {

    LONG, SHORT
}

/**
 * Action execution state for action steps (InitializePod, InsertCannula, DeactivatePod).
 */
sealed class ActionState {

    data object Idle : ActionState()
    data object Executing : ActionState()
    data class Success(val result: PumpEnactResult) : ActionState()
    data class Error(val message: String) : ActionState()
}

/**
 * Abstract shared ViewModel for Omnipod activation/deactivation wizard.
 * Used by both Eros and Dash — pump-specific logic is in abstract methods.
 *
 * The pod actions (doInitializePod, doInsertCannula, doDeactivatePod) are suspend functions of the
 * pump-specific VM. This VM runs them off the main thread and shows their result as a StateFlow.
 */
@Stable
abstract class OmnipodWizardViewModel(
    protected val logger: AAPSLogger,
    protected val pumpEnactResultProvider: () -> PumpEnactResult,
    protected val profileFunction: ProfileFunction,
    protected val profileRepository: ProfileRepository,
    private val insulinManager: InsulinManager,
    private val persistenceLayer: PersistenceLayer,
    private val rh: TextResolver,
    private val rxBus: RxBus
) : ViewModel(), SiteLocationStepHost, ProfileGateStepHost {

    // region Step navigation

    private val _currentStep = MutableStateFlow<OmnipodWizardStep?>(null)
    val currentStep: StateFlow<OmnipodWizardStep?> = _currentStep

    private val _totalSteps = MutableStateFlow(0)
    val totalSteps: StateFlow<Int> = _totalSteps

    private val _currentStepIndex = MutableStateFlow(0)
    val currentStepIndex: StateFlow<Int> = _currentStepIndex

    private val _canGoBack = MutableStateFlow(false)
    val canGoBack: StateFlow<Boolean> = _canGoBack

    private var wizardPages: List<OmnipodWizardStep> = emptyList()

    /** Set to true by concrete VMs after init (insulins loaded, site rotation entries cached). */
    protected val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready

    // endregion

    // region Action state

    private val _actionState = MutableStateFlow<ActionState>(ActionState.Idle)
    val actionState: StateFlow<ActionState> = _actionState

    private val _actionStartedAt = MutableStateFlow<Long?>(null)

    /**
     * The time (epoch ms) when the action of the current step started, or null when no action runs. The step screen
     * counts the seconds from it. It is kept here, so the count does not start again when the screen rotates.
     */
    val actionStartedAt: StateFlow<Long?> = _actionStartedAt

    // endregion

    // region Events

    private val _events = MutableSharedFlow<OmnipodWizardEvent>(extraBufferCapacity = 5)
    val events: SharedFlow<OmnipodWizardEvent> = _events

    // endregion

    // region Insulin selection

    private val _availableInsulins = MutableStateFlow<List<ICfg>>(emptyList())
    val availableInsulins: StateFlow<List<ICfg>> = _availableInsulins

    private val _selectedInsulin = MutableStateFlow<ICfg?>(null)
    val selectedInsulin: StateFlow<ICfg?> = _selectedInsulin

    private val _activeInsulinLabel = MutableStateFlow<String?>(null)
    val activeInsulinLabel: StateFlow<String?> = _activeInsulinLabel

    /** Whether insulin selection step should be shown (more than 1 insulin configured). */
    val showInsulinStep: Boolean get() = _availableInsulins.value.size > 1

    /** Whether concentration dropdown is enabled in preferences. */
    abstract val concentrationEnabled: Boolean

    fun selectInsulin(iCfg: ICfg) {
        _selectedInsulin.value = iCfg
    }

    /** Load available insulins. Called by concrete VMs during initialization. */
    protected fun loadInsulins(insulins: List<ICfg>, activeLabel: String?) {
        if (_availableInsulins.value.isNotEmpty()) return
        _availableInsulins.value = insulins
        _activeInsulinLabel.value = activeLabel
        _selectedInsulin.value = insulins.find { it.insulinLabel == activeLabel } ?: insulins.firstOrNull()
    }

    protected fun initializeWizard() {
        viewModelScope.launch {
            val insulins = insulinManager.insulins.map { it.deepClone() }
            loadInsulins(insulins, insulins.labelOfInsulin(profileFunction.getProfile()?.iCfg))
            _siteRotationEntries.value = persistenceLayer.getTherapyEventDataFromTime(
                Clock.System.now().toEpochMilliseconds() - T.days(45).msecs(),
                false
            ).filter { it.type == TE.Type.CANNULA_CHANGE || it.type == TE.Type.SENSOR_CHANGE }
            resolveProfileGate()
            _ready.value = true
        }
    }

    // endregion

    // region Site location (SiteLocationStepHost)

    private val _siteLocation = MutableStateFlow(TE.Location.NONE)
    override val siteLocation: StateFlow<TE.Location> = _siteLocation

    private val _siteArrow = MutableStateFlow(TE.Arrow.NONE)
    override val siteArrow: StateFlow<TE.Arrow> = _siteArrow

    private val _siteRotationEntries = MutableStateFlow<List<TE>>(emptyList())

    override fun updateSiteLocation(location: TE.Location) {
        _siteLocation.value = location
    }

    override fun updateSiteArrow(arrow: TE.Arrow) {
        _siteArrow.value = arrow
    }

    override fun completeSiteLocation() {
        moveToNext()
    }

    override fun skipSiteLocation() {
        _siteLocation.value = TE.Location.NONE
        _siteArrow.value = TE.Arrow.NONE
        moveToNext()
    }

    /** Whether site location step should be shown. */
    abstract val showSiteLocationStep: Boolean

    /** Get the selected site location (for persisting after activation). */
    fun getSelectedSiteLocation(): TE.Location = _siteLocation.value

    /** Get the selected site arrow (for persisting after activation). */
    fun getSelectedSiteArrow(): TE.Arrow = _siteArrow.value

    override fun siteRotationEntries(): List<TE> = _siteRotationEntries.value

    // endregion

    // region Profile gate (ProfileGateStepHost)

    private val _availableProfiles = MutableStateFlow<List<String>>(emptyList())
    override val availableProfiles: StateFlow<List<String>> = _availableProfiles

    private val _selectedProfile = MutableStateFlow<String?>(null)
    override val selectedProfile: StateFlow<String?> = _selectedProfile

    /** Resolved during init: true if no PS exists at activation time. */
    private val _needsProfileGate = MutableStateFlow(false)

    /** Source identifier for the user-entry log, set by concrete VMs (e.g. Sources.OmnipodEros). */
    protected abstract val pumpSource: Sources

    /** Fallback insulin config used when creating a PS via the gate. Concrete VMs return their first available insulin. */
    protected fun fallbackICfg(): ICfg? = insulinManager.insulins.firstOrNull()

    /** Concrete VMs call this from their init coroutine after profile data is available. */
    protected suspend fun resolveProfileGate() {
        _needsProfileGate.value = profileFunction.getRequestedProfile() == null
        if (_needsProfileGate.value) {
            val names = profileRepository.profiles.value.map { it.name }
            _availableProfiles.value = names
            if (_selectedProfile.value !in names) {
                // Default to the currently active profile (matches what the user is running).
                // getOriginalProfileName() returns the clean name without %/timeshift decoration.
                val activeName = profileFunction.getOriginalProfileName()
                _selectedProfile.value = activeName.takeIf { it in names } ?: names.firstOrNull()
            }
        }
    }

    override fun selectProfile(name: String) {
        _selectedProfile.value = name
    }

    override fun activateSelectedProfile() {
        val name = _selectedProfile.value ?: return
        val store = profileRepository.profile.value ?: return
        val iCfg = fallbackICfg() ?: return
        viewModelScope.launch {
            // A refused switch says why and keeps the gate on screen.
            if (activateProfileFromGate(profileFunction, rh, rxBus, store, name, iCfg, pumpSource, Clock.System.now().toEpochMilliseconds())) {
                _needsProfileGate.value = false
                moveToNext()
            } else logger.error(LTag.PUMP, "ProfileGate: createProfileSwitch failed for $name")
        }
    }

    override fun cancelGate() {
        _events.tryEmit(OmnipodWizardEvent.Finish)
    }

    // endregion

    // region Initialization

    fun initializeActivation(type: ActivationType) {
        wizardPages = buildList {
            if (_needsProfileGate.value) add(OmnipodWizardStep.PROFILE_GATE)
            if (type == ActivationType.LONG) {
                add(OmnipodWizardStep.START_POD_ACTIVATION)
                if (showInsulinStep) add(OmnipodWizardStep.SELECT_INSULIN)
                add(OmnipodWizardStep.INITIALIZE_POD)
            }
            if (showSiteLocationStep) add(OmnipodWizardStep.SITE_LOCATION)
            add(OmnipodWizardStep.ATTACH_POD)
            add(OmnipodWizardStep.INSERT_CANNULA)
            add(OmnipodWizardStep.POD_ACTIVATED)
        }
        _totalSteps.value = wizardPages.size
        _currentStepIndex.value = 0
        _currentStep.value = wizardPages.first()
        _canGoBack.value = false
    }

    /**
     * Also called from the error of an activation step, when the pod cannot finish its activation: the user goes on to
     * the deactivation in the same wizard, so the error of that step must not stay.
     */
    fun initializeDeactivation() {
        _actionState.value = ActionState.Idle
        wizardPages = listOf(
            OmnipodWizardStep.START_POD_DEACTIVATION,
            OmnipodWizardStep.DEACTIVATE_POD,
            OmnipodWizardStep.POD_DEACTIVATED
        )
        _totalSteps.value = wizardPages.size
        _currentStepIndex.value = 0
        _currentStep.value = wizardPages.first()
        _canGoBack.value = false
    }

    // endregion

    // region Navigation

    fun moveToNext() {
        val currentIndex = _currentStepIndex.value
        if (currentIndex < wizardPages.size - 1) {
            _actionState.value = ActionState.Idle
            _currentStepIndex.value = currentIndex + 1
            _currentStep.value = wizardPages[currentIndex + 1]
            _canGoBack.value = false
        } else {
            _events.tryEmit(OmnipodWizardEvent.Finish)
        }
    }

    /**
     * Navigate to a specific step (used for discard-pod branching in deactivation).
     * Replaces the current step without changing index, since POD_DISCARDED replaces POD_DEACTIVATED.
     */
    fun moveToStep(step: OmnipodWizardStep) {
        _actionState.value = ActionState.Idle
        _currentStep.value = step
        _canGoBack.value = false
    }

    fun finish() {
        _events.tryEmit(OmnipodWizardEvent.Finish)
    }

    // endregion

    // region Action execution

    /**
     * Execute the action for the current step. Auto-called by action step composables.
     * The action runs on the IO dispatcher; the end of the screen cancels it.
     */
    fun executeAction() {
        val step = _currentStep.value ?: return
        _actionStartedAt.value = Clock.System.now().toEpochMilliseconds()
        _actionState.value = ActionState.Executing

        viewModelScope.launch(aapsIoDispatcher) {
            _actionState.value = try {
                val result = runActionForStep(step)
                if (result.success) ActionState.Success(result) else ActionState.Error(result.comment)
            } catch (throwable: Throwable) {
                // A time limit inside the action is a failure of the action. Only the end of the screen is a cancel.
                if (throwable is CancellationException) currentCoroutineContext().ensureActive()
                logger.error(LTag.PUMP, "Error executing wizard action for step $step", throwable)
                ActionState.Error(throwable.message ?: "Unexpected error")
            }
            _actionStartedAt.value = null
        }
    }

    private suspend fun runActionForStep(step: OmnipodWizardStep): PumpEnactResult = when (step) {
        OmnipodWizardStep.INITIALIZE_POD -> doInitializePod()
        OmnipodWizardStep.INSERT_CANNULA -> doInsertCannula()
        OmnipodWizardStep.DEACTIVATE_POD -> doDeactivatePod()
        else                             -> throw IllegalStateException("Not an action step: $step")
    }

    // endregion

    // region Abstract methods — pump-specific

    /** Execute pod initialization (part 1). Runs on the IO dispatcher. */
    protected abstract suspend fun doInitializePod(): PumpEnactResult

    /** Execute cannula insertion (part 2). Runs on the IO dispatcher. */
    protected abstract suspend fun doInsertCannula(): PumpEnactResult

    /** Execute pod deactivation. Runs on the IO dispatcher. */
    protected abstract suspend fun doDeactivatePod(): PumpEnactResult

    /** Discard pod state without deactivation (force reset). */
    abstract fun discardPod()

    /** Whether the pod is currently in alarm state. */
    abstract fun isPodInAlarm(): Boolean

    /** Whether pod activation time has been exceeded. */
    abstract fun isPodActivationTimeExceeded(): Boolean

    /** Whether the pod can be deactivated (has progressed far enough in activation). */
    abstract fun isPodDeactivatable(): Boolean

    /** The title of a step. */
    abstract fun getTitleForStep(step: OmnipodWizardStep): TextRef

    /** The body text of a step. */
    abstract fun getTextForStep(step: OmnipodWizardStep): TextRef

    /**
     * Execute insulin profile switch if insulin was changed during activation. Called once the pod is
     * activated, so a refused switch cannot stop the wizard, but it says why.
     */
    fun executeInsulinProfileSwitch() {
        val selected = selectedInsulin.value ?: return
        if (selected.insulinLabel == activeInsulinLabel.value) return
        viewModelScope.launch {
            switchToWizardInsulin(profileFunction, rh, rxBus, selected, pumpSource)
        }
    }

    /** Persist site location to therapy event after successful activation. */
    fun saveSiteLocation() {
        val location = getSelectedSiteLocation().takeIf { it != TE.Location.NONE } ?: return
        val arrow = getSelectedSiteArrow().takeIf { it != TE.Arrow.NONE }
        viewModelScope.launch {
            try {
                val now = Clock.System.now().toEpochMilliseconds()
                persistenceLayer.getTherapyEventDataFromToTime(now - 60_000, now)
                    .firstOrNull { it.type == TE.Type.CANNULA_CHANGE }
                    ?.let { persistenceLayer.insertOrUpdateTherapyEvent(it.copy(location = location, arrow = arrow)) }
            } catch (exception: Exception) {
                logger.error(LTag.PUMP, "Failed to save pod site location", exception)
            }
        }
    }

    // endregion
}
