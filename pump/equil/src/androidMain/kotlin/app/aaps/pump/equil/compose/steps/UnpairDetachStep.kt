package app.aaps.pump.equil.compose.steps

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.banner.ErrorBanner
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.equil.EquilStrings
import app.aaps.pump.equil.R
import app.aaps.pump.equil.compose.EquilUiConstants
import app.aaps.pump.equil.compose.EquilWizardViewModel
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage

@Composable
internal fun UnpairDetachStep(
    viewModel: EquilWizardViewModel,
    onCancel: () -> Unit
) {
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()

    UnpairDetachStepContent(
        isLoading = isLoading,
        errorMessage = errorMessage,
        imageRes = R.drawable.equil_animation_wizard_detach,
        onNext = { viewModel.startUnpairDetach() },
        onCancel = onCancel
    )
}

/**
 * @see UnpairDetachStepPreview
 * @see UnpairDetachStepLoadingPreview
 * @see UnpairDetachStepErrorPreview
 */
@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun UnpairDetachStepContent(
    isLoading: Boolean,
    errorMessage: String?,
    @DrawableRes imageRes: Int,
    onNext: () -> Unit,
    onCancel: () -> Unit
) {
    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(CoreUiStrings.next),
            onClick = onNext,
            loading = isLoading
        ),
        secondaryButton = WizardButton(
            text = stringResource(CoreUiStrings.cancel),
            onClick = onCancel
        )
    ) {
        Text(
            text = stringResource(EquilStrings.equil_change_content),
            style = MaterialTheme.typography.bodyLarge
        )
        GlideImage(
            model = imageRes,
            contentDescription = null,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = EquilUiConstants.GIF_MAX_HEIGHT),
            alignment = Alignment.Center,
            contentScale = ContentScale.Fit
        )
        Text(
            text = stringResource(EquilStrings.equil_hint_dressing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
        if (errorMessage != null) {
            ErrorBanner(message = errorMessage)
        }
    }
}
