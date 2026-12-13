package app.aaps.pump.diaconn.compose

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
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
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.dialogs.OkDialog
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.diaconn.DiaconnStrings

private enum class DiaconnScreen {
    OVERVIEW,
    PAIR_WIZARD,
    HISTORY,
    USER_OPTIONS
}

class DiaconnComposeContent(
    private val pluginName: String,
    private val bleReadyCheck: BleReadyCheck
) : ComposablePluginContent {

    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?
    ) {
        val overviewViewModel: DiaconnOverviewViewModel = metroViewModel()

        // Lives as long as the pump page, so the wizard is reset each time it opens (as for Dana RS)
        val wizardViewModel: DiaconnPairWizardViewModel = metroViewModel()

        // Navigation state
        var currentScreen by remember { mutableStateOf(DiaconnScreen.OVERVIEW) }

        // Dialogs
        var showUnpairDialog by remember { mutableStateOf(false) }
        var errorMessage by remember { mutableStateOf<String?>(null) }

        errorMessage?.let { msg ->
            OkDialog(
                title = pluginName,
                message = msg,
                onDismiss = { errorMessage = null }
            )
        }

        if (showUnpairDialog) {
            OkCancelDialog(
                title = pluginName,
                icon = Icons.Filled.Bluetooth,
                message = stringResource(DiaconnStrings.resetpairing),
                onConfirm = {
                    overviewViewModel.performUnpair()
                    showUnpairDialog = false
                },
                onDismiss = { showUnpairDialog = false }
            )
        }

        // Toolbar configuration
        val historyTitle = stringResource(CoreUiStrings.pump_history)
        val userOptionsTitle = stringResource(DiaconnStrings.diaconng8_pump_settings)
        val pairingTitle = stringResource(DiaconnStrings.diaconn_pairing)

        val overviewNavIcon: @Composable () -> Unit = {
            IconButton(onClick = onNavigateBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiStrings.back))
            }
        }
        val subScreenNavIcon: @Composable () -> Unit = {
            IconButton(onClick = { currentScreen = DiaconnScreen.OVERVIEW }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiStrings.back))
            }
        }
        // The arrow leaves the wizard as its Cancel does: a bond that still runs stores no pump after it
        val wizardNavIcon: @Composable () -> Unit = {
            IconButton(onClick = {
                wizardViewModel.cancel()
                currentScreen = DiaconnScreen.OVERVIEW
            }) {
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

        LaunchedEffect(currentScreen) {
            setToolbarConfig(
                when (currentScreen) {
                    DiaconnScreen.OVERVIEW     -> ToolbarConfig(title = pluginName, navigationIcon = overviewNavIcon, actions = settingsAction)
                    DiaconnScreen.PAIR_WIZARD  -> ToolbarConfig(title = pairingTitle, navigationIcon = wizardNavIcon, actions = {})
                    DiaconnScreen.HISTORY      -> ToolbarConfig(title = historyTitle, navigationIcon = subScreenNavIcon, actions = {})
                    DiaconnScreen.USER_OPTIONS -> ToolbarConfig(title = userOptionsTitle, navigationIcon = subScreenNavIcon, actions = {})
                }
            )
        }

        // System Back on a screen of the pump goes to the overview, as its arrow does. Without this handler the event
        // reaches the app NavHost, which pops the whole pump page (found by the pump UI test). The wizard has its own.
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = currentScreen != DiaconnScreen.OVERVIEW,
            onBackCompleted = { currentScreen = DiaconnScreen.OVERVIEW }
        )

        // Handle one-time events from overview
        val forgetInBluetoothSettings = stringResource(DiaconnStrings.diaconn_forget_in_bluetooth_settings)
        LaunchedEffect(overviewViewModel) {
            overviewViewModel.events.collect { event ->
                when (event) {
                    is DiaconnOverviewEvent.StartHistory              -> currentScreen = DiaconnScreen.HISTORY
                    is DiaconnOverviewEvent.StartUserSettings         -> currentScreen = DiaconnScreen.USER_OPTIONS

                    is DiaconnOverviewEvent.StartPairWizard           -> {
                        wizardViewModel.reset()
                        currentScreen = DiaconnScreen.PAIR_WIZARD
                    }

                    is DiaconnOverviewEvent.ConfirmUnpair             -> showUnpairDialog = true
                    is DiaconnOverviewEvent.ForgetInBluetoothSettings -> errorMessage = forgetInBluetoothSettings
                }
            }
        }

        when (currentScreen) {
            DiaconnScreen.OVERVIEW     -> {
                DiaconnOverviewScreen(
                    viewModel = overviewViewModel
                )
            }

            DiaconnScreen.PAIR_WIZARD  -> {
                KeepScreenOnEffect()

                // The wizard starts a BLE scan as soon as it is shown. Without the Bluetooth
                // permissions that scan crashes the app, so show the wizard only after the check.
                // The emulator has no radio to check.
                var bleReady by remember { mutableStateOf(wizardViewModel.isEmulating) }
                if (!bleReady) {
                    bleReadyCheck.Check(
                        central = wizardViewModel.central,
                        onReady = { bleReady = true },
                        onFailed = { currentScreen = DiaconnScreen.OVERVIEW }
                    )
                } else {
                    LaunchedEffect(wizardViewModel) {
                        wizardViewModel.events.collect { event ->
                            when (event) {
                                is DiaconnPairWizardEvent.Finish -> currentScreen = DiaconnScreen.OVERVIEW
                            }
                        }
                    }

                    DiaconnPairWizardScreen(
                        viewModel = wizardViewModel,
                        onFinish = { currentScreen = DiaconnScreen.OVERVIEW },
                        onCancel = {
                            wizardViewModel.cancel()
                            currentScreen = DiaconnScreen.OVERVIEW
                        }
                    )
                }
            }

            DiaconnScreen.HISTORY      -> {
                val historyViewModel: DiaconnHistoryViewModel = metroViewModel()
                DiaconnHistoryScreen(viewModel = historyViewModel)
            }

            DiaconnScreen.USER_OPTIONS -> {
                val userOptionsViewModel: DiaconnUserOptionsViewModel = metroViewModel()

                LaunchedEffect(userOptionsViewModel) {
                    userOptionsViewModel.events.collect { event ->
                        when (event) {
                            is DiaconnUserOptionsEvent.Saved -> currentScreen = DiaconnScreen.OVERVIEW
                            is DiaconnUserOptionsEvent.Error -> errorMessage = event.message
                        }
                    }
                }

                DiaconnUserOptionsScreen(
                    viewModel = userOptionsViewModel
                )
            }
        }
    }
}
