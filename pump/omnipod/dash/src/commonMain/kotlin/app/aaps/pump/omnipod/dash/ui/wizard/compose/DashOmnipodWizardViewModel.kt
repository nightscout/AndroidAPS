package app.aaps.pump.omnipod.dash.ui.wizard.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.siteRotation.BodyType
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.isFault
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.queue.command.CommandDeactivatePod
import app.aaps.pump.omnipod.common.queue.command.CommandInitializePod
import app.aaps.pump.omnipod.common.queue.command.CommandInsertCannula
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardStep
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardViewModel
import app.aaps.pump.omnipod.dash.OmnipodDashLogSource
import app.aaps.pump.omnipod.dash.OmnipodDashPumpPlugin
import app.aaps.pump.omnipod.dash.OmnipodDashStrings
import dev.zacsweers.metro.Inject

@Stable
// Registered by `DashRegistration`, and deliberately unscoped so each screen gets its own.
@Inject
class DashOmnipodWizardViewModel(
    private val omnipodDashPumpPlugin: OmnipodDashPumpPlugin,
    private val podStateManager: OmnipodDashPodStateManager,
    private val preferences: Preferences,
    rh: TextResolver,
    private val commandQueue: CommandQueue,
    private val fabricPrivacy: FabricPrivacy,
    insulinManager: InsulinManager,
    profileFunction: ProfileFunction,
    profileRepository: ProfileRepository,
    persistenceLayer: PersistenceLayer,
    pumpEnactResultProvider: () -> PumpEnactResult,
    logger: AAPSLogger,
    rxBus: RxBus
) : OmnipodWizardViewModel(
    logger,
    pumpEnactResultProvider,
    profileFunction,
    profileRepository,
    insulinManager,
    persistenceLayer,
    rh,
    rxBus
) {

    override val pumpSource: LogSource = OmnipodDashLogSource

    init {
        initializeWizard()
    }

    override val concentrationEnabled: Boolean
        get() = preferences.get(BooleanKey.GeneralInsulinConcentration)

    override val showSiteLocationStep: Boolean
        get() = preferences.get(BooleanKey.SiteRotationManagePump)

    override fun bodyType(): BodyType =
        BodyType.fromPref(preferences.get(IntKey.SiteRotationUserProfile))


    // region Actions. Each one is a command of the queue: the driver talks to the pod, not this screen.

    override suspend fun doInitializePod(): PumpEnactResult =
        commandQueue.customCommand(CommandInitializePod())

    override suspend fun doInsertCannula(): PumpEnactResult =
        commandQueue.customCommand(CommandInsertCannula()).also {
            if (it.success) fabricPrivacy.logCustom("OmnipodDashPodActivated")
        }

    override suspend fun doDeactivatePod(): PumpEnactResult =
        commandQueue.customCommand(CommandDeactivatePod())

    // endregion

    // region Pod state queries

    override fun discardPod() {
        omnipodDashPumpPlugin.removePod()
    }

    // These two show "Deactivate Pod" on the error of an activation step, as for Omnipod 5. A pod in alarm, or a pod that
    // reports LUMP_OF_COAL, cannot finish its activation, and Retry only fails again.

    // A pod can report ALARM before its fault code is read.
    override fun isPodInAlarm(): Boolean = podStateManager.alarmType.isFault() || podStateManager.podStatus == PodStatus.ALARM

    override fun isPodActivationTimeExceeded(): Boolean = podStateManager.podStatus?.isActivationTimeExceeded() == true

    override fun isPodDeactivatable(): Boolean = true // TODO: not yet implemented in Dash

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
        OmnipodWizardStep.START_POD_ACTIVATION   -> OmnipodDashStrings.omnipod_dash_pod_activation_wizard_start_pod_activation_text
        OmnipodWizardStep.SELECT_INSULIN         -> CoreUiStrings.select_insulin_description
        OmnipodWizardStep.INITIALIZE_POD         -> OmnipodDashStrings.omnipod_dash_pod_activation_wizard_initialize_pod_text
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
