package app.aaps.pump.medtrum.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.pump.ProfileGateWizardStep
import app.aaps.core.ui.compose.pump.WizardScreen
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.code.PatchStep
import app.aaps.pump.medtrum.compose.steps.ActivateStep
import app.aaps.pump.medtrum.compose.steps.AttachStep
import app.aaps.pump.medtrum.compose.steps.BleScanStepWrapper
import app.aaps.pump.medtrum.compose.steps.CompleteStep
import app.aaps.pump.medtrum.compose.steps.ConfirmDeactivateStep
import app.aaps.pump.medtrum.compose.steps.DeactivateCompleteStep
import app.aaps.pump.medtrum.compose.steps.DeactivatingStep
import app.aaps.pump.medtrum.compose.steps.PrepareStep
import app.aaps.pump.medtrum.compose.steps.PrimeStep
import app.aaps.pump.medtrum.compose.steps.RetryActivationStep
import app.aaps.pump.medtrum.compose.steps.SelectInsulinStep
import app.aaps.pump.medtrum.compose.steps.SiteLocationStep

@Composable
fun MedtrumPatchScreen(
    viewModel: MedtrumPatchViewModel,
    setToolbarConfig: ((ToolbarConfig) -> Unit)? = null
) {
    val patchStep by viewModel.patchStep.collectAsStateWithLifecycle()
    val totalSteps by viewModel.totalSteps.collectAsStateWithLifecycle()
    val currentStepIndex by viewModel.currentStepIndex.collectAsStateWithLifecycle()
    val canGoBack by viewModel.canGoBack.collectAsStateWithLifecycle()

    val title by viewModel.title.collectAsStateWithLifecycle()
    val leaveQuestion = patchStep?.let { leaveQuestionFor(it) } ?: LeaveQuestion.ACTIVATION
    val deactivation = leaveQuestion == LeaveQuestion.DEACTIVATION

    WizardScreen(
        currentStep = patchStep,
        totalSteps = totalSteps,
        currentStepIndex = currentStepIndex,
        canGoBack = canGoBack,
        onBack = { viewModel.handleBack() },
        cancelDialogTitle = stringResource(if (deactivation) MedtrumStrings.step_deactivate else MedtrumStrings.change_patch_label),
        cancelDialogText = stringResource(if (deactivation) MedtrumStrings.cancel_deactivation_sure else MedtrumStrings.cancel_sure),
        askBeforeLeaving = leaveQuestion != LeaveQuestion.NONE,
        title = stringResource(title),
        setToolbarConfig = setToolbarConfig,
        stepContent = { step, onCancel ->
            when (step) {
                PatchStep.BLE_SCAN                 -> BleScanStepWrapper(viewModel, onCancel)

                PatchStep.PROFILE_GATE             -> ProfileGateWizardStep(viewModel)

                PatchStep.PREPARE_PATCH,
                PatchStep.PREPARE_PATCH_CONNECT    -> PrepareStep(viewModel, onCancel)

                PatchStep.SELECT_INSULIN           -> SelectInsulinStep(viewModel, onCancel)

                PatchStep.PRIME,
                PatchStep.PRIMING,
                PatchStep.PRIME_COMPLETE           -> PrimeStep(viewModel, onCancel)

                PatchStep.ATTACH_PATCH             -> AttachStep(viewModel, onCancel)

                PatchStep.ACTIVATE,
                PatchStep.ACTIVATE_COMPLETE        -> ActivateStep(viewModel, onCancel)

                PatchStep.SITE_LOCATION            -> SiteLocationStep(viewModel, onCancel)

                PatchStep.COMPLETE,
                PatchStep.CANCEL                   -> CompleteStep(viewModel)

                PatchStep.START_DEACTIVATION       -> ConfirmDeactivateStep(viewModel, onCancel)

                PatchStep.DEACTIVATE,
                PatchStep.FORCE_DEACTIVATION       -> DeactivatingStep(viewModel, onCancel)

                PatchStep.DEACTIVATION_COMPLETE    -> DeactivateCompleteStep(viewModel)

                PatchStep.RETRY_ACTIVATION,
                PatchStep.RETRY_ACTIVATION_CONNECT -> RetryActivationStep(viewModel, onCancel)
            }
        }
    )
}
