package app.aaps.pump.equil.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.core.ui.compose.pump.PumpPicture
import app.aaps.pump.equil.resources.Res
import app.aaps.pump.equil.resources.ic_equil_128
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun EquilOverviewScreen(
    viewModel: EquilOverviewViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    PumpOverviewScreen(
        state = uiState,
        customContent = { PumpPicture(painterResource(Res.drawable.ic_equil_128)) }
    )
}
