package app.aaps.plugins.dexcomg7.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.aaps.core.ui.compose.openAppSettings
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBManager
import platform.CoreBluetooth.CBManagerAuthorizationNotDetermined

/**
 * iOS asks once, when the app makes its first Bluetooth manager. The app is in front again when the user has answered,
 * and the screen reads the answer then.
 */
@Composable
internal actual fun rememberG7PermissionRequest(onAnswer: () -> Unit): () -> Unit {
    // Kept: iOS shows its question only while the manager that asked still exists
    val asker = remember { arrayOfNulls<CBCentralManager>(1) }
    return {
        if (CBManager.authorization == CBManagerAuthorizationNotDetermined) asker[0] = CBCentralManager(delegate = null, queue = null)
        else openAppSettings()
    }
}
