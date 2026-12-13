package app.aaps.pump.equil.compose.steps

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview(showBackground = true)
@Composable
internal fun UnpairDetachStepPreview() {
    UnpairDetachStepContent(
        isLoading = false,
        errorMessage = null,
        animation = EquilAnimation.DETACH,
        onNext = {},
        onCancel = {}
    )
}

@Preview(showBackground = true)
@Composable
internal fun UnpairDetachStepLoadingPreview() {
    UnpairDetachStepContent(
        isLoading = true,
        errorMessage = null,
        animation = EquilAnimation.DETACH,
        onNext = {},
        onCancel = {}
    )
}

@Preview(showBackground = true)
@Composable
internal fun UnpairDetachStepErrorPreview() {
    UnpairDetachStepContent(
        isLoading = false,
        errorMessage = "Communication error",
        animation = EquilAnimation.DETACH,
        onNext = {},
        onCancel = {}
    )
}
