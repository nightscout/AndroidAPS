package app.aaps.ui.compose.overview.chips

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

@Preview(showBackground = true)
@Composable
internal fun SensitivityChipAbovePreview() {
    MaterialTheme {
        SensitivityChip(state = SensitivityUiState(ratio = 1.12, isEnabled = true, hasData = true), onClick = {})
    }
}

@Preview(showBackground = true)
@Composable
internal fun SensitivityChipBelowDisabledPreview() {
    MaterialTheme {
        SensitivityChip(state = SensitivityUiState(ratio = 0.88, isEnabled = false, hasData = true), onClick = {})
    }
}

@Preview(showBackground = true)
@Composable
internal fun SensitivityChipNormalPreview() {
    MaterialTheme {
        SensitivityChip(state = SensitivityUiState(ratio = 1.02, isEnabled = true, hasData = true), onClick = {})
    }
}
