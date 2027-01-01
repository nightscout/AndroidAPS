package app.aaps.pump.medtrum.compose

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
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.protection.ProtectionResult
import app.aaps.core.interfaces.pump.PendingPatchChange
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.dialogs.OkDialog
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.code.PatchStep

class MedtrumComposeContent(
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
        val overviewViewModel: MedtrumOverviewViewModel = metroViewModel()
        val patchViewModel: MedtrumPatchViewModel = metroViewModel()

        // Patch workflow state
        var showPatchWorkflow by remember { mutableStateOf(false) }
        var startPatchStep by remember { mutableStateOf<PatchStep?>(null) }

        // Dialog state
        var showDialog by remember { mutableStateOf(false) }
        var dialogTitle by remember { mutableStateOf("") }
        var dialogMessage by remember { mutableStateOf("") }
        var showUnpairConfirm by remember { mutableStateOf(false) }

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
        // Restore overview toolbar when not in workflow
        LaunchedEffect(showPatchWorkflow) {
            if (!showPatchWorkflow) {
                setToolbarConfig(
                    ToolbarConfig(
                        title = pluginName,
                        navigationIcon = overviewNavIcon,
                        actions = settingsAction
                    )
                )
            }
        }

        fun startPatchWorkflow(step: PatchStep) {
            patchViewModel.reset()
            startPatchStep = step
            showPatchWorkflow = true
        }

        // A change asked for outside this screen, as on the patch status light. Its Bolus protection has passed there.
        LaunchedEffect(pendingPatchChange) {
            while (true) {
                pendingPatchChange.take()
                if (!showPatchWorkflow) startPatchWorkflow(overviewViewModel.changePatchStep())
            }
        }

        // Handle one-time events from overview
        LaunchedEffect(overviewViewModel) {
            overviewViewModel.events.collect { event ->
                when (event) {
                    // A patch change is an operation on insulin delivery, so it asks for the Bolus protection
                    is MedtrumOverviewEvent.StartPatchWorkflow -> {
                        if (!showPatchWorkflow) {
                            protectionCheck.requestProtection(ProtectionCheck.Protection.BOLUS) { result ->
                                if (result == ProtectionResult.GRANTED) startPatchWorkflow(event.startStep)
                            }
                        }
                    }

                    is MedtrumOverviewEvent.ShowDialog         -> {
                        dialogTitle = event.title
                        dialogMessage = event.message
                        showDialog = true
                    }

                    is MedtrumOverviewEvent.ConfirmUnpair      -> showUnpairConfirm = true
                }
            }
        }

        if (showDialog) {
            OkDialog(
                title = dialogTitle,
                message = dialogMessage,
                onDismiss = { showDialog = false }
            )
        }

        if (showUnpairConfirm) {
            OkCancelDialog(
                title = stringResource(CoreUiStrings.pump_unpair_confirm_title),
                message = stringResource(MedtrumStrings.unpair_confirm_message),
                onConfirm = {
                    showUnpairConfirm = false
                    overviewViewModel.performUnpair()
                },
                onDismiss = { showUnpairConfirm = false }
            )
        }

        if (showPatchWorkflow) {
            KeepScreenOnEffect()

            // BLE pre-check — shows dialog on failure, cancels workflow.
            // The workflow uses Bluetooth, so it starts only after the check has passed.
            var bleReady by remember { mutableStateOf(patchViewModel.isEmulating) }
            if (!bleReady) {
                bleReadyCheck.Check(
                    central = patchViewModel.central,
                    onReady = { bleReady = true },
                    onFailed = {
                        showPatchWorkflow = false
                        startPatchStep = null
                    }
                )
            }

            if (bleReady) {
                // Initialize with the start step (reset was already called before showing workflow)
                LaunchedEffect(startPatchStep) {
                    startPatchStep?.let { step ->
                        patchViewModel.initializePatchStep(step)
                    }
                }

                // Observe finish events
                LaunchedEffect(patchViewModel) {
                    patchViewModel.events.collect { event ->
                        when (event) {
                            is PatchEvent.Finish -> {
                                showPatchWorkflow = false
                                startPatchStep = null
                            }
                        }
                    }
                }

                MedtrumPatchScreen(viewModel = patchViewModel, setToolbarConfig = setToolbarConfig)
            }
        } else {
            MedtrumOverviewScreen(viewModel = overviewViewModel)
        }
    }
}
