package app.aaps.core.ui.compose.pump

import androidx.compose.runtime.Composable
import app.aaps.core.interfaces.pump.ble.BleCentral

/**
 * Checks that Bluetooth can be used before a pump's pairing wizard scans. When it cannot, it tells the user why
 * (Bluetooth off, permission missing, no Bluetooth), and calls `onFailed` when the user closes that message.
 *
 * One implementation per platform serves every driver (Android: `AndroidBleReadyCheck` in `:implementation`, around
 * `BlePreCheckHost`). The driver gives its own [BleCentral], so a platform that reads the adapter state reads the one
 * the driver uses, also when the pump is emulated.
 */
interface BleReadyCheck {

    /** Shown once when the wizard starts. Calls [onReady] once if Bluetooth can be used. */
    @Composable
    fun Check(central: BleCentral, onReady: () -> Unit, onFailed: () -> Unit)
}