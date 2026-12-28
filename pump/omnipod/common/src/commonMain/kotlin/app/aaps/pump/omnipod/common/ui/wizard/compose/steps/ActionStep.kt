package app.aaps.pump.omnipod.common.ui.wizard.compose.steps

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.banner.ErrorBanner
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.ui.wizard.compose.ActionState
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardViewModel

/**
 * Shared action step composable for InitializePod and InsertCannula steps.
 *
 * Auto-executes the action on first composition, shows progress/success/error states.
 * On activation failure, can show a "Deactivate Pod" button if the pod is in alarm state.
 *
 * @param viewModel The wizard ViewModel
 * @param text Body text (shown during execution)
 * @param onCancel Called when Cancel is pressed
 * @param showDeactivateOnFailure Whether to show deactivate button on failure (activation steps only)
 * @param onDeactivatePod Called when "Deactivate Pod" button is pressed
 */
@Composable
fun ActionStep(
    viewModel: OmnipodWizardViewModel,
    text: TextRef,
    onCancel: () -> Unit,
    showDeactivateOnFailure: Boolean = false,
    onDeactivatePod: () -> Unit = {}
) {
    val actionState by viewModel.actionState.collectAsStateWithLifecycle()

    // Auto-execute on first composition
    LaunchedEffect(Unit) {
        if (actionState is ActionState.Idle) {
            viewModel.executeAction()
        }
    }

    val showDeactivateButton = showDeactivateOnFailure
        && actionState is ActionState.Error
        && viewModel.isPodDeactivatable()
        && (viewModel.isPodInAlarm() || viewModel.isPodActivationTimeExceeded())

    ActionStepContent(
        actionState = actionState,
        text = stringResource(text),
        showDeactivateButton = showDeactivateButton,
        onNext = { viewModel.moveToNext() },
        onRetry = { viewModel.executeAction() },
        onCancel = onCancel,
        onDeactivatePod = onDeactivatePod
    )
}

/**
 * @see PreviewExecuting
 * @see PreviewSuccess
 * @see PreviewError
 * @see PreviewErrorDeactivate
 */
@Composable
internal fun ActionStepContent(
    actionState: ActionState,
    text: String,
    showDeactivateButton: Boolean = false,
    onNext: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDeactivatePod: () -> Unit = {},
    extraErrorContent: @Composable ColumnScope.() -> Unit = {}
) {
    WizardStepLayout(
        primaryButton = when (actionState) {
            is ActionState.Idle,
            is ActionState.Executing -> null

            is ActionState.Success   -> WizardButton(
                text = stringResource(CoreUiStrings.next),
                onClick = onNext
            )

            is ActionState.Error     -> if (showDeactivateButton) {
                WizardButton(
                    text = stringResource(OmnipodCommonStrings.omnipod_common_wizard_button_deactivate_pod),
                    onClick = onDeactivatePod
                )
            } else {
                WizardButton(
                    text = stringResource(CoreUiStrings.retry),
                    onClick = onRetry
                )
            }
        },
        secondaryButton = when (actionState) {
            is ActionState.Success -> null
            else                   -> WizardButton(
                text = stringResource(CoreUiStrings.cancel),
                onClick = onCancel,
                enabled = actionState !is ActionState.Executing
            )
        }
    ) {
        when (actionState) {
            is ActionState.Idle,
            is ActionState.Executing -> {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(48.dp))
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(64.dp)
                        .align(Alignment.CenterHorizontally)
                )
            }

            is ActionState.Success   -> {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge
                )
            }

            is ActionState.Error     -> {
                ErrorBanner(message = actionState.message)
                extraErrorContent()
            }
        }
    }
}
