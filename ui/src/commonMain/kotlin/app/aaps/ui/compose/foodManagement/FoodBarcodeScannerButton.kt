package app.aaps.ui.compose.foodManagement

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

internal sealed interface FoodBarcodeScanEvent {

    data class Scanned(val barcode: String) : FoodBarcodeScanEvent
    data object Cancelled : FoodBarcodeScanEvent
    data class Failed(val cause: Throwable) : FoodBarcodeScanEvent
}

@Composable
internal expect fun FoodBarcodeScanner(
    modifier: Modifier,
    onEvent: (FoodBarcodeScanEvent) -> Unit,
)
