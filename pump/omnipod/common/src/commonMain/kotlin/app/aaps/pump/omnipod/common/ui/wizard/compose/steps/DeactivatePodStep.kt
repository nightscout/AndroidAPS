package app.aaps.pump.omnipod.common.ui.wizard.compose.steps

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.banner.ErrorBanner
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.ui.wizard.compose.ActionState
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardStep
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardViewModel
import kotlinx.coroutines.delay
import kotlin.time.Clock

/**
 * DeactivatePod action step with discard-pod branching on failure.
 *
 * On success: navigates to PodDeactivated step.
 * On failure: shows error + "Discard Pod" button (with confirmation dialog).
 * Discard calls discardPod() then navigates to PodDiscarded step.
 */
@Composable
fun DeactivatePodStep(
    viewModel: OmnipodWizardViewModel,
    text: TextRef,
    onCancel: () -> Unit
) {
    val actionState by viewModel.actionState.collectAsStateWithLifecycle()
    val actionStartedAt by viewModel.actionStartedAt.collectAsStateWithLifecycle()
    var showDiscardDialog by remember { mutableStateOf(false) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }

    // Counts the seconds of the deactivation, so the user sees that AAPS still tries to reach the pod
    LaunchedEffect(actionState, actionStartedAt) {
        val startedAt = actionStartedAt
        if (actionState !is ActionState.Executing || startedAt == null) return@LaunchedEffect
        while (true) {
            elapsedSeconds = ((Clock.System.now().toEpochMilliseconds() - startedAt) / 1000).toInt()
            delay(1000)
        }
    }

    // Auto-execute on first composition
    LaunchedEffect(Unit) {
        if (actionState is ActionState.Idle) {
            viewModel.executeAction()
        }
    }

    if (showDiscardDialog) {
        OkCancelDialog(
            title = stringResource(OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_discard_pod),
            message = stringResource(OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_discard_pod_confirmation),
            onConfirm = {
                showDiscardDialog = false
                viewModel.discardPod()
                viewModel.moveToStep(OmnipodWizardStep.POD_DISCARDED)
            },
            onDismiss = { showDiscardDialog = false }
        )
    }

    DeactivatePodStepContent(
        actionState = actionState,
        text = stringResource(text),
        elapsedSeconds = elapsedSeconds,
        onNext = { viewModel.moveToNext() },
        onDiscard = { showDiscardDialog = true },
        onCancel = onCancel
    )
}

/**
 * A normal deactivation takes a few seconds. After this time the step tells the user that the pod does not answer yet.
 * How long AAPS then keeps trying depends on the pod (from about 30 s to some minutes), so the text gives no time.
 */
internal const val NO_ANSWER_HINT_SECONDS = 20

/**
 * @param elapsedSeconds the seconds since the deactivation started. Used only while it runs.
 * @see PreviewDeactivating
 * @see PreviewDeactivatingNoAnswer
 * @see PreviewDeactivateSuccess
 * @see PreviewDeactivateError
 */
@Composable
internal fun DeactivatePodStepContent(
    actionState: ActionState,
    text: String,
    elapsedSeconds: Int,
    onNext: () -> Unit,
    onDiscard: () -> Unit,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = when (actionState) {
            is ActionState.Idle,
            is ActionState.Executing -> null

            is ActionState.Success   -> WizardButton(
                text = stringResource(CoreUiStrings.next),
                onClick = onNext
            )

            is ActionState.Error     -> WizardButton(
                text = stringResource(OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_discard_pod),
                onClick = onDiscard
            )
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
                Text(text = text, style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(48.dp))
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(64.dp)
                        .align(Alignment.CenterHorizontally)
                )
                Spacer(modifier = Modifier.height(AapsSpacing.extraLarge))
                Text(
                    text = stringResource(InterfacesStrings.connecting_for, elapsedSeconds),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                if (elapsedSeconds >= NO_ANSWER_HINT_SECONDS) {
                    Spacer(modifier = Modifier.height(AapsSpacing.extraLarge))
                    Text(
                        text = stringResource(OmnipodCommonStrings.omnipod_common_pod_deactivation_wizard_no_answer),
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }

            is ActionState.Success   -> {
                Text(text = text, style = MaterialTheme.typography.bodyLarge)
            }

            is ActionState.Error     -> {
                ErrorBanner(message = actionState.message)
            }
        }
    }
}
