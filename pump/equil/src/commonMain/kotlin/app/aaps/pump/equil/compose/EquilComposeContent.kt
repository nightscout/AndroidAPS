package app.aaps.pump.equil.compose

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
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.protection.ProtectionResult
import app.aaps.core.interfaces.pump.PendingPatchChange
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.LocalSnackbarHostState
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.equil.EquilStrings

class EquilComposeContent(
    private val pluginName: String,
    private val protectionCheck: ProtectionCheck,
    private val bleReadyCheck: BleReadyCheck,
    private val pendingPatchChange: PendingPatchChange
) : ComposablePluginContent {

    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?
    ) {
        val snackbarHostState = LocalSnackbarHostState.current
        val overviewViewModel: EquilOverviewViewModel = metroViewModel()

        // Navigation state
        var showHistory by remember { mutableStateOf(false) }
        var showWizardWorkflow by remember { mutableStateOf(false) }
        var startWorkflow by remember { mutableStateOf<EquilWorkflow?>(null) }

        // Toolbar configuration
        val overviewNavIcon: @Composable () -> Unit = {
            IconButton(onClick = onNavigateBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiStrings.back))
            }
        }
        val settingsAction: @Composable RowScope.() -> Unit = {
            onSettings?.let { action ->
                IconButton(onClick = action) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(CoreUiStrings.settings))
                }
            }
        }
        val historyTitle = stringResource(EquilStrings.equil_title_history_events)
        val historyNavIcon: @Composable () -> Unit = {
            IconButton(onClick = { showHistory = false }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiStrings.back))
            }
        }
        // The wizard sets its own toolbar
        LaunchedEffect(showWizardWorkflow, showHistory) {
            if (showHistory) {
                setToolbarConfig(ToolbarConfig(title = historyTitle, navigationIcon = historyNavIcon, actions = {}))
            } else if (!showWizardWorkflow) {
                setToolbarConfig(
                    ToolbarConfig(
                        title = pluginName,
                        navigationIcon = overviewNavIcon,
                        actions = settingsAction
                    )
                )
            }
        }

        fun startWizard(workflow: EquilWorkflow) {
            startWorkflow = workflow
            showWizardWorkflow = true
        }

        // A change asked for outside this screen, as on the patch status light. Its Bolus protection has passed there.
        LaunchedEffect(pendingPatchChange) {
            while (true) {
                pendingPatchChange.take()
                if (!showWizardWorkflow && !showHistory) startWizard(overviewViewModel.patchChangeWorkflow())
            }
        }

        // Handle one-time events from overview
        LaunchedEffect(overviewViewModel) {
            overviewViewModel.events.collect { event ->
                when (event) {
                    // A reservoir change primes and starts insulin again, an operation on insulin delivery: the Bolus protection
                    is EquilOverviewEvent.StartWizard  -> {
                        if (event.workflow == EquilWorkflow.CHANGE_INSULIN) {
                            protectionCheck.requestProtection(ProtectionCheck.Protection.BOLUS) { result ->
                                if (result == ProtectionResult.GRANTED) startWizard(event.workflow)
                            }
                        } else {
                            startWizard(event.workflow)
                        }
                    }

                    is EquilOverviewEvent.StartHistory -> {
                        showHistory = true
                    }
                }
            }
        }

        // System Back on the history goes to the overview, as its arrow does. Without this handler the event reaches the
        // app NavHost, which pops the whole pump page (found by the pump UI test). The wizard has its own handler.
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = showHistory,
            onBackCompleted = { showHistory = false }
        )

        if (showHistory) {
            val historyViewModel: EquilHistoryViewModel = metroViewModel()
            EquilHistoryScreen(viewModel = historyViewModel)
        } else if (showWizardWorkflow) {
            KeepScreenOnEffect()

            // Created before the check, which needs the driver's central. It starts no scan by itself.
            val wizardViewModel: EquilWizardViewModel = metroViewModel()

            // BLE pre-check — gate wizard until BLE is confirmed ready. While emulating there is no
            // radio to check, so skip it and start ready: the check is what flips `bleReady`, and
            // without it the wizard would never render.
            var bleReady by remember { mutableStateOf(wizardViewModel.isEmulating) }
            if (!bleReady) {
                bleReadyCheck.Check(
                    central = wizardViewModel.central,
                    onReady = { bleReady = true },
                    onFailed = {
                        showWizardWorkflow = false
                        startWorkflow = null
                    }
                )
            }

            if (bleReady) {
                // Initialize with the start workflow
                LaunchedEffect(startWorkflow) {
                    startWorkflow?.let { workflow ->
                        wizardViewModel.initializeWorkflow(workflow)
                    }
                }

                // Observe finish events
                LaunchedEffect(wizardViewModel) {
                    wizardViewModel.events.collect { event ->
                        when (event) {
                            is EquilWizardViewModel.EquilWizardEvent.Finish      -> {
                                showWizardWorkflow = false
                                startWorkflow = null
                            }

                            is EquilWizardViewModel.EquilWizardEvent.ShowMessage -> {
                                snackbarHostState.showSnackbar(event.message)
                            }
                        }
                    }
                }

                EquilWizardScreen(viewModel = wizardViewModel, setToolbarConfig = setToolbarConfig)
            }
        } else {
            EquilOverviewScreen(viewModel = overviewViewModel)
        }
    }
}
