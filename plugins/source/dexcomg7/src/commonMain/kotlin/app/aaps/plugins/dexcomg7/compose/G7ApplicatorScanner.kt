package app.aaps.plugins.dexcomg7.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.driver.identity.G7Gs1ApplicatorParser

/**
 * Reads the Data Matrix on a Dexcom ONE+ / G7 applicator with the camera, and the QR code with the
 * pairing certificates.
 *
 * The dialog and the check of the text are here; the camera itself is of the platform, see [g7ApplicatorScanner].
 * A caller that passes no scanner (the screen tests) gets no scan button: the code is typed, as before.
 */
interface G7ApplicatorScanner {

    /**
     * The camera view, filling [modifier].
     *
     * @param onScanned called with every decoded text. It returns true when the text was a valid
     *   code, and the scanner then stops reading.
     */
    @Composable
    fun CameraView(onScanned: (String) -> Boolean, modifier: Modifier)
}

/** The camera of this device, or null when it has none: then the code is typed. */
internal expect fun g7ApplicatorScanner(): G7ApplicatorScanner?

/**
 * Accepts [text] as an applicator code only when the driver's parser can read it.
 *
 * Any other barcode in front of the camera (a box label, a QR code) is ignored, so the field is
 * never filled with something that is not a pairing code.
 */
internal fun acceptApplicatorScan(text: String): Boolean = G7Gs1ApplicatorParser.parse(text) != null

/**
 * The camera, a short hint and a way out, over the start wizard.
 *
 * @param hint which code to hold in front of the camera
 * @param onScanned gets every decoded text. It returns true when it took the code; any other code is
 *   ignored and the camera goes on.
 */
@Composable
internal fun G7ApplicatorScanDialog(
    scanner: G7ApplicatorScanner,
    hint: String,
    onScanned: (String) -> Boolean,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(AapsSpacing.large),
                verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
            ) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    scanner.CameraView(onScanned = onScanned, modifier = Modifier.fillMaxSize())
                }
                OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(CoreUiStrings.cancel))
                }
            }
        }
    }
}
