package app.aaps.ui.compose.treatmentsSheet

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.iob.InMemoryGlucoseValue
import app.aaps.core.data.model.RM
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.appInitializedFlow
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.source.activeBgSourceOrNull
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.objects.wizard.QuickWizard
import app.aaps.core.objects.wizard.QuickWizardEntry
import app.aaps.core.objects.wizard.QuickWizardMode
import app.aaps.core.ui.CoreUiStrings
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.main.QuickWizardItem
import app.aaps.ui.compose.navigation.ElementAvailability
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class TreatmentViewModel(
    private val rh: TextResolver,
    private val preferences: Preferences,
    private val activePlugin: ActivePlugin,
    private val config: Config,
    private val profileFunction: ProfileFunction,
    private val loop: Loop,
    private val iobCobCalculator: IobCobCalculator,
    private val constraintChecker: ConstraintsChecker,
    private val quickWizard: QuickWizard,
    private val rxBus: RxBus,
    private val aapsLogger: AAPSLogger,
    private val elementAvailability: ElementAvailability
) : ViewModel() {

    private val _uiState = MutableStateFlow(TreatmentUiState())
    val uiState: StateFlow<TreatmentUiState> = _uiState.asStateFlow()

    init {
        setupEventListeners()
        refreshState()
    }

    private fun setupEventListeners() {
        merge(
            preferences.observe(BooleanKey.OverviewShowCgmButton).drop(1).map {},
            preferences.observe(BooleanKey.OverviewShowCalibrationButton).drop(1).map {},
            // On a client: the master's calibration mode arrived or changed
            preferences.observe(StringNonKey.MasterCalibrationMode).drop(1).map {},
            preferences.observe(BooleanKey.OverviewShowTreatmentButton).drop(1).map {},
            preferences.observe(BooleanKey.OverviewShowInsulinButton).drop(1).map {},
            preferences.observe(BooleanKey.OverviewShowCarbsButton).drop(1).map {},
            preferences.observe(BooleanKey.OverviewShowWizardButton).drop(1).map {},
            preferences.observe(BooleanKey.GeneralSimpleMode).drop(1).map {},
            // QuickWizard entries changed (local edit or synced from the main phone).
            quickWizard.changes.drop(1).map {},
            // App init completed (or a settings import ended): the QuickWizard items are built only then.
            config.appInitializedFlow.drop(1).map {},
        ).onEach { refreshState() }.launchIn(viewModelScope)
        rxBus.toFlow(EventRefreshOverview::class)
            .onEach { refreshState() }.launchIn(viewModelScope)
    }

    fun refreshState() {
        viewModelScope.launch {
            val quickWizardItems = buildQuickWizardItems()

            // Check element availability (plugin-dependent) + user preference. CGM follows the active BG source:
            // a CGM driver's screen or the vendor app, shown with that source's own icon.
            val showCgm = elementAvailability.isAvailable(ElementType.CGM) && preferences.get(BooleanKey.OverviewShowCgmButton)
            val cgmIcon = (activePlugin.activeBgSourceOrNull() as? PluginBase)?.pluginDescription?.icon
            val showCalibration = elementAvailability.isAvailable(ElementType.CALIBRATION)
                && iobCobCalculator.ads.actualBg() != null
                && (elementAvailability.isCalibrationOverrideActive() || elementAvailability.isCalibrationByMasterSource() ||
                    preferences.get(BooleanKey.OverviewShowCalibrationButton))
            val showTreatment = preferences.get(BooleanKey.OverviewShowTreatmentButton)
            val showInsulin = preferences.get(BooleanKey.OverviewShowInsulinButton)
            val showCarbs = preferences.get(BooleanKey.OverviewShowCarbsButton)
            val showCalculator = preferences.get(BooleanKey.OverviewShowWizardButton)

            val showSettingsIcon = !preferences.simpleMode

            _uiState.update { state ->
                state.copy(
                    showCgm = showCgm,
                    showCalibration = showCalibration,
                    showTreatment = showTreatment,
                    showInsulin = showInsulin,
                    showCarbs = showCarbs,
                    showCalculator = showCalculator,
                    cgmIcon = cgmIcon,
                    quickWizardItems = quickWizardItems,
                    showSettingsIcon = showSettingsIcon
                )
            }
        }
    }

    private suspend fun buildQuickWizardItems(): List<QuickWizardItem> {
        val activeEntries = quickWizard.list().filter { it.isActive() }
        if (activeEntries.isEmpty()) return emptyList()
        // Read and calculate nothing before app init completes; setupEventListeners refreshes as soon as it
        // has. Until then activePlugin.activeAPS is null, and a profile read now keeps that null: ProfileSealed
        // takes the APS when it is built. Checking just before doCalc() was not enough, because the profile
        // was read before that check, and it reached ProfileSealed's "APS not defined" guard (crash at start).
        if (!config.appInitialized) return emptyList()

        val lastBG = iobCobCalculator.ads.lastBg()
        val profile = profileFunction.getProfile()
        val profileName = profileFunction.getProfileName()
        val pump = activePlugin.activePump
        val runningMode = loop.runningMode()

        return activeEntries.map { entry ->
            when (entry.mode()) {
                QuickWizardMode.INSULIN -> buildInsulinItem(entry, pump, runningMode)
                QuickWizardMode.CARBS   -> buildCarbsItem(entry)
                QuickWizardMode.WIZARD  -> buildWizardItem(entry, lastBG, profile, profileName, pump, runningMode)
            }
        }
    }

    private fun buildInsulinItem(entry: QuickWizardEntry, pump: Pump, runningMode: RM.Mode?): QuickWizardItem {
        val buttonText = entry.buttonText()
        val guid = entry.guid()
        val detail = rh.gs(InterfacesStrings.format_insulin_units, entry.insulin())

        val disabledReason = when {
            !pump.isInitialized()                    -> rh.gs(CoreUiStrings.pump_not_initialized_profile_not_set)
            pump.isSuspended()                       -> rh.gs(InterfacesStrings.pumpsuspended)
            runningMode == RM.Mode.DISCONNECTED_PUMP -> rh.gs(InterfacesStrings.pump_disconnected)
            else                                     -> null
        }
        if (disabledReason != null)
            return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, detail = detail, disabledReason = disabledReason)

        val insulinAfterConstraints = constraintChecker.applyBolusConstraints(ConstraintObject(entry.insulin(), aapsLogger)).value()
        if (Round.isMoreThanRounding(entry.insulin(), insulinAfterConstraints, pump.bolusStepSize(insulinAfterConstraints)))
            return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, detail = detail, disabledReason = rh.gs(UiStrings.insulin_constraint_violation))

        return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, detail = detail, isEnabled = true)
    }

    private fun buildCarbsItem(entry: QuickWizardEntry): QuickWizardItem {
        val buttonText = entry.buttonText()
        val guid = entry.guid()
        val detail = rh.gs(InterfacesStrings.format_carbs, entry.carbs())

        val carbsAfterConstraints = constraintChecker.applyCarbsConstraints(ConstraintObject(entry.carbs(), aapsLogger)).value()
        if (carbsAfterConstraints != entry.carbs())
            return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, detail = detail, disabledReason = rh.gs(UiStrings.carbs_constraint_violation))
        // The eCarbs amount is stored in the preset, so the limit may have been lowered since it was entered.
        val eCarbs = entry.eCarbsGrams()
        if (constraintChecker.applyCarbsConstraints(ConstraintObject(eCarbs, aapsLogger)).value() != eCarbs)
            return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, detail = detail, disabledReason = rh.gs(UiStrings.carbs_constraint_violation))

        return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, detail = detail, isEnabled = true)
    }

    private suspend fun buildWizardItem(
        entry: QuickWizardEntry,
        lastBG: InMemoryGlucoseValue?,
        profile: Profile?,
        profileName: String,
        pump: Pump,
        runningMode: RM.Mode?
    ): QuickWizardItem {
        val buttonText = entry.buttonText()
        val guid = entry.guid()

        val globalReason = when {
            // App init is checked in buildQuickWizardItems, before the profile is read.
            lastBG == null                           -> rh.gs(CoreUiStrings.wizard_no_actual_bg)
            profile == null                          -> rh.gs(CoreUiStrings.noprofile)
            !pump.isInitialized()                    -> rh.gs(CoreUiStrings.pump_not_initialized_profile_not_set)
            pump.isSuspended()                       -> rh.gs(InterfacesStrings.pumpsuspended)
            runningMode == RM.Mode.DISCONNECTED_PUMP -> rh.gs(InterfacesStrings.pump_disconnected)
            else                                     -> null
        }
        if (globalReason != null)
            return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, disabledReason = globalReason)

        val wizard = entry.doCalc(profile!!, profileName, lastBG!!)
        if (wizard.calculatedTotalInsulin <= 0.0)
            return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, disabledReason = rh.gs(UiStrings.wizard_no_insulin_required))

        val detail = rh.gs(
            CoreUiStrings.value_with_unit,
            rh.gs(InterfacesStrings.format_carbs, entry.carbs()),
            rh.gs(InterfacesStrings.format_insulin_units, wizard.calculatedTotalInsulin)
        )

        val carbsAfterConstraints = constraintChecker.applyCarbsConstraints(ConstraintObject(entry.carbs(), aapsLogger)).value()
        if (carbsAfterConstraints != entry.carbs())
            return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, detail = detail, disabledReason = rh.gs(UiStrings.carbs_constraint_violation))
        // The eCarbs amount is stored in the preset, so the limit may have been lowered since it was entered.
        val eCarbs = entry.eCarbsGrams()
        if (constraintChecker.applyCarbsConstraints(ConstraintObject(eCarbs, aapsLogger)).value() != eCarbs)
            return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, detail = detail, disabledReason = rh.gs(UiStrings.carbs_constraint_violation))
        if (Round.isMoreThanRounding(wizard.calculatedTotalInsulin, wizard.insulinAfterConstraints, pump.bolusStepSize(wizard.insulinAfterConstraints)))
            return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, detail = detail, disabledReason = rh.gs(UiStrings.insulin_constraint_violation))

        return QuickWizardItem(guid = guid, buttonText = buttonText, mode = entry.mode().value, detail = detail, isEnabled = true)
    }
}
