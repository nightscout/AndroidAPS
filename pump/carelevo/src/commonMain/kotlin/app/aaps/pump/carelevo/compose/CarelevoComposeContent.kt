package app.aaps.pump.carelevo.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.protection.ProtectionResult
import app.aaps.core.interfaces.pump.PendingPatchChange
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.LocalSnackbarHostState
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.carelevo.CarelevoStrings
import app.aaps.pump.carelevo.common.CarelevoAlarmNotifier
import app.aaps.pump.carelevo.compose.alarm.CarelevoAlarmHost
import app.aaps.pump.carelevo.compose.dialog.CarelevoActionDialog
import app.aaps.pump.carelevo.compose.patchflow.CarelevoPatchFlowScreen
import app.aaps.pump.carelevo.presentation.type.CarelevoScreenType
import app.aaps.pump.carelevo.presentation.viewmodel.CarelevoOverviewViewModel

class CarelevoComposeContent(
    private val aapsLogger: AAPSLogger,
    private val carelevoAlarmNotifier: CarelevoAlarmNotifier,
    private val protectionCheck: ProtectionCheck,
    private val bleReadyCheck: BleReadyCheck,
    private val central: BleCentral,
    private val config: Config,
    private val pendingPatchChange: PendingPatchChange
) : ComposablePluginContent {

    /**
     * The emulated patch has no radio behind it, so the real BLE readiness check would fail the
     * activation flow before it starts. Mirrors `DanaRSPairWizardViewModel.isEmulating`.
     */
    private val isEmulating: Boolean get() = config.isEnabled(ExternalOptions.EMULATE_CARELEVO)

    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?
    ) {
        val overviewViewModel: CarelevoOverviewViewModel = metroViewModel()
        // Single place this module reads the app-provided CompositionLocal — children get it as an
        // explicit parameter (preferred pattern; do not add new .current consumers below).
        val snackbarHostState = LocalSnackbarHostState.current
        val overviewNavIcon: @Composable () -> Unit = {
            IconButton(onClick = onNavigateBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(CoreUiStrings.back)
                )
            }
        }
        val settingsAction: @Composable RowScope.() -> Unit = {
            onSettings?.let { action ->
                IconButton(onClick = action) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = stringResource(CoreUiStrings.settings)
                    )
                }
            }
        }

        var manualWorkflowScreen by remember { mutableStateOf<CarelevoScreenType?>(null) }
        var latchedWorkflowScreen by remember { mutableStateOf<CarelevoScreenType?>(null) }
        // checkScreen lags the flow by a patch-record round trip, so on exit it would drag the user
        // straight back into the step they just left. This is the wizard's own "finished" signal.
        var workflowDismissed by remember { mutableStateOf(false) }
        val checkScreen by overviewViewModel.isCheckScreen.collectAsStateWithLifecycle()
        val activeWorkflowScreen = manualWorkflowScreen ?: latchedWorkflowScreen ?: checkScreen.takeUnless { workflowDismissed }
        val pluginName = stringResource(CarelevoStrings.carelevo)
        val dismissWorkflow: () -> Unit = {
            workflowDismissed = true
            manualWorkflowScreen = null
            latchedWorkflowScreen = null
        }

        LaunchedEffect(checkScreen, manualWorkflowScreen) {
            if (manualWorkflowScreen == null && !workflowDismissed) {
                when (checkScreen) {
                    CarelevoScreenType.SAFETY_CHECK,
                    CarelevoScreenType.NEEDLE_INSERTION -> latchedWorkflowScreen = checkScreen

                    null                                -> Unit
                    else                                -> latchedWorkflowScreen = null
                }
            }
        }

        // Dismissal honoured once the patch record is gone; re-arm for the next patch.
        LaunchedEffect(checkScreen) {
            if (checkScreen == null) workflowDismissed = false
        }

        LaunchedEffect(activeWorkflowScreen, pluginName) {
            if (activeWorkflowScreen == null) {
                setToolbarConfig(
                    ToolbarConfig(
                        title = pluginName,
                        navigationIcon = overviewNavIcon,
                        actions = settingsAction
                    )
                )
            }
        }

        // Connecting and discarding a patch are operations on insulin delivery: the Bolus protection
        val requestProtection: (() -> Unit) -> Unit = remember(protectionCheck) {
            { onGranted ->
                protectionCheck.requestProtection(ProtectionCheck.Protection.BOLUS) { result ->
                    if (result == ProtectionResult.GRANTED) onGranted()
                }
            }
        }
        val openWorkflow: (CarelevoScreenType) -> Unit = { screenType ->
            workflowDismissed = false
            manualWorkflowScreen = screenType
            latchedWorkflowScreen = null
        }
        val startWorkflow: (CarelevoScreenType) -> Unit = remember(requestProtection) {
            { screenType ->
                if (screenType == CarelevoScreenType.CONNECTION_FLOW_START) requestProtection { openWorkflow(screenType) }
                else openWorkflow(screenType)
            }
        }

        // A change asked for outside this screen, as on the patch status light. Its Bolus protection has passed there.
        // With a patch on, the discard comes first (after the user confirms it), and its end opens the connection.
        var showChangeDiscardDialog by remember { mutableStateOf(false) }
        LaunchedEffect(pendingPatchChange) {
            while (true) {
                pendingPatchChange.take()
                val inWorkflow = manualWorkflowScreen != null || latchedWorkflowScreen != null || (checkScreen != null && !workflowDismissed)
                if (inWorkflow) continue
                if (overviewViewModel.hasPatch()) showChangeDiscardDialog = true
                else openWorkflow(CarelevoScreenType.CONNECTION_FLOW_START)
            }
        }
        if (showChangeDiscardDialog) {
            CarelevoActionDialog(
                title = stringResource(CarelevoStrings.carelevo_dialog_patch_discard_message_title),
                content = stringResource(CarelevoStrings.carelevo_dialog_patch_discard_message_desc),
                onDismissRequest = { showChangeDiscardDialog = false },
                primaryText = stringResource(CarelevoStrings.carelevo_btn_confirm),
                onPrimaryClick = {
                    showChangeDiscardDialog = false
                    overviewViewModel.startDiscardProcess(onDiscarded = { openWorkflow(CarelevoScreenType.CONNECTION_FLOW_START) })
                },
                secondaryText = stringResource(CarelevoStrings.carelevo_btn_cancel),
                onSecondaryClick = { showChangeDiscardDialog = false }
            )
        }

        Box {
            when (activeWorkflowScreen) {
                null -> {
                    CarelevoOverviewScreen(
                        viewModel = overviewViewModel,
                        snackbarHostState = snackbarHostState,
                        onStartWorkflow = startWorkflow,
                        requestProtection = requestProtection
                    )
                }

                CarelevoScreenType.CONNECTION_FLOW_START -> {
                    // The flow scans for the patch, so it starts only after the check has passed.
                    var bleReady by remember { mutableStateOf(isEmulating) }
                    if (!isEmulating) {
                        bleReadyCheck.Check(
                            central = central,
                            onReady = { bleReady = true },
                            onFailed = { manualWorkflowScreen = null }
                        )
                    }
                    if (bleReady) {
                        CarelevoPatchFlowScreen(
                            screenType = activeWorkflowScreen,
                            setToolbarConfig = setToolbarConfig,
                            snackbarHostState = snackbarHostState,
                            onExitFlow = dismissWorkflow
                        )
                    }
                }

                else -> {
                    CarelevoPatchFlowScreen(
                        screenType = activeWorkflowScreen,
                        setToolbarConfig = setToolbarConfig,
                        snackbarHostState = snackbarHostState,
                        onExitFlow = dismissWorkflow
                    )
                }
            }

            CarelevoAlarmHost(
                aapsLogger = aapsLogger,
                snackbarHostState = snackbarHostState
            )
        }
    }
}
