package app.aaps.pump.dana.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.core.ui.compose.pump.PumpPicture
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.DanaPumpModel
import app.aaps.pump.dana.resources.Res
import app.aaps.pump.dana.resources.ic_dana_i
import app.aaps.pump.dana.resources.ic_dana_rs
import org.jetbrains.compose.resources.painterResource

@Composable
fun DanaOverviewScreen(
    viewModel: DanaOverviewViewModel,
    danaPump: DanaPump
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val iconRes = when (danaPump.pumpType()) {
        DanaPumpModel.DANA_I, DanaPumpModel.DANA_I2 -> Res.drawable.ic_dana_i
        else                                        -> Res.drawable.ic_dana_rs
    }

    PumpOverviewScreen(
        state = uiState,
        customContent = { PumpPicture(painterResource(iconRes)) }
    )
}
