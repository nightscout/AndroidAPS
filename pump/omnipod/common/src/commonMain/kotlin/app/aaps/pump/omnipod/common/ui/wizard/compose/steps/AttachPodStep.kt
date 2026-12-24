package app.aaps.pump.omnipod.common.ui.wizard.compose.steps

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.omnipod.common.OmnipodCommonStrings

/**
 * AttachPod info step with a confirmation dialog before proceeding to cannula insertion.
 * Matches the existing behavior in AttachPodFragment.
 *
 * @param title Title (also used as dialog title)
 * @param text Body text
 * @param onNext Called when user confirms to proceed
 * @param onCancel Called when Cancel is pressed
 */
@Composable
fun AttachPodStep(
    title: TextRef,
    text: TextRef,
    onNext: () -> Unit,
    onCancel: () -> Unit
) {
    var showConfirmDialog by remember { mutableStateOf(false) }

    if (showConfirmDialog) {
        OkCancelDialog(
            title = stringResource(title),
            message = stringResource(OmnipodCommonStrings.omnipod_common_pod_activation_wizard_attach_pod_confirm_insert_cannula_text),
            onConfirm = {
                showConfirmDialog = false
                onNext()
            },
            onDismiss = { showConfirmDialog = false }
        )
    }

    AttachPodStepContent(
        text = stringResource(text),
        onNext = { showConfirmDialog = true },
        onCancel = onCancel
    )
}

/**
 * @see PreviewAttachPod
 */
@Composable
internal fun AttachPodStepContent(
    text: String,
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
            text = text,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}
