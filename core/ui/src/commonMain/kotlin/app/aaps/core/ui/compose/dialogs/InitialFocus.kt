package app.aaps.core.ui.compose.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester

/**
 * A [FocusRequester] for the field that has the cursor when a dialog opens.
 *
 * Call it inside the content of the dialog, at the field. On iOS that content is composed later than the code around
 * the dialog, so a focus request beside the dialog comes before the field is there, and does nothing.
 */
@Composable
internal fun rememberInitialFocusRequester(): FocusRequester {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focusRequester) { focusRequester.requestFocus() }
    return focusRequester
}
