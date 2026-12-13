package app.aaps.pump.equil.compose.steps

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview(showBackground = true)
@Composable
internal fun AssembleStepPairPreview() {
    AssembleStepContent(
        isDressing = false,
        animation = EquilAnimation.ASSEMBLE,
        onNext = {},
        onCancel = {}
    )
}

@Preview(showBackground = true)
@Composable
internal fun AssembleStepDressingPreview() {
    AssembleStepContent(
        isDressing = true,
        animation = EquilAnimation.ASSEMBLE,
        onNext = {},
        onCancel = {}
    )
}
