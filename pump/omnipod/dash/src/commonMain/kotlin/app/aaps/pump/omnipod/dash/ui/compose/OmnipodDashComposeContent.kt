package app.aaps.pump.omnipod.dash.ui.compose

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.PendingPatchChange
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.ui.compose.OmnipodComposeHost
import app.aaps.pump.omnipod.common.ui.compose.OmnipodPodHistoryScreen
import app.aaps.pump.omnipod.dash.OmnipodDashPumpModel
import app.aaps.pump.omnipod.dash.ui.wizard.compose.DashOmnipodWizardViewModel

class OmnipodDashComposeContent(
    private val pluginName: String,
    private val protectionCheck: ProtectionCheck,
    private val bleReadyCheck: BleReadyCheck,
    private val central: BleCentral,
    private val pendingPatchChange: PendingPatchChange
) : ComposablePluginContent {

    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?
    ) {
        val overviewViewModel: DashOverviewViewModel = metroViewModel()
        OmnipodComposeHost(
            pluginName = pluginName,
            bleReadyCheck = bleReadyCheck,
            central = central,
            protectionCheck = protectionCheck,
            pendingPatchChange = pendingPatchChange,
            patchChangeEvent = overviewViewModel::patchChangeEvent,
            setToolbarConfig = setToolbarConfig,
            onNavigateBack = onNavigateBack,
            onSettings = onSettings,
            overviewState = overviewViewModel.uiState,
            overviewEvents = overviewViewModel.events,
            wizardViewModel = {
                val viewModel: DashOmnipodWizardViewModel = metroViewModel()
                viewModel
            },
            onConfirmDiscardPod = overviewViewModel::confirmDiscardPod,
            historyContent = { onBack ->
                val historyViewModel: DashPodHistoryViewModel = metroViewModel()
                val records by historyViewModel.records.collectAsStateWithLifecycle()
                LaunchedEffect(historyViewModel) { historyViewModel.loadHistory() }
                val title = stringResource(OmnipodCommonStrings.omnipod_common_pod_management_button_pod_history)
                LaunchedEffect(title) {
                    setToolbarConfig(
                        ToolbarConfig(
                            title = title,
                            navigationIcon = {
                                IconButton(onClick = onBack) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiStrings.back))
                                }
                            },
                            actions = {}
                        )
                    )
                }
                OmnipodPodHistoryScreen(
                    records = records,
                    rh = historyViewModel.rh,
                    profileUtil = historyViewModel.profileUtil,
                    pumpType = OmnipodDashPumpModel
                )
            }
        )
    }
}
