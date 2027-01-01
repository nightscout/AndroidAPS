package app.aaps.pump.omnipod.eros.ui.compose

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.protection.ProtectionResult
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.PendingPatchChange
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.LocalSnackbarHostState
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.dialogs.OkDialog
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.pump.BlePreCheckHost
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.pump.common.compose.RileyLinkPairWizardEvent
import app.aaps.pump.common.compose.RileyLinkPairWizardScreen
import app.aaps.pump.common.compose.RileyLinkPairWizardViewModel
import app.aaps.pump.common.compose.RileyLinkStatusScreen
import app.aaps.pump.common.compose.RileyLinkStatusViewModel
import app.aaps.pump.omnipod.common.ui.compose.PodImage
import app.aaps.pump.omnipod.common.ui.wizard.compose.ActivationType
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodOverviewEvent
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardScreen
import app.aaps.pump.omnipod.eros.ui.wizard.compose.ErosOmnipodWizardViewModel

class OmnipodErosComposeContent(
    private val pluginName: String,
    private val protectionCheck: ProtectionCheck,
    private val blePreCheck: BlePreCheck,
    private val pendingPatchChange: PendingPatchChange
) : ComposablePluginContent {

    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?
    ) {
        val overviewViewModel: ErosOverviewViewModel = metroViewModel()
        val context = LocalContext.current
        val snackbarHostState = LocalSnackbarHostState.current

        // Workflow state
        var showWizard by remember { mutableStateOf(false) }
        var showHistory by remember { mutableStateOf(false) }
        var showRileyLinkPairWizard by remember { mutableStateOf(false) }
        var showRileyLinkStats by remember { mutableStateOf(false) }
        var wizardActivationType by remember { mutableStateOf<ActivationType?>(null) }
        var isDeactivation by remember { mutableStateOf(false) }

        // Dialog state
        var showDialog by remember { mutableStateOf(false) }
        var dialogTitle by remember { mutableStateOf("") }
        var dialogMessage by remember { mutableStateOf("") }
        var showDiscardConfirm by remember { mutableStateOf(false) }
        var showErrorDialog by remember { mutableStateOf(false) }
        var errorTitle by remember { mutableStateOf("") }
        var errorMessage by remember { mutableStateOf("") }
        // A pod change from outside this screen is running, and the activation of its next step is waiting
        var patchChangeRunning by remember { mutableStateOf(false) }
        var nextActivation by remember { mutableStateOf<OmnipodOverviewEvent.StartActivation?>(null) }

        fun startActivation(event: OmnipodOverviewEvent.StartActivation) {
            wizardActivationType = event.activationType
            isDeactivation = false
            showWizard = true
        }

        fun startDeactivation() {
            isDeactivation = true
            showWizard = true
        }

        // Activating, deactivating and discarding a pod are operations on insulin delivery: the Bolus protection
        fun withProtection(action: () -> Unit) {
            protectionCheck.requestProtection(ProtectionCheck.Protection.BOLUS) { result ->
                if (result == ProtectionResult.GRANTED) action()
            }
        }

        // A change asked for outside this screen, as on the patch status light. Its Bolus protection has passed there.
        LaunchedEffect(pendingPatchChange) {
            while (true) {
                pendingPatchChange.take()
                if (showWizard || showHistory || showRileyLinkPairWizard || showRileyLinkStats) continue
                when (val event = overviewViewModel.patchChangeEvent()) {
                    is OmnipodOverviewEvent.StartActivation -> startActivation(event)

                    null                                    -> Unit

                    else                                    -> {
                        patchChangeRunning = true
                        startDeactivation()
                    }
                }
            }
        }

        // Started one frame after the deactivation wizard has closed, so the activation gets a new wizard
        LaunchedEffect(nextActivation) {
            nextActivation?.let {
                nextActivation = null
                startActivation(it)
            }
        }

        // Overview toolbar
        val overviewNavIcon: @Composable () -> Unit = {
            IconButton(onClick = onNavigateBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(app.aaps.core.ui.R.string.back))
            }
        }
        val settingsAction: @Composable RowScope.() -> Unit = {
            onSettings?.let { action ->
                IconButton(onClick = action) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(app.aaps.core.ui.R.string.settings))
                }
            }
        }

        // Restore overview toolbar when not in wizard
        LaunchedEffect(showWizard, showRileyLinkPairWizard, showRileyLinkStats, showHistory) {
            if (!showWizard && !showRileyLinkPairWizard && !showRileyLinkStats && !showHistory) {
                setToolbarConfig(ToolbarConfig(title = pluginName, navigationIcon = overviewNavIcon, actions = settingsAction))
            } else if (showRileyLinkStats) {
                setToolbarConfig(
                    ToolbarConfig(
                        title = context.getString(app.aaps.core.ui.R.string.settings),
                        navigationIcon = {
                            IconButton(onClick = { showRileyLinkStats = false }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(app.aaps.core.ui.R.string.back))
                            }
                        },
                        actions = {}
                    ))
            }
        }

        // Handle overview events
        LaunchedEffect(overviewViewModel) {
            overviewViewModel.events.collect { event ->
                when (event) {
                    is OmnipodOverviewEvent.StartActivation         -> withProtection { startActivation(event) }

                    is OmnipodOverviewEvent.StartDeactivation       -> withProtection { startDeactivation() }

                    is OmnipodOverviewEvent.ShowHistory             -> {
                        showHistory = true
                    }

                    is OmnipodOverviewEvent.ShowDialog              -> {
                        dialogTitle = event.title
                        dialogMessage = event.message
                        showDialog = true
                    }

                    is OmnipodOverviewEvent.ConfirmDiscardPod        -> withProtection {
                        dialogTitle = event.title
                        dialogMessage = event.message
                        showDiscardConfirm = true
                    }

                    is OmnipodOverviewEvent.ShowErrorDialog         -> {
                        errorTitle = event.title
                        errorMessage = event.message
                        showErrorDialog = true
                    }

                    is OmnipodOverviewEvent.ShowRileyLinkPairWizard -> {
                        showRileyLinkPairWizard = true
                    }

                    is OmnipodOverviewEvent.ShowRileyLinkStats      -> {
                        showRileyLinkStats = true
                    }

                    is OmnipodOverviewEvent.ShowSnackbar            -> {
                        snackbarHostState.showSnackbar(event.message)
                    }
                }
            }
        }

        // Dialogs
        if (showDialog) {
            OkDialog(title = dialogTitle, message = dialogMessage, onDismiss = { showDialog = false })
        }
        if (showErrorDialog) {
            OkDialog(title = errorTitle, message = errorMessage, onDismiss = { showErrorDialog = false })
        }
        if (showDiscardConfirm) {
            OkCancelDialog(
                title = dialogTitle,
                message = dialogMessage,
                onConfirm = {
                    showDiscardConfirm = false
                    overviewViewModel.confirmDiscardPod()
                },
                onDismiss = { showDiscardConfirm = false }
            )
        }

        // Content: overview, wizard, history, or RL pair
        when {
            showRileyLinkPairWizard -> {
                var bleCheckPassed by remember { mutableStateOf(false) }

                if (!bleCheckPassed) {
                    BlePreCheckHost(
                        blePreCheck = blePreCheck,
                        onReady = { bleCheckPassed = true },
                        onFailed = { showRileyLinkPairWizard = false }
                    )
                } else {
                    val rlWizardViewModel: RileyLinkPairWizardViewModel = metroViewModel()

                    LaunchedEffect(rlWizardViewModel) {
                        rlWizardViewModel.events.collect { event ->
                            when (event) {
                                is RileyLinkPairWizardEvent.Finish ->
                                    showRileyLinkPairWizard = false
                            }
                        }
                    }

                    RileyLinkPairWizardScreen(
                        viewModel = rlWizardViewModel,
                        onFinish = { showRileyLinkPairWizard = false },
                        onCancel = { showRileyLinkPairWizard = false }
                    )
                }
            }

            showRileyLinkStats      -> {
                val rlStatusViewModel: RileyLinkStatusViewModel = metroViewModel()
                RileyLinkStatusScreen(viewModel = rlStatusViewModel)
            }

            showWizard              -> {
                KeepScreenOnEffect()

                val wizardViewModel: ErosOmnipodWizardViewModel = metroViewModel()
                val wizardReady by wizardViewModel.ready.collectAsStateWithLifecycle()
                LaunchedEffect(wizardReady, isDeactivation, wizardActivationType) {
                    if (!wizardReady) return@LaunchedEffect
                    if (isDeactivation) {
                        wizardViewModel.initializeDeactivation()
                    } else {
                        wizardActivationType?.let { wizardViewModel.initializeActivation(it) }
                    }
                }

                OmnipodWizardScreen(
                    viewModel = wizardViewModel,
                    onFinish = {
                        showWizard = false
                        // A pod change goes on to the new pod only when the deactivation has removed the old one
                        if (patchChangeRunning) {
                            patchChangeRunning = false
                            nextActivation = overviewViewModel.patchChangeEvent() as? OmnipodOverviewEvent.StartActivation
                        }
                    },
                    setToolbarConfig = setToolbarConfig
                )
            }

            showHistory             -> {
                val historyViewModel: ErosPodHistoryViewModel = metroViewModel()
                val records by historyViewModel.records.collectAsStateWithLifecycle()
                LaunchedEffect(historyViewModel) { historyViewModel.loadHistory() }

                // Set toolbar with back arrow for history
                LaunchedEffect(Unit) {
                    setToolbarConfig(
                        ToolbarConfig(
                            title = context.getString(app.aaps.pump.omnipod.common.R.string.omnipod_common_pod_management_button_pod_history),
                            navigationIcon = {
                                IconButton(onClick = { showHistory = false }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(app.aaps.core.ui.R.string.back))
                                }
                            },
                            actions = {}
                        ))
                }

                ErosPodHistoryScreen(
                    records = records,
                    rh = historyViewModel.rh,
                    profileUtil = historyViewModel.profileUtil,
                    aapsOmnipodUtil = historyViewModel.aapsOmnipodUtil
                )
            }

            else                    -> {
                val uiState by overviewViewModel.uiState.collectAsStateWithLifecycle()
                PumpOverviewScreen(
                    state = uiState,
                    customContent = { PodImage() }
                )
            }
        }
    }
}
