package app.aaps.plugins.dexcomg7.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.aaps.core.ui.compose.CameraCodeScanner
import app.aaps.core.ui.compose.CameraState
import app.aaps.core.ui.compose.NoCameraPicture
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVMetadataObjectTypeDataMatrixCode
import platform.AVFoundation.AVMetadataObjectTypeQRCode

internal actual fun g7ApplicatorScanner(): G7ApplicatorScanner? =
    if (AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo) != null) IosApplicatorScanner else null

/** The applicator scanner on iOS: the system reads the Data Matrix of the applicator, also when it was printed again as a QR code. */
private object IosApplicatorScanner : G7ApplicatorScanner {

    /** The Data Matrix is about 9 mm wide, too small to read from the distance at which the lens is sharp. */
    private const val ZOOM = 2.0

    @Composable
    override fun CameraView(onScanned: (String) -> Boolean, modifier: Modifier) {
        // Set once a code was taken, so the same code in the next pictures is not taken again
        val done = remember { booleanArrayOf(false) }
        CameraCodeScanner(
            types = listOf(AVMetadataObjectTypeDataMatrixCode, AVMetadataObjectTypeQRCode),
            onScanned = { text -> if (!done[0]) done[0] = onScanned(text) },
            modifier = modifier,
            zoom = ZOOM,
        ) { state ->
            NoCameraPicture(
                state = state,
                text = stringResource(
                    if (state == CameraState.Unavailable) DexcomG7Strings.dexcom_g7_applicator_scan_camera_unavailable
                    else DexcomG7Strings.dexcom_g7_applicator_scan_camera_refused
                ),
                openSettings = stringResource(DexcomG7Strings.dexcom_g7_applicator_scan_open_settings),
            )
        }
    }
}
