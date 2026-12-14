package app.aaps.plugins.dexcomg7.compose

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.aaps.core.interfaces.source.SensorSlot
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.PluginTab
import app.aaps.core.ui.compose.PluginTabsContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.rememberPluginTabsState
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.G7BlePermissions
import app.aaps.plugins.source.compose.BgSourceComposeContent

/** How much text a share may carry, so a long session cannot break the send. */
private const val MAX_SHARED_CHARACTERS = 200_000

private const val TAB_STATUS = "status"
private const val TAB_PRESOAK = "presoak"
private const val TAB_READINGS = "readings"

/**
 * The plugin tab of the native Dexcom ONE+ / G7 source.
 *
 * The tabs: Status (the sensor in use, selected when the plugin opens), Pre-soak (only while there is
 * a pre-soak sensor) and Readings (the list every BG source shows). Two things take the place of the tabs while they
 * are open: the driver log, and the wizard that starts a sensor ([DexcomG7StartWizard]).
 *
 * The idea of a status screen and a log next to the readings list follows the G7 plugin tab in
 * nightscout/AndroidAPS pull request 5397 (Dexcom G7 direct, by t1dude, commit `bec1b16ba20`),
 * written again on this driver. See the NOTICE file of `:plugins:source:dexcomg7:driver`.
 */
internal class DexcomG7ComposeContent(
    private val title: String,
) : ComposablePluginContent {

    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?,
    ) {
        var showLog by remember { mutableStateOf(false) }
        val readings = remember(title) { BgSourceComposeContent(title = title) }
        // Before the log and the wizard, which take the place of the tabs: the chosen tab must not be forgotten there.
        val tabs = rememberPluginTabsState()

        if (showLog) {
            LogScreen(setToolbarConfig, onBack = { showLog = false })
            return
        }
        val start: DexcomG7StartViewModel = metroViewModel()
        val wizard by start.state.collectAsState()
        // Whichever way the wizard closes from here on, the tab of the sensor that was started is under it.
        LaunchedEffect(wizard?.step) {
            wizard?.takeIf { it.step == DexcomG7StartViewModel.Step.CONNECT }
                ?.let { tabs.select(if (it.slot == SensorSlot.STAGING) TAB_PRESOAK else TAB_STATUS) }
        }
        if (wizard != null) {
            DexcomG7StartWizard(
                viewModel = start,
                applicatorScanner = CameraApplicatorScanner,
                requestPermission = rememberPermissionRequest(onAnswer = start::recheck),
                onShowPresoak = { tabs.select(TAB_PRESOAK) },
                setToolbarConfig = setToolbarConfig,
            )
            return
        }
        val viewModel: DexcomG7StatusViewModel = metroViewModel()
        val hasPresoak by viewModel.hasPresoak.collectAsState()
        val actions = remember(viewModel, start, tabs) {
            DexcomG7StatusActions(
                onOpenStart = { start.open() },
                onOpenPresoak = { start.open(SensorSlot.STAGING) },
                onChangeCode = { start.openForNewCode(SensorSlot.PRODUCTION) },
                onRetry = viewModel::retryConnect,
                onShowPresoak = { tabs.select(TAB_PRESOAK) },
                onOpenLog = { showLog = true },
            )
        }
        PluginTabsContent(
            state = tabs,
            tabs = listOfNotNull(
                PluginTab(stringResource(DexcomG7Strings.dexcom_g7_tab_status), key = TAB_STATUS) {
                    PluginToolbar(setToolbarConfig, onNavigateBack, onSettings)
                    DexcomG7StatusOverview(viewModel = viewModel, actions = actions)
                },
                PluginTab(stringResource(DexcomG7Strings.dexcom_g7_slot_staging_short), key = TAB_PRESOAK) {
                    PluginToolbar(setToolbarConfig, onNavigateBack, onSettings)
                    DexcomG7PresoakTab(viewModel = viewModel, onChangeCode = { start.openForNewCode(SensorSlot.STAGING) })
                }.takeIf { hasPresoak },
                PluginTab(stringResource(DexcomG7Strings.dexcom_g7_tab_readings), key = TAB_READINGS) {
                    readings.Render(setToolbarConfig, onNavigateBack, onSettings)
                },
            ),
        )
    }

    /** The toolbar of the two sensor tabs. Readings sets its own, so each tab sets it when it is chosen. */
    @Composable
    private fun PluginToolbar(setToolbarConfig: (ToolbarConfig) -> Unit, onNavigateBack: () -> Unit, onSettings: (() -> Unit)?) {
        val backLabel = stringResource(CoreUiStrings.back)
        val settingsLabel = stringResource(CoreUiStrings.settings)
        LaunchedEffect(Unit) {
            setToolbarConfig(
                ToolbarConfig(
                    title = title,
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = backLabel)
                        }
                    },
                    actions = settingsAction(onSettings, settingsLabel),
                ),
            )
        }
    }

    /** The driver log, opened from Status. Back returns to Status. */
    @Composable
    private fun LogScreen(setToolbarConfig: (ToolbarConfig) -> Unit, onBack: () -> Unit) {
        val viewModel: DexcomG7StatusViewModel = metroViewModel()
        val host = viewModel.host
        var reloads by remember { mutableIntStateOf(0) }
        var lines by remember { mutableStateOf(emptyList<String>()) }
        val logTitle = stringResource(DexcomG7Strings.cgm_driver_log_title)
        val backLabel = stringResource(CoreUiStrings.back)
        val refreshLabel = stringResource(DexcomG7Strings.cgm_driver_log_refresh)
        val shareLabel = stringResource(DexcomG7Strings.cgm_driver_log_share)
        LaunchedEffect(Unit) {
            setToolbarConfig(
                ToolbarConfig(
                    title = logTitle,
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = backLabel)
                        }
                    },
                    actions = {
                        IconButton(onClick = { reloads++ }) {
                            Icon(Icons.Filled.Refresh, contentDescription = refreshLabel)
                        }
                        IconButton(
                            enabled = lines.isNotEmpty(),
                            onClick = { host.shareLog(lines.joinToString("\n").takeLast(MAX_SHARED_CHARACTERS)) },
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = shareLabel)
                        }
                    },
                ),
            )
        }
        BackToScreen(onBack)
        DexcomG7LogScreen(host = host, reloads = reloads, onLinesChanged = { lines = it })
    }

    private fun settingsAction(onSettings: (() -> Unit)?, label: String): @Composable RowScope.() -> Unit = {
        onSettings?.let { action ->
            IconButton(onClick = action) {
                Icon(Icons.Filled.Settings, contentDescription = label)
            }
        }
    }
}

/**
 * Asks the user for the Bluetooth permission. After two refusals Android shows no question any more, and only the
 * settings page of the app helps, so that one opens then.
 */
@Composable
private fun rememberPermissionRequest(onAnswer: () -> Unit): () -> Unit {
    val activity = LocalActivity.current
    // Android wants a reason to be shown exactly while it would still show its question again.
    fun mayAskAgain() = activity != null && G7BlePermissions.REQUIRED.any { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
    var couldAskAgain by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        if (activity != null && answers.values.any { !it } && !couldAskAgain && !mayAskAgain()) {
            activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
            )
        }
        onAnswer()
    }
    return {
        couldAskAgain = mayAskAgain()
        launcher.launch(G7BlePermissions.REQUIRED)
    }
}

/**
 * The system back gesture goes one screen up inside the tab, the same way the toolbar arrow does,
 * instead of leaving the plugin.
 */
@Composable
private fun BackToScreen(onBack: () -> Unit) {
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = true,
        onBackCompleted = onBack,
    )
}
