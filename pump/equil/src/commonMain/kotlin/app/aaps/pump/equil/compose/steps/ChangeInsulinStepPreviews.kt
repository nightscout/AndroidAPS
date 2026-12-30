package app.aaps.pump.equil.compose.steps

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview(showBackground = true)
@Composable
internal fun ChangeInsulinStepPreview() {
    ChangeInsulinStepContent(
        isLoading = false,
        errorMessage = null,
        newInfusionSet = null,
        animation = EquilAnimation.DETACH,
        onNewInfusionSet = {},
        onNext = {},
        onCancel = {}
    )
}

@Preview(showBackground = true)
@Composable
internal fun ChangeInsulinStepSameInfusionSetPreview() {
    ChangeInsulinStepContent(
        isLoading = false,
        errorMessage = null,
        newInfusionSet = false,
        animation = EquilAnimation.DETACH,
        onNewInfusionSet = {},
        onNext = {},
        onCancel = {}
    )
}

@Preview(showBackground = true)
@Composable
internal fun ChangeInsulinStepLoadingPreview() {
    ChangeInsulinStepContent(
        isLoading = true,
        errorMessage = null,
        newInfusionSet = true,
        animation = EquilAnimation.DETACH,
        onNewInfusionSet = {},
        onNext = {},
        onCancel = {}
    )
}
