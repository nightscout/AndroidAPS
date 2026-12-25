package app.aaps.plugins.source.libre2.compose

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.aaps.plugins.source.libre2.R
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.PluginTab
import app.aaps.core.ui.compose.PluginTabsContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.pump.BlePreCheckHost
import app.aaps.core.ui.compose.rememberPluginTabsState
import app.aaps.plugins.source.compose.BgSourceComposeContent
import app.aaps.core.ui.R as CoreUiR

/** How much text a share may carry, so a long log cannot break the send. */
private const val MAX_SHARED_CHARACTERS = 200_000

private const val TAB_STATUS = "status"
private const val TAB_OTHER = "other"
private const val TAB_READINGS = "readings"

/**
 * The plugin tab of the Libre 2 source, with the layout of the Dexcom G7 one: Status (the sensor in use), Other sensor
 * (only while there is another one) and Readings (the list every BG source shows). The driver log takes the place of the
 * tabs while it is open.
 */
class Libre2ComposeContent(
    private val pluginName: String,
    private val blePreCheck: BlePreCheck
) : ComposablePluginContent {

    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?
    ) {
        val viewModel: Libre2ViewModel = metroViewModel()
        val screen by viewModel.screen.collectAsStateWithLifecycle()
        val selectedSerial by viewModel.selectedSerial.collectAsStateWithLifecycle()
        val scanning by viewModel.scanning.collectAsStateWithLifecycle()
        val wizard by viewModel.wizard.collectAsStateWithLifecycle()
        val readings = remember { BgSourceComposeContent(title = pluginName) }
        val tabs = rememberPluginTabsState()

        var showLog by remember { mutableStateOf(false) }
        // The sensor the wizard has ended with, until its tab is open.
        var scannedSerial by remember { mutableStateOf<String?>(null) }
        var removeSerial by remember { mutableStateOf<String?>(null) }

        val lifecycle = LocalLifecycleOwner.current
        LaunchedEffect(viewModel, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.readPendingTags() }
        }

        // The sensor can come into the list a moment after the scan has ended.
        LaunchedEffect(scannedSerial, screen) {
            val serial = scannedSerial ?: return@LaunchedEffect
            when {
                screen?.main?.sensor?.serial == serial                 -> tabs.select(TAB_STATUS)
                screen?.others.orEmpty().any { it.sensor.serial == serial } -> tabs.select(TAB_OTHER)
                else                                                   -> return@LaunchedEffect
            }
            scannedSerial = null
        }

        // Asks to turn on Bluetooth and grant the permissions when needed.
        BlePreCheckHost(blePreCheck = blePreCheck)

        wizard?.let { state ->
            Libre2ScanWizard(
                state = state,
                scanning = scanning,
                isBluetoothOn = viewModel::isBluetoothOn,
                actions = Libre2WizardActions(
                    onNext = viewModel::wizardNext,
                    onBack = viewModel::wizardBack,
                    onClose = {
                        scannedSerial = state.result?.serial
                        viewModel.closeWizard()
                    },
                    onTag = viewModel::onWizardTag,
                    onScanEmulated = if (viewModel.emulated) viewModel::scanEmulated else null
                ),
                setToolbarConfig = setToolbarConfig
            )
            return
        }

        if (showLog) {
            LogScreen(setToolbarConfig, onBack = { showLog = false })
            return
        }

        val actions = remember(viewModel) {
            Libre2StatusActions(
                onStart = viewModel::startSensor,
                onScan = viewModel::scanSensor,
                onReconnect = viewModel::reconnect,
                onRemove = { removeSerial = it },
                onOpenLog = { showLog = true }
            )
        }
        PluginTabsContent(
            state = tabs,
            tabs = listOfNotNull(
                PluginTab(stringResource(R.string.libre2_tab_status), key = TAB_STATUS) {
                    PluginToolbar(setToolbarConfig, onNavigateBack, onSettings)
                    screen?.let { Libre2StatusOverview(state = it, format = viewModel.format, actions = actions) }
                },
                screen?.others?.takeIf { it.isNotEmpty() }?.let { others ->
                    PluginTab(stringResource(R.string.libre2_tab_other), key = TAB_OTHER) {
                        PluginToolbar(setToolbarConfig, onNavigateBack, onSettings)
                        Libre2OtherSensors(
                            others = others,
                            selectedSerial = selectedSerial,
                            onSelect = viewModel::selectSensor,
                            format = viewModel.format,
                            actions = actions
                        )
                    }
                },
                PluginTab(stringResource(R.string.libre2_tab_readings), key = TAB_READINGS) {
                    readings.Render(setToolbarConfig, onNavigateBack, onSettings)
                }
            )
        )

        removeSerial?.let { serial ->
            OkCancelDialog(
                title = stringResource(R.string.libre2_remove_sensor),
                message = stringResource(R.string.libre2_remove_confirm, serial),
                onConfirm = {
                    removeSerial = null
                    viewModel.removeSensor(serial)
                },
                onDismiss = { removeSerial = null }
            )
        }
    }

    /** The toolbar of the sensor tabs. Readings sets its own, so each tab sets it when it is chosen. */
    @Composable
    private fun PluginToolbar(setToolbarConfig: (ToolbarConfig) -> Unit, onNavigateBack: () -> Unit, onSettings: (() -> Unit)?) {
        LaunchedEffect(Unit) {
            setToolbarConfig(
                ToolbarConfig(
                    title = pluginName,
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiR.string.back))
                        }
                    },
                    actions = {
                        onSettings?.let { action ->
                            IconButton(onClick = action) {
                                Icon(Icons.Filled.Settings, contentDescription = stringResource(CoreUiR.string.settings))
                            }
                        }
                    }
                )
            )
        }
    }

    /** The driver log, opened from Status. Back returns to the tabs. */
    @Composable
    private fun LogScreen(setToolbarConfig: (ToolbarConfig) -> Unit, onBack: () -> Unit) {
        val viewModel: Libre2LogViewModel = metroViewModel()
        val context = LocalContext.current
        val title = stringResource(R.string.libre2_log)
        var reloads by remember { mutableIntStateOf(0) }
        var lines by remember { mutableStateOf(emptyList<String>()) }
        LaunchedEffect(Unit) {
            setToolbarConfig(
                ToolbarConfig(
                    title = title,
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiR.string.back))
                        }
                    },
                    actions = {
                        IconButton(onClick = { reloads++ }) {
                            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.libre2_log_refresh))
                        }
                        IconButton(
                            enabled = lines.isNotEmpty(),
                            onClick = { shareLog(context, lines.joinToString("\n").takeLast(MAX_SHARED_CHARACTERS)) }
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.libre2_log_share))
                        }
                    }
                )
            )
        }
        BackHandler(onBack = onBack)
        Libre2LogScreen(viewModel = viewModel, reloads = reloads, onLinesChanged = { lines = it })
    }
}

/** Opens the Android share sheet with the log as plain text. */
private fun shareLog(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.libre2_log_share)))
}
