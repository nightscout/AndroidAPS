package app.aaps.implementation.pump.ble

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.dialogs.OkDialog
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.core.ui.compose.stringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/**
 * The iOS Bluetooth check before a pump's pairing wizard scans, for every driver.
 *
 * Android asks `BlePreCheck`, which also covers runtime permissions. iOS has no permission to check up front -
 * CoreBluetooth asks the user the first time the app uses the radio, and reports the refusal afterwards as
 * `UNAUTHORIZED` - so the adapter state carries every case on its own and maps one to one onto the messages Android
 * already shows (see [bleReadyView]). No new strings were needed, and the reused ones are already translated.
 *
 * It reads the central the driver gives, not the phone's, so that an emulated pump, whose central reports itself as
 * on, is not blocked by a dialog about real hardware.
 *
 * `onReady` is called once. When Bluetooth goes off and on again while the check is on screen, the wizard must not
 * start its scan a second time; after the first `onReady` the check draws nothing and calls nothing, as Android's
 * one time check does.
 */
@ContributesBinding(AppScope::class)
@Inject
class IosBleReadyCheck : BleReadyCheck {

    @Composable
    override fun Check(central: BleCentral, onReady: () -> Unit, onFailed: () -> Unit) {
        val adapterState by central.adapterState.collectAsState()
        var readyCalled by remember { mutableStateOf(false) }
        when (val view = bleReadyView(adapterState, readyCalled)) {
            BleReadyView.Done       -> Unit
            BleReadyView.Ready      -> LaunchedEffect(Unit) {
                readyCalled = true
                onReady()
            }

            BleReadyView.Waiting    -> Waiting()
            is BleReadyView.Message -> Message(view.text, onFailed)
        }
    }

    @Composable
    private fun Waiting() {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.extraLarge, Alignment.CenterVertically)
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text(
                text = stringResource(CoreUiStrings.please_wait),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyLarge
            )
        }
    }

    @Composable
    private fun Message(text: TextRef, onFailed: () -> Unit) {
        OkDialog(
            title = stringResource(CoreUiStrings.message),
            message = stringResource(text),
            onDismiss = onFailed
        )
    }
}

/** What [IosBleReadyCheck] shows. */
internal sealed interface BleReadyView {

    /** `onReady` was already called. Nothing more to show or call. */
    data object Done : BleReadyView

    /** Bluetooth can be used: call `onReady`. */
    data object Ready : BleReadyView

    /** The state is not known yet: "Please wait" with a spinner. */
    data object Waiting : BleReadyView

    /** Bluetooth cannot be used: this message, and `onFailed` when the user closes it. */
    data class Message(val text: TextRef) : BleReadyView
}

/**
 * The decision of [IosBleReadyCheck], apart from Compose so that a test can check it.
 *
 * - `OFF` -> `ble_not_enabled`. The app cannot offer to switch Bluetooth on; iOS does not allow it, which is why
 *   `rememberBluetoothEnableRequest` returns null here. The user does it in Control Centre or Settings.
 * - `UNAUTHORIZED` -> `ble_permissions_missing`, whose text already says to grant it in the app settings, which is
 *   exactly where an iOS user goes.
 * - `UNSUPPORTED` -> `ble_not_supported`.
 * - `UNKNOWN` -> "Please wait" with a spinner, no dialog. CoreBluetooth reports the real state a moment after the app
 *   starts, or after the user answers the Bluetooth permission prompt, so a dialog on `UNKNOWN` would flash a false
 *   "Bluetooth is off". An empty screen would give no hint that anything is waiting either, when the state does not
 *   come (the lost delegate in `IosBleCentral` once did that).
 */
internal fun bleReadyView(state: AdapterState, readyCalled: Boolean): BleReadyView =
    if (readyCalled) BleReadyView.Done
    else when (state) {
        AdapterState.ON           -> BleReadyView.Ready
        AdapterState.OFF          -> BleReadyView.Message(CoreUiStrings.ble_not_enabled)
        AdapterState.UNAUTHORIZED -> BleReadyView.Message(CoreUiStrings.ble_permissions_missing)
        AdapterState.UNSUPPORTED  -> BleReadyView.Message(CoreUiStrings.ble_not_supported)
        AdapterState.UNKNOWN      -> BleReadyView.Waiting
    }
