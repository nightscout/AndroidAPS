package app.aaps.plugins.sync.nsclientV3.clientcontrol.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.aaps.core.ui.compose.CameraCodeScanner
import app.aaps.core.ui.compose.CameraState
import app.aaps.core.ui.compose.NoCameraPicture
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.sync.SyncStrings
import platform.AVFoundation.AVMetadataObjectTypeQRCode

@Composable
internal actual fun QrScanner(onScanned: (String) -> Unit, modifier: Modifier) =
    CameraCodeScanner(types = listOf(AVMetadataObjectTypeQRCode), onScanned = onScanned, modifier = modifier) { state ->
        NoCameraPicture(
            state = state,
            text = stringResource(
                when (state) {
                    CameraState.Denied  -> SyncStrings.client_setup_scan_camera_denied
                    CameraState.Blocked -> SyncStrings.client_setup_scan_camera_blocked
                    else                -> SyncStrings.client_setup_scan_camera_unavailable
                }
            ),
            openSettings = stringResource(SyncStrings.client_setup_scan_open_settings),
        )
    }
