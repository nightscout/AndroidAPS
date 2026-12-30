package app.aaps.pump.omnipod.omnipod5.ui.wizard.compose
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.isFault
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardStep
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardViewModel

import androidx.compose.runtime.Stable
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.siteRotation.BodyType
import app.aaps.pump.omnipod.omnipod5.O5PumpPlugin
import app.aaps.pump.omnipod.omnipod5.Omnipod5LogSource
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.common.queue.command.CommandDeactivatePod
import app.aaps.pump.omnipod.common.queue.command.CommandInitializePod
import app.aaps.pump.omnipod.common.queue.command.CommandInsertCannula
import androidx.lifecycle.ViewModel
import app.aaps.core.interfaces.rx.bus.RxBus
import dev.zacsweers.metro.Inject

/**
 * The pod wizard of Omnipod 5: activation (pairing, priming, cannula) and deactivation.
 *
 * The wizard does not talk to the pod. Each step that does is one command of the queue, and [O5PumpPlugin] runs it.
 * A step that failed can be run again from the retry button: the driver does not send the commands the pod already
 * took.
 */
@Stable
@Inject
class O5OmnipodWizardViewModel(
    private val o5PumpPlugin: O5PumpPlugin,
    private val podStateManager: O5PodStateManager,
    private val preferences: Preferences,
    rh: TextResolver,
    private val commandQueue: CommandQueue,
    insulinManager: InsulinManager,
    persistenceLayer: PersistenceLayer,
    profileFunction: ProfileFunction,
    profileRepository: ProfileRepository,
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

    public override val pumpSource: LogSource = Omnipod5LogSource

    init {
        initializeWizard()
    }

    override val concentrationEnabled: Boolean
        get() = preferences.get(BooleanKey.GeneralInsulinConcentration)

    override val showSiteLocationStep: Boolean
        get() = preferences.get(BooleanKey.SiteRotationManagePump)

    override fun bodyType(): BodyType =
        BodyType.fromPref(preferences.get(IntKey.SiteRotationUserProfile))


    // Each action is a command of the queue: the driver talks to the pod, not this screen.

    override suspend fun doInitializePod(): PumpEnactResult =
        commandQueue.customCommand(CommandInitializePod())

    override suspend fun doInsertCannula(): PumpEnactResult =
        commandQueue.customCommand(CommandInsertCannula())

    override suspend fun doDeactivatePod(): PumpEnactResult =
        commandQueue.customCommand(CommandDeactivatePod())



    override fun discardPod() {
        o5PumpPlugin.removeDiscardedPod()
    }

    // The pod does not send its fault code by itself, so it can report ALARM before the code is read.
    override fun isPodInAlarm(): Boolean = podStateManager.alarmType.isFault() || podStateManager.podStatus == PodStatus.ALARM

    override fun isPodActivationTimeExceeded(): Boolean = podStateManager.isPodActivationTimeExceeded

    override fun isPodDeactivatable(): Boolean =
        podStateManager.ltk != null && podStateManager.controllerId != null && podStateManager.podId != null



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
        OmnipodWizardStep.PROFILE_GATE           -> TextRef.Literal("")
        OmnipodWizardStep.START_POD_ACTIVATION   -> Omnipod5Strings.omnipod_5_pod_activation_wizard_start_pod_activation_text
        OmnipodWizardStep.SELECT_INSULIN         -> CoreUiStrings.select_insulin_description
        OmnipodWizardStep.INITIALIZE_POD         -> Omnipod5Strings.omnipod_5_pod_activation_wizard_initialize_pod_text
        OmnipodWizardStep.SITE_LOCATION          -> CoreUiStrings.select_site_location
        OmnipodWizardStep.ATTACH_POD             -> OmnipodCommonStrings.omnipod_common_pod_activation_wizard_attach_pod_text
        OmnipodWizardStep.INSERT_CANNULA         -> OmnipodCommonStrings.omnipod_common_pod_activation_wizard_insert_cannula_text
        OmnipodWizardStep.POD_ACTIVATED          -> OmnipodCommonStrings.omnipod_common_pod_activation_wizard_pod_activated_text
        OmnipodWizardStep.START_POD_DEACTIVATION -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_start_pod_deactivation_text
        OmnipodWizardStep.DEACTIVATE_POD         -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_deactivating_pod_text
        OmnipodWizardStep.POD_DEACTIVATED        -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_pod_deactivated_text
        OmnipodWizardStep.POD_DISCARDED          -> OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_pod_discarded_text
    }

}
