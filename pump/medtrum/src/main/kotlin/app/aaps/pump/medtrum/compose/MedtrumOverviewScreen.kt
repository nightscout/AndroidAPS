package app.aaps.pump.medtrum.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.pump.medtrum.R
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.core.ui.compose.pump.PumpPicture

@Composable
fun MedtrumOverviewScreen(
    viewModel: MedtrumOverviewViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    PumpOverviewScreen(
        state = uiState,
        customContent = { PumpPicture(painterResource(R.drawable.ic_medtrum_128)) }
    )
}
