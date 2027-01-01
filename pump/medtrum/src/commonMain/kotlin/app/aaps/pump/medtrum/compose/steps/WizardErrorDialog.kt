package app.aaps.pump.medtrum.compose.steps

import androidx.compose.runtime.Composable
import app.aaps.core.ui.compose.dialogs.OkDialog
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.medtrum.compose.MedtrumPatchViewModel

/** Says why the wizard cannot go on and what to do. The wizard ends when the user has read it. */
@Composable
internal fun WizardErrorDialog(error: MedtrumPatchViewModel.WizardError, onDismiss: () -> Unit) =
    OkDialog(title = stringResource(error.title), message = stringResource(error.text), onDismiss = onDismiss)
