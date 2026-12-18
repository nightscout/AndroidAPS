package app.aaps.ui.compose.scenes.wizard

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.aaps.core.data.model.GlucoseUnit

@Preview(showBackground = true, showSystemUi = true)
@Composable
internal fun TempTargetStepPreview() {
    MaterialTheme {
        TempTargetStep(
            state = previewState,
            onToggle = {},
            units = GlucoseUnit.MGDL,
            toUnits = { it },
            onTargetChange = {},
            ttPresets = previewPresets,
            formatBg = { it.toInt().toString() },
            onCopyPreset = {},
            onBack = {}, onNext = {}
        )
    }
}
