package app.aaps.pump.omnipod.common.ui.compose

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
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.protection.ProtectionResult
import app.aaps.core.interfaces.pump.PendingPatchChange
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.dialogs.OkDialog
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.core.ui.compose.pump.PumpOverviewScreen
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.omnipod.common.ui.wizard.compose.ActivationType
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodOverviewEvent
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardScreen
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardViewModel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Shared overview and wizard host for BLE pods only.
 *
 * Activating, deactivating and discarding a pod ask for the Bolus protection first. A pod change that
 * [pendingPatchChange] brings has passed it already, where it was asked for (the patch status light). Such a change
 * starts with [patchChangeEvent], and goes on to the activation when its deactivation has removed the pod.
 */
@Composable
fun OmnipodComposeHost(
    pluginName: String,
    bleReadyCheck: BleReadyCheck,
    central: BleCentral,
    protectionCheck: ProtectionCheck,
    pendingPatchChange: PendingPatchChange,
    patchChangeEvent: () -> OmnipodOverviewEvent,
    setToolbarConfig: (ToolbarConfig) -> Unit,
    onNavigateBack: () -> Unit,
    onSettings: (() -> Unit)?,
    overviewState: StateFlow<PumpOverviewUiState>,
    overviewEvents: SharedFlow<OmnipodOverviewEvent>,
    wizardViewModel: @Composable () -> OmnipodWizardViewModel,
    onConfirmDiscardPod: () -> Unit,
    activationNeedsExtraContent: () -> Boolean = { false },
    showExtraContentForHistory: Boolean = false,
    extraContent: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    credentialImportContent: (@Composable (onImported: () -> Unit, onBack: () -> Unit) -> Unit)? = null,
    historyContent: (@Composable (onBack: () -> Unit) -> Unit)? = null
) {
    var showWizard by remember { mutableStateOf(false) }
    var showExtraContent by remember { mutableStateOf(false) }
    var showCredentialImport by remember { mutableStateOf(false) }
    var wizardActivationType by remember { mutableStateOf<ActivationType?>(null) }
    var isDeactivation by remember { mutableStateOf(false) }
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
        if (activationNeedsExtraContent() && credentialImportContent != null) {
            showCredentialImport = true
        } else if (activationNeedsExtraContent()) {
            showExtraContent = true
        } else {
            showWizard = true
        }
    }

    fun startDeactivation() {
        isDeactivation = true
        showWizard = true
    }

    fun withProtection(action: () -> Unit) {
        protectionCheck.requestProtection(ProtectionCheck.Protection.BOLUS) { result ->
            if (result == ProtectionResult.GRANTED) action()
        }
    }

    LaunchedEffect(pendingPatchChange) {
        while (true) {
            pendingPatchChange.take()
            if (showWizard || showCredentialImport || showExtraContent) continue
            when (val event = patchChangeEvent()) {
                is OmnipodOverviewEvent.StartActivation -> startActivation(event)

                else                                    -> {
                    patchChangeRunning = true
                    startDeactivation()
                }
            }
        }
    }

    // Started one frame after the deactivation wizard has closed, so the activation gets a new wizard and Bluetooth check
    LaunchedEffect(nextActivation) {
        nextActivation?.let {
            nextActivation = null
            startActivation(it)
        }
    }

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

    LaunchedEffect(showWizard, showExtraContent, showCredentialImport) {
        if (!showWizard && !showExtraContent && !showCredentialImport) {
            setToolbarConfig(ToolbarConfig(title = pluginName, navigationIcon = overviewNavIcon, actions = settingsAction))
        }
    }

    // System back on a sub-screen (pod history) returns to the plugin page, the same as the toolbar
    // arrow. Without this handler the event reaches the app NavHost, which pops the whole plugin page.
    // The wizard has its own handler in WizardScreen, so it is not covered here.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = showExtraContent || showCredentialImport,
        onBackCompleted = {
            showExtraContent = false
            showCredentialImport = false
            wizardActivationType = null
        }
    )

    LaunchedEffect(overviewEvents) {
        overviewEvents.collect { event ->
            when (event) {
                is OmnipodOverviewEvent.StartActivation         -> withProtection { startActivation(event) }

                is OmnipodOverviewEvent.StartDeactivation       -> withProtection { startDeactivation() }

                is OmnipodOverviewEvent.ShowHistory             -> {
                    if (showExtraContentForHistory || extraContent != null || historyContent != null) {
                        showExtraContent = true
                    }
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

                is OmnipodOverviewEvent.ShowRileyLinkPairWizard -> Unit
                is OmnipodOverviewEvent.ShowRileyLinkStats      -> Unit
                is OmnipodOverviewEvent.ShowSnackbar            -> Unit
            }
        }
    }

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
                onConfirmDiscardPod()
            },
            onDismiss = { showDiscardConfirm = false }
        )
    }

    when {
        showCredentialImport -> credentialImportContent?.invoke(
            {
                showCredentialImport = false
                showWizard = true
            },
            {
                showCredentialImport = false
                wizardActivationType = null
            }
        )

        showWizard       -> {
            KeepScreenOnEffect()
            // The wizard uses Bluetooth, so it starts only after the check has passed
            var bleReady by remember { mutableStateOf(false) }
            bleReadyCheck.Check(
                central = central,
                onReady = { bleReady = true },
                onFailed = {
                    showWizard = false
                    // The change ends here, so a later deactivation from the button does not go on to an activation
                    patchChangeRunning = false
                }
            )
            if (bleReady) {
                val viewModel = wizardViewModel()
                val wizardReady by viewModel.ready.collectAsStateWithLifecycle()
                LaunchedEffect(wizardReady, isDeactivation, wizardActivationType) {
                    if (!wizardReady) return@LaunchedEffect
                    if (isDeactivation) {
                        viewModel.initializeDeactivation()
                    } else {
                        wizardActivationType?.let(viewModel::initializeActivation)
                    }
                }
                OmnipodWizardScreen(
                    viewModel = viewModel,
                    onFinish = {
                        showWizard = false
                        // A pod change goes on to the new pod only when the deactivation has removed the old one
                        if (patchChangeRunning) {
                            patchChangeRunning = false
                            nextActivation = patchChangeEvent() as? OmnipodOverviewEvent.StartActivation
                        }
                    },
                    setToolbarConfig = setToolbarConfig
                )
            }
        }

        showExtraContent -> (historyContent ?: extraContent)?.invoke { showExtraContent = false }
        else             -> {
            val uiState by overviewState.collectAsStateWithLifecycle()
            PumpOverviewScreen(state = uiState, customContent = { PodImage() })
        }
    }
}
