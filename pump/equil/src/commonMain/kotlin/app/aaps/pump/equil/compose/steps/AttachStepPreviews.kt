package app.aaps.pump.equil.compose.steps

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview(showBackground = true)
@Composable
internal fun AttachStepPreview() {
    AttachStepContent(
        isLoading = false,
        errorMessage = null,
        animation = EquilAnimation.ATTACH,
        onNext = {},
        onCancel = {}
    )
}
