package app.aaps.ui.compose.overview.chips

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.aaps.core.interfaces.overview.InsulinDirection

@Preview(showBackground = true)
@Composable
internal fun InsulinNowChipMorePreview() {
    MaterialTheme { InsulinNowChip(direction = InsulinDirection.MORE, rateText = "200%", smbText = "", onClick = {}) }
}

@Preview(showBackground = true)
@Composable
internal fun InsulinNowChipSmbPreview() {
    MaterialTheme { InsulinNowChip(direction = InsulinDirection.MORE, rateText = "0%", smbText = "0.4 U", onClick = {}) }
}

@Preview(showBackground = true)
@Composable
internal fun InsulinNowChipNonePreview() {
    MaterialTheme { InsulinNowChip(direction = InsulinDirection.NONE, rateText = "100%", smbText = "", onClick = {}) }
}
