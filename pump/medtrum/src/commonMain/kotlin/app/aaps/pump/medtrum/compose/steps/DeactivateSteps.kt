package app.aaps.pump.medtrum.compose.steps

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.banner.ErrorBanner
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.code.PatchStep
import app.aaps.pump.medtrum.compose.MedtrumPatchViewModel

@Composable
fun ConfirmDeactivateStep(
    viewModel: MedtrumPatchViewModel,
    onCancel: () -> Unit
) {
    var showConfirmDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.updateSetupStep(MedtrumPatchViewModel.SetupStep.START_DEACTIVATION)
    }

    ConfirmDeactivateStepContent(
        showConfirmDialog = showConfirmDialog,
        onShowDialog = { showConfirmDialog = true },
        onConfirm = {
            showConfirmDialog = false
            viewModel.moveStep(PatchStep.DEACTIVATE)
        },
        onDismissDialog = { showConfirmDialog = false },
        onCancel = onCancel
    )
}

@Composable
private fun ConfirmDeactivateStepContent(
    showConfirmDialog: Boolean,
    onShowDialog: () -> Unit,
    onConfirm: () -> Unit,
    onDismissDialog: () -> Unit,
    onCancel: () -> Unit
) {
    if (showConfirmDialog) {
        OkCancelDialog(
            title = stringResource(MedtrumStrings.step_deactivate),
            message = stringResource(MedtrumStrings.medtrum_deactivate_pump_confirm),
            onConfirm = onConfirm,
            onDismiss = onDismissDialog
        )
    }

    ConfirmDeactivateContent(
        onNext = onShowDialog,
        onCancel = onCancel
    )
}

/**
 * @see PreviewConfirmDeactivate
 */
@Composable
internal fun ConfirmDeactivateContent(
    onNext: () -> Unit,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(CoreUiStrings.next),
            onClick = onNext
        ),
        secondaryButton = WizardButton(
            text = stringResource(CoreUiStrings.cancel),
            onClick = onCancel
        )
    ) {
        Text(
            text = stringResource(MedtrumStrings.deactivate_sure),
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(MedtrumStrings.press_next_or_cancel).stripHtml(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun DeactivatingStep(
    viewModel: MedtrumPatchViewModel,
    onCancel: () -> Unit
) {
    val setupStep by viewModel.setupStep.collectAsStateWithLifecycle()
    val isError = setupStep == MedtrumPatchViewModel.SetupStep.ERROR

    var error by remember { mutableStateOf<MedtrumPatchViewModel.WizardError?>(null) }

    LaunchedEffect(Unit) {
        viewModel.deactivatePatch()
    }

    LaunchedEffect(setupStep) {
        when (setupStep) {
            MedtrumPatchViewModel.SetupStep.INITIAL,
            MedtrumPatchViewModel.SetupStep.START_DEACTIVATION -> Unit

            MedtrumPatchViewModel.SetupStep.STOPPED            -> viewModel.moveStep(PatchStep.DEACTIVATION_COMPLETE)
            MedtrumPatchViewModel.SetupStep.ERROR              -> Unit // Handled by inline UI

            else                                               -> error = viewModel.errorFor(setupStep)
        }
    }

    DeactivatingContent(
        isError = isError,
        onDiscard = { viewModel.moveStep(PatchStep.FORCE_DEACTIVATION) },
        onCancel = onCancel
    )

    error?.let {
        WizardErrorDialog(it) {
            error = null
            viewModel.moveStep(PatchStep.CANCEL)
        }
    }
}

/**
 * @see PreviewDeactivating
 * @see PreviewDeactivatingError
 */
@Composable
internal fun DeactivatingContent(
    isError: Boolean,
    onDiscard: () -> Unit,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = if (isError) WizardButton(
            text = stringResource(CoreUiStrings.discard_device),
            onClick = onDiscard
        ) else null,
        secondaryButton = if (isError) WizardButton(
            text = stringResource(CoreUiStrings.cancel),
            onClick = onCancel
        ) else null
    ) {
        if (isError) {
            ErrorBanner(message = stringResource(MedtrumStrings.deactivating_error).stripHtml())
        } else {
            Text(
                text = stringResource(MedtrumStrings.deactivating_pump),
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(Modifier.height(48.dp))
            CircularProgressIndicator(
                modifier = Modifier
                    .size(64.dp)
                    .align(Alignment.CenterHorizontally)
            )
        }
    }
}

@Composable
fun DeactivateCompleteStep(
    viewModel: MedtrumPatchViewModel
) {
    DeactivateCompleteContent(
        onNewPatch = { viewModel.moveStep(PatchStep.PREPARE_PATCH) },
        onDone = { viewModel.moveStep(PatchStep.COMPLETE) }
    )
}

/**
 * @see PreviewDeactivateComplete
 */
@Composable
internal fun DeactivateCompleteContent(
    onNewPatch: () -> Unit,
    onDone: () -> Unit
) {
    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(CoreUiStrings.next),
            onClick = onNewPatch
        ),
        secondaryButton = WizardButton(
            text = stringResource(CoreUiStrings.ok),
            onClick = onDone
        )
    ) {
        Text(
            text = stringResource(MedtrumStrings.retract_needle),
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(MedtrumStrings.remove_base_discard_patch),
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(MedtrumStrings.press_next_or_OK).stripHtml(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
