package app.aaps.implementation.pump.ble

import androidx.compose.runtime.Composable
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.ui.compose.pump.BlePreCheckHost
import app.aaps.core.ui.compose.pump.BleReadyCheck
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/**
 * The check every Android pump wizard uses: [BlePreCheck] with its message dialogs. It also asks for the permissions,
 * so it does not need the driver's central.
 */
@ContributesBinding(AppScope::class)
class AndroidBleReadyCheck @Inject constructor(
    private val blePreCheck: BlePreCheck
) : BleReadyCheck {

    @Composable
    override fun Check(central: BleCentral, onReady: () -> Unit, onFailed: () -> Unit) {
        BlePreCheckHost(blePreCheck = blePreCheck, onReady = onReady, onFailed = onFailed)
    }
}