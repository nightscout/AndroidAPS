package app.aaps.pump.dana.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.pump.dana.DanaPump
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
        PumpType.DANA_I, PumpType.DANA_I2 -> Res.drawable.ic_dana_i
        else                              -> Res.drawable.ic_dana_rs
    }

    PumpOverviewScreen(
        state = uiState,
        customContent = {
            Image(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(128.dp),
                contentScale = ContentScale.Fit
            )
        }
    )
}
