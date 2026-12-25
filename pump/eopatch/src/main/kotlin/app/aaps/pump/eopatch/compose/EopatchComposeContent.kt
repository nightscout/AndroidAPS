package app.aaps.pump.eopatch.compose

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
import androidx.compose.ui.res.stringResource
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.protection.ProtectionResult
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.PendingPatchChange
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.pump.BlePreCheckHost
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.pump.eopatch.R
import app.aaps.pump.eopatch.code.PatchStep

class EopatchComposeContent(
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
        val overviewViewModel: EopatchOverviewViewModel = metroViewModel()

        // Patch workflow state
        var showPatchWorkflow by remember { mutableStateOf(false) }
        var startPatchStep by remember { mutableStateOf<PatchStep?>(null) }
        var forceDiscard by remember { mutableStateOf(false) }
        var isAlarmHandling by remember { mutableStateOf(false) }

        // Toolbar configuration
        val pluginName = stringResource(R.string.eopatch)
        val overviewNavIcon: @Composable () -> Unit = {
            IconButton(onClick = onNavigateBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(app.aaps.core.ui.R.string.back))
            }
        }
        val settingsAction: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
            onSettings?.let { action ->
                IconButton(onClick = action) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(app.aaps.core.ui.R.string.settings))
                }
            }
        }

        // Restore overview toolbar when not in workflow
        LaunchedEffect(showPatchWorkflow) {
            if (!showPatchWorkflow) {
                setToolbarConfig(ToolbarConfig(title = pluginName, navigationIcon = overviewNavIcon, actions = settingsAction))
            }
        }

        fun startPatchWorkflow(step: PatchStep, discard: Boolean, alarmHandling: Boolean) {
            startPatchStep = step
            forceDiscard = discard
            isAlarmHandling = alarmHandling
            showPatchWorkflow = true
        }

        // A change asked for outside this screen, as on the patch status light. Its Bolus protection has passed there.
        LaunchedEffect(pendingPatchChange) {
            while (true) {
                pendingPatchChange.take()
                if (!showPatchWorkflow) overviewViewModel.changePatchStep()?.let { startPatchWorkflow(it, discard = false, alarmHandling = false) }
            }
        }

        // Handle one-time events from overview
        LaunchedEffect(overviewViewModel) {
            overviewViewModel.events.collect { event ->
                when (event) {
                    // Activating and discarding a patch are operations on insulin delivery: the Bolus protection
                    is EopatchOverviewEvent.StartPatchWorkflow -> {
                        protectionCheck.requestProtection(ProtectionCheck.Protection.BOLUS) { result ->
                            if (result == ProtectionResult.GRANTED) startPatchWorkflow(event.startStep, event.forceDiscard, event.isAlarmHandling)
                        }
                    }

                    is EopatchOverviewEvent.ShowToast          -> {
                        // Toast is handled in EopatchOverviewScreen
                    }
                }
            }
        }

        if (showPatchWorkflow) {
            // Keep screen on and lock orientation during patch workflow.
            KeepScreenOnEffect()

            // BLE pre-check. The workflow uses Bluetooth, so it starts only after the check has passed.
            var bleReady by remember { mutableStateOf(false) }
            BlePreCheckHost(
                blePreCheck = blePreCheck,
                onReady = { bleReady = true },
                onFailed = {
                    showPatchWorkflow = false
                    startPatchStep = null
                }
            )

            if (bleReady) {
                // Create PatchViewModel scoped to the workflow
                val patchViewModel: EopatchPatchViewModel = metroViewModel()

                // Reset and initialize with the start step
                LaunchedEffect(startPatchStep) {
                    startPatchStep?.let { step ->
                        patchViewModel.reset()
                        patchViewModel.forceDiscard = forceDiscard
                        patchViewModel.isInAlarmHandling = isAlarmHandling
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

                            else                 -> { /* handled by step composables */
                            }
                        }
                    }
                }

                EopatchPatchScreen(viewModel = patchViewModel, setToolbarConfig = setToolbarConfig)
            }
        } else {
            EopatchOverviewScreen(viewModel = overviewViewModel)
        }
    }
}
