package app.aaps.pump.omnipod.common.ui.wizard.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.core.ui.compose.pump.ProfileGateWizardStep
import app.aaps.core.ui.compose.pump.WizardScreen
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.ui.wizard.compose.steps.ActionStep
import app.aaps.pump.omnipod.common.ui.wizard.compose.steps.AttachPodStep
import app.aaps.pump.omnipod.common.ui.wizard.compose.steps.DeactivatePodStep
import app.aaps.pump.omnipod.common.ui.wizard.compose.steps.InfoStep
import app.aaps.pump.omnipod.common.ui.wizard.compose.steps.SelectInsulinStep
import app.aaps.pump.omnipod.common.ui.wizard.compose.steps.SiteLocationStep

/**
 * Top-level Compose screen for Omnipod activation/deactivation wizard.
 * Routes each [OmnipodWizardStep] to the appropriate step composable.
 *
 * Uses shared [WizardScreen] from core/ui for progress indicator,
 * animated transitions, back-press confirmation, and toolbar management.
 */
@Composable
fun OmnipodWizardScreen(
    viewModel: OmnipodWizardViewModel,
    onFinish: () -> Unit,
    setToolbarConfig: ((ToolbarConfig) -> Unit)? = null
) {
    val currentStep by viewModel.currentStep.collectAsStateWithLifecycle()
    val totalSteps by viewModel.totalSteps.collectAsStateWithLifecycle()
    val currentStepIndex by viewModel.currentStepIndex.collectAsStateWithLifecycle()
    val canGoBack by viewModel.canGoBack.collectAsStateWithLifecycle()

    KeepScreenOnEffect()

    // Collect finish events
    androidx.compose.runtime.LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is OmnipodWizardEvent.Finish -> onFinish()
            }
        }
    }

    // Resolve title for current step
    val title = currentStep?.let { stringResource(viewModel.getTitleForStep(it)) } ?: ""

    WizardScreen(
        currentStep = currentStep,
        totalSteps = totalSteps,
        currentStepIndex = currentStepIndex,
        canGoBack = canGoBack,
        onBack = onFinish,
        cancelDialogTitle = stringResource(OmnipodCommonStrings.omnipod_common_wizard_exit_confirmation_title),
        cancelDialogText = stringResource(OmnipodCommonStrings.omnipod_common_wizard_exit_confirmation_text),
        title = title,
        setToolbarConfig = setToolbarConfig
    ) { step, onCancel ->
        val text = viewModel.getTextForStep(step)

        when (step) {
            OmnipodWizardStep.PROFILE_GATE           -> ProfileGateWizardStep(viewModel)

            // Activation info steps
            OmnipodWizardStep.START_POD_ACTIVATION   -> InfoStep(
                text = text,
                isFinishStep = false,
                onNext = { viewModel.moveToNext() },
                onCancel = onCancel
            )

            OmnipodWizardStep.SELECT_INSULIN         -> SelectInsulinStep(
                viewModel = viewModel,
                onCancel = onCancel
            )

            // Activation action steps
            OmnipodWizardStep.INITIALIZE_POD         -> ActionStep(
                viewModel = viewModel,
                text = text,
                onCancel = onCancel,
                showDeactivateOnFailure = true,
                onDeactivatePod = { viewModel.initializeDeactivation() }
            )

            OmnipodWizardStep.ATTACH_POD             -> AttachPodStep(
                title = viewModel.getTitleForStep(step),
                text = text,
                onNext = { viewModel.moveToNext() },
                onCancel = onCancel
            )

            OmnipodWizardStep.SITE_LOCATION          -> SiteLocationStep(
                viewModel = viewModel
            )

            OmnipodWizardStep.INSERT_CANNULA         -> ActionStep(
                viewModel = viewModel,
                text = text,
                onCancel = onCancel,
                showDeactivateOnFailure = true,
                onDeactivatePod = { viewModel.initializeDeactivation() }
            )

            OmnipodWizardStep.POD_ACTIVATED          -> InfoStep(
                text = text,
                isFinishStep = true,
                onNext = {
                    viewModel.executeInsulinProfileSwitch()
                    viewModel.saveSiteLocation()
                    viewModel.finish()
                },
                onCancel = null
            )

            // Deactivation info steps
            OmnipodWizardStep.START_POD_DEACTIVATION -> {
                // The next step deactivates the Pod as soon as it opens and that can not be undone,
                // so Next asks first. Discard already asks; a mis-tap here is the more costly one.
                var showConfirm by remember { mutableStateOf(false) }
                if (showConfirm) {
                    OkCancelDialog(
                        title = stringResource(OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_start_pod_deactivation_title),
                        message = stringResource(OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_start_pod_deactivation_confirmation),
                        onConfirm = {
                            showConfirm = false
                            viewModel.moveToNext()
                        },
                        onDismiss = { showConfirm = false }
                    )
                }
                InfoStep(
                    text = text,
                    isFinishStep = false,
                    onNext = { showConfirm = true },
                    onCancel = onCancel
                )
            }

            // Deactivation action step
            OmnipodWizardStep.DEACTIVATE_POD         -> DeactivatePodStep(
                viewModel = viewModel,
                text = text,
                onCancel = onCancel
            )

            OmnipodWizardStep.POD_DEACTIVATED        -> InfoStep(
                text = text,
                isFinishStep = true,
                onNext = { viewModel.finish() },
                onCancel = null
            )

            OmnipodWizardStep.POD_DISCARDED          -> InfoStep(
                text = text,
                isFinishStep = true,
                onNext = { viewModel.finish() },
                onCancel = null
            )
        }
    }
}
