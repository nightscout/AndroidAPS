package app.aaps.ui.compose.foodManagement

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings

@Composable
internal actual fun FoodBarcodeScanner(
    modifier: Modifier,
    onEvent: (FoodBarcodeScanEvent) -> Unit,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(UiStrings.barcode_scanner_unsupported),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center
        )
    }
}
