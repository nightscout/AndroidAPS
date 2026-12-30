package app.aaps.pump.equil.compose.steps

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview(showBackground = true)
@Composable
internal fun PurgeAirStepPreview() {
    PurgeAirStepContent(
        isLoading = false,
        errorMessage = null,
        onPurgeAir = {},
        onNext = {},
        onCancel = {}
    )
}

@Preview(showBackground = true)
@Composable
internal fun PurgeAirStepLoadingPreview() {
    PurgeAirStepContent(
        isLoading = true,
        errorMessage = null,
        onPurgeAir = {},
        onNext = {},
        onCancel = {}
    )
}

@Preview(showBackground = true)
@Composable
internal fun PurgeAirStepErrorPreview() {
    PurgeAirStepContent(
        isLoading = false,
        errorMessage = "Communication error",
        onPurgeAir = {},
        onNext = {},
        onCancel = {}
    )
}
