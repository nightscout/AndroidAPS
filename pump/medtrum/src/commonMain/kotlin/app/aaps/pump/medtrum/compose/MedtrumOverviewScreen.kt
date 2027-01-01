package app.aaps.pump.medtrum.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.core.ui.compose.pump.PumpPicture
import app.aaps.pump.medtrum.resources.Res
import app.aaps.pump.medtrum.resources.ic_medtrum_128
import org.jetbrains.compose.resources.painterResource

@Composable
fun MedtrumOverviewScreen(
    viewModel: MedtrumOverviewViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    PumpOverviewScreen(
        state = uiState,
        customContent = { PumpPicture(painterResource(Res.drawable.ic_medtrum_128)) }
    )
}
