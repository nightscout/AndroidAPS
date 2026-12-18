package app.aaps.pump.omnipod.eros.ui.wizard.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.AapsSchedulers
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.siteRotation.BodyType
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.queue.command.CommandDeactivatePod
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardStep
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardViewModel
import app.aaps.pump.omnipod.eros.R
import app.aaps.pump.omnipod.eros.driver.definition.ActivationProgress
import app.aaps.pump.omnipod.eros.manager.AapsErosPodStateManager
import app.aaps.pump.omnipod.eros.manager.AapsOmnipodErosManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.reactivex.rxjava3.core.Single
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.rx3.rxSingle

@Stable
// Registers itself: @ViewModelKey infers the key from the class. Deliberately unscoped, so each screen
// gets its own - the same shape the other pump view models use.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Inject
class ErosOmnipodWizardViewModel(
    private val aapsOmnipodManager: AapsOmnipodErosManager,
    private val podStateManager: AapsErosPodStateManager,
    private val commandQueue: CommandQueue,
    private val pumpSync: PumpSync,
    insulinManager: InsulinManager,
    profileFunction: ProfileFunction,
    profileRepository: ProfileRepository,
    persistenceLayer: PersistenceLayer,
    private val preferences: Preferences,
    pumpEnactResultProvider: () -> PumpEnactResult,
    logger: AAPSLogger,
    aapsSchedulers: AapsSchedulers,
    rh: ResourceHelper,
    rxBus: RxBus
) : OmnipodWizardViewModel(
    logger,
    aapsSchedulers,
    pumpEnactResultProvider,
    profileFunction,
    profileRepository,
    insulinManager,
    persistenceLayer,
    rh,
    rxBus
) {

    override val pumpSource: Sources = Sources.OmnipodEros

    init {
        initializeWizard()
    }

    override val concentrationEnabled: Boolean
        get() = preferences.get(BooleanKey.GeneralInsulinConcentration)

    override val showSiteLocationStep: Boolean
        get() = preferences.get(BooleanKey.SiteRotationManagePump)

    override fun bodyType(): BodyType =
        BodyType.fromPref(preferences.get(IntKey.SiteRotationUserProfile))


    // region Action implementations — code copied verbatim from existing VMs

    override fun doInitializePod(): Single<PumpEnactResult> =
        Single.fromCallable { aapsOmnipodManager.initializePod() }

    override fun doInsertCannula(): Single<PumpEnactResult> = rxSingle(Dispatchers.IO) {
        aapsOmnipodManager.insertCannula(pumpSync.expectedPumpState().profile)
    }

    override fun doDeactivatePod(): Single<PumpEnactResult> = rxSingle {
        commandQueue.customCommand(CommandDeactivatePod())
    }

    // endregion

    // region Pod state queries

    override fun discardPod() {
        aapsOmnipodManager.discardPodState()
    }

    override fun isPodInAlarm(): Boolean = podStateManager.isPodFaulted

    override fun isPodActivationTimeExceeded(): Boolean = podStateManager.isPodActivationTimeExceeded

    override fun isPodDeactivatable(): Boolean =
        podStateManager.activationProgress.isAtLeast(ActivationProgress.PAIRING_COMPLETED)

    // endregion

    // region String resources per step

    override fun getTitleForStep(step: OmnipodWizardStep): TextRef = when (step) {
        OmnipodWizardStep.PROFILE_GATE           -> CoreUiStrings.pump_wizard_profile_gate_title
        OmnipodWizardStep.START_POD_ACTIVATION   -> OmnipodCommonStrings.omnipod_common_pod_activation_wizard_start_pod_activation_title
        OmnipodWizardStep.SELECT_INSULIN         -> CoreUiStrings.select_insulin
        OmnipodWizardStep.INITIALIZE_POD         -> OmnipodCommonStrings.omnipod_common_pod_activation_wizard_initialize_pod_title
        OmnipodWizardStep.SITE_LOCATION          -> CoreUiStrings.site_location
        OmnipodWizardStep.ATTACH_POD             -> OmnipodCommonStrings.omnipod_common_pod_activation_wizard_attach_pod_title
        OmnipodWizardStep.INSERT_CANNULA         -> OmnipodCommonStrings.omnipod_common_pod_activation_wizard_insert_cannula_title
        OmnipodWizardStep.POD_ACTIVATED          -> OmnipodCommonStrings.omnipod_common_pod_activation_wizard_pod_activated_title
        OmnipodWizardStep.START_POD_DEACTIVATION -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_start_pod_deactivation_title
        OmnipodWizardStep.DEACTIVATE_POD         -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_deactivating_pod_title
        OmnipodWizardStep.POD_DEACTIVATED        -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_pod_deactivated_title
        OmnipodWizardStep.POD_DISCARDED          -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_pod_discarded_title
    }

    override fun getTextForStep(step: OmnipodWizardStep): TextRef = when (step) {
        // PROFILE_GATE has its own composable that doesn't show it — returned value is unused.
        OmnipodWizardStep.PROFILE_GATE           -> TextRef.Literal("")
        OmnipodWizardStep.START_POD_ACTIVATION   -> TextRef.AndroidRes(R.string.omnipod_eros_pod_activation_wizard_start_pod_activation_text)
        OmnipodWizardStep.SELECT_INSULIN         -> CoreUiStrings.select_insulin_description
        OmnipodWizardStep.INITIALIZE_POD         -> TextRef.AndroidRes(R.string.omnipod_eros_pod_activation_wizard_initialize_pod_text)
        OmnipodWizardStep.SITE_LOCATION          -> CoreUiStrings.select_site_location
        OmnipodWizardStep.ATTACH_POD             -> OmnipodCommonStrings.omnipod_common_pod_activation_wizard_attach_pod_text
        OmnipodWizardStep.INSERT_CANNULA         -> OmnipodCommonStrings.omnipod_common_pod_activation_wizard_insert_cannula_text
        OmnipodWizardStep.POD_ACTIVATED          -> OmnipodCommonStrings.omnipod_common_pod_activation_wizard_pod_activated_text
        OmnipodWizardStep.START_POD_DEACTIVATION -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_start_pod_deactivation_text
        OmnipodWizardStep.DEACTIVATE_POD         -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_deactivating_pod_text
        OmnipodWizardStep.POD_DEACTIVATED        -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_pod_deactivated_text
        OmnipodWizardStep.POD_DISCARDED          -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_pod_discarded_text
    }

    // endregion
}
