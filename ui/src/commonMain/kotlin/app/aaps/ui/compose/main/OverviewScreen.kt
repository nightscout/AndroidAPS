package app.aaps.ui.compose.main

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingFlat
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.interfaces.bgQualityCheck.BgQualityCheck
import app.aaps.core.interfaces.clientcontrol.ClientControlActionDispatcher
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.Objectives
import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationHandle
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.source.CgmAttention
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.pump.PumpCommunicationStatus
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.alertKinds.pausedUntil
import app.aaps.ui.compose.alertKinds.silentOrOff
import app.aaps.ui.compose.loopSheet.LoopActionViewModel
import app.aaps.ui.compose.maintenance.ImportSource
import app.aaps.ui.compose.maintenance.MaintenanceViewModel
import app.aaps.ui.compose.manageSheet.ManageSheetHost
import app.aaps.ui.compose.manageSheet.ManageViewModel
import app.aaps.ui.compose.overview.chips.ChipsViewModel
import app.aaps.ui.compose.overview.graphs.GraphViewModel
import app.aaps.ui.compose.overview.statusLights.StatusViewModel
import app.aaps.ui.compose.permissionsSheet.PermissionsViewModel
import app.aaps.ui.compose.quickLaunch.QuickLaunchAction
import app.aaps.ui.compose.scenesSheet.ScenesViewModel
import app.aaps.ui.compose.treatmentsSheet.TreatmentViewModel
import app.aaps.ui.search.BuiltInSearchables
import app.aaps.ui.search.SearchIndexEntry
import app.aaps.ui.search.SearchViewModel

/**
 * The overview - the app's home screen - assembled once for every platform.
 *
 * ## Why this exists
 *
 * [MainScreen] draws the overview and has been in commonMain all along, but the hundred and seventy
 * lines that *feed* it lived inline in `ComposeMainActivity`. That is why the shared navigation
 * graph had no home screen to offer: iOS and desktop could reach every settings screen and not the
 * one screen the app is actually about, and both had to open on a scaffolding list instead.
 *
 * Nothing in that assembly was Android. It is plugin state, objectives progress and glucose quality -
 * decisions about what to show, which is exactly the kind of thing worth having in one copy. Moving
 * it here is what lets `appNavGraph` register `AppRoute.Main` for everyone.
 *
 * ## What is still per platform
 *
 * The callbacks at the end, and only those: opening a browser, opening a directory picker, bringing
 * the window to the front and recreating the activity. Each is a sentence of platform code, and each
 * is passed in rather than guessed at.
 *
 * [appName] is a parameter because it lives in the app module's own resources - the name differs per
 * flavour - and this module cannot see it.
 */
@Composable
@Suppress("LongParameterList", "LongMethod")
fun OverviewScreen(
    // View models
    mainViewModel: MainViewModel,
    manageViewModel: ManageViewModel,
    maintenanceViewModel: MaintenanceViewModel,
    statusViewModel: StatusViewModel,
    treatmentViewModel: TreatmentViewModel,
    scenesViewModel: ScenesViewModel,
    loopActionViewModel: LoopActionViewModel,
    searchViewModel: SearchViewModel,
    permissionsViewModel: PermissionsViewModel,
    graphViewModel: GraphViewModel,
    chipsViewModel: ChipsViewModel,
    // Dependencies
    activePlugin: ActivePlugin,
    config: Config,
    objectives: Objectives,
    bgQualityCheck: BgQualityCheck,
    notificationManager: NotificationManager,
    uiInteraction: UiInteraction,
    builtInSearchables: BuiltInSearchables,
    bolusProgressData: BolusProgressData,
    clientControlActionDispatcher: ClientControlActionDispatcher,
    commandQueue: CommandQueue,
    pumpCommunicationStatus: PumpCommunicationStatus,
    // Text the app module owns
    appName: String,
    // Navigation, which the platform routes because it holds the controller
    onNavigate: (NavigationRequest) -> Unit,
    onSearchResultClick: (SearchIndexEntry) -> Unit,
    onNotificationActionClick: (AapsNotification) -> Unit,
    onQuickLaunchActionClick: (QuickLaunchAction) -> Unit,
    onImportSettingsNavigate: (ImportSource) -> Unit,
    // Platform actions
    onDirectoryClick: () -> Unit,
    onLaunchBrowser: (String) -> Unit,
    onBringToForeground: () -> Unit,
    onRecreateActivity: () -> Unit,
    // Notification sheet, opened from outside when something important arrives
    autoShowNotificationSheet: Boolean,
    onAutoShowConsumed: () -> Unit,
    // The line in the sheet that leads to the alert kinds; a platform with no alerts passes nothing
    onOpenAlertKinds: (() -> Unit)? = null
) {
    val state by mainViewModel.uiState.collectAsStateWithLifecycle()
    val searchState by searchViewModel.uiState.collectAsStateWithLifecycle()
    val calcProgress by mainViewModel.calcProgressFlow.collectAsStateWithLifecycle()
    val notifications by notificationManager.notifications.collectAsStateWithLifecycle()
    val alertKindChoices by builtInSearchables.alertKindsSettings.choices.collectAsStateWithLifecycle()
    val alertKindPauses by builtInSearchables.alertKindsSettings.pauses.collectAsStateWithLifecycle()
    val quickLaunchItems by mainViewModel.quickLaunchItems.collectAsStateWithLifecycle()
    val permState by permissionsViewModel.uiState.collectAsStateWithLifecycle()
    val bolusState by bolusProgressData.state.collectAsStateWithLifecycle()
    val pumpStatusBanner by pumpCommunicationStatus.statusBannerFlow.collectAsStateWithLifecycle()
    val pumpQueueStatus by pumpCommunicationStatus.queueStatusFlow.collectAsStateWithLifecycle()

    // Pump setup button in bottom bar.
    // The three casts here and below are `as?`, not `as`. Each of them runs before the condition
    // that decides whether the badge is drawn at all, so a hard cast makes an implementation that is
    // not a plugin crash the whole overview at compose time - on a platform where the badge would
    // never have been shown. A missing badge is the right failure, not a dead screen.
    val pumpPlugin = activePlugin.activePumpInternal as? PluginBase
    val showPumpSetup = (!activePlugin.activePump.isInitialized() || activePlugin.activePump.isSuspended()) &&
        pumpPlugin != null && pumpPlugin.hasComposeContent()
    val pumpSetupPlugin = if (showPumpSetup) pumpPlugin else null

    // Objectives progress badge (visible while objectives not all completed, in APS mode)
    val objectivesPlugin = objectives as? PluginBase
    val objectivesTotal = objectives.size
    val objectivesDone = objectives.accomplishedCount
    val showObjectivesSetup = config.APS && objectivesPlugin != null && objectivesTotal > 0 &&
        objectivesDone < objectivesTotal && objectivesPlugin.isEnabled() && objectivesPlugin.hasComposeContent()
    val objectivesSetupPlugin = if (showObjectivesSetup) objectivesPlugin else null
    val objectivesProgressText = if (showObjectivesSetup) "$objectivesDone/$objectivesTotal" else null
    // The same progress in words. The badge glyph above is unreadable to a screen reader, because
    // Material3 clears the semantics of a navigation item's whole icon slot when it has a label.
    val objectivesProgressDescription =
        if (showObjectivesSetup) stringResource(UiStrings.a11y_objectives_progress, objectivesDone, objectivesTotal) else null

    // BG source shortcut: shown when BG quality check reports FLAT or DOUBLED, or when a CGM driver needs the user
    // (not paired, sign-in failed) - the BG source's counterpart of the uninitialized pump's button.
    val bgQualityState by bgQualityCheck.stateFlow.collectAsStateWithLifecycle()
    val bgSource = activePlugin.activeBgSource
    val bgSourcePlugin = bgSource as? PluginBase
    // A client runs no driver of its own: what the master's driver needs is for the master's user
    val attentionFlow = remember(bgSource) { (bgSource as? CgmDriver)?.attention?.takeUnless { config.AAPSCLIENT } }
    val cgmAttention = attentionFlow?.collectAsStateWithLifecycle()?.value
    val showBgSetup = showBgSourceShortcut(bgQualityState, cgmAttention, hasScreen = bgSourcePlugin?.hasComposeContent() == true)
    val bgSetupPlugin = if (showBgSetup) bgSourcePlugin else null
    // The driver's need comes first and gets the pump's "!" (no icon); a quality problem keeps its own icon
    val bgQualityBadgeIcon: ImageVector? = if (showBgSetup && cgmAttention == null) when (bgQualityState) {
        BgQualityCheck.State.DOUBLED -> Icons.Filled.Warning
        BgQualityCheck.State.FLAT    -> Icons.AutoMirrored.Filled.TrendingFlat
        else                         -> null
    } else null
    val bgQualityBadgeTint: Color = when (bgQualityState) {
        BgQualityCheck.State.RECALCULATED                       -> AapsTheme.generalColors.statusWarning
        BgQualityCheck.State.DOUBLED, BgQualityCheck.State.FLAT -> AapsTheme.generalColors.statusCritical
        else                                                    -> Color.Unspecified
    }
    val bgQualityBadgeDescription = when {
        !showBgSetup                                -> null
        cgmAttention == CgmAttention.NOT_PAIRED     -> stringResource(UiStrings.cgm_attention_not_paired)
        cgmAttention == CgmAttention.SIGN_IN_FAILED -> stringResource(UiStrings.cgm_attention_sign_in_failed)
        else                                        -> bgQualityCheck.stateDescription()
    }

    val manageSheetState = ManageSheetHost(
        manageViewModel = manageViewModel,
        isSimpleMode = state.isSimpleMode,
        onNavigate = onNavigate,
        onActionsError = { comment, title ->
            uiInteraction.runAlarm(UiInteraction.KEY_COMMAND_FAILED, comment, title, AlarmSound.BOLUS_ERROR)
        },
    )

    MainScreen(
        mainViewModel = mainViewModel,
        uiState = state,
        aboutDialogData = if (state.showAboutDialog) mainViewModel.buildAboutDialogData(appName) else null,
        manageSheetState = manageSheetState,
        manageViewModel = manageViewModel,
        maintenanceViewModel = maintenanceViewModel,
        statusViewModel = statusViewModel,
        treatmentViewModel = treatmentViewModel,
        scenesViewModel = scenesViewModel,
        loopActionViewModel = loopActionViewModel,
        // Search
        searchUiState = searchState,
        searchField = searchViewModel.queryField,
        onSearchQueryChange = { searchViewModel.onQueryChanged(it) },
        onSearchClear = { searchViewModel.clearQuery() },
        onSearchActiveChange = { active ->
            if (active) searchViewModel.onSearchModeActivated()
            else searchViewModel.onSearchModeDeactivated()
        },
        onSearchResultClick = { entry ->
            // A search that led to a result is worth remembering; opening the result stays with the activity.
            searchViewModel.recordCurrentQuery()
            onSearchResultClick(entry)
        },
        onSearchHistoryClick = { searchViewModel.onHistorySelected(it) },
        onSearchHistoryRemove = { searchViewModel.removeFromHistory(it) },
        onSearchPluginToggle = { plugin -> searchViewModel.togglePlugin(plugin) },
        onConfirmSearchPluginSwitch = { searchViewModel.confirmPluginSwitch() },
        onDismissSearchPluginSwitch = { searchViewModel.dismissPluginSwitch() },
        onConfirmSearchHardwarePump = { searchViewModel.confirmHardwarePump() },
        onDismissSearchHardwarePump = { searchViewModel.dismissHardwarePump() },
        onMenuClick = { mainViewModel.openDrawer() },
        onNavigate = onNavigate,
        onDrawerClosed = { mainViewModel.closeDrawer() },
        onAboutDialogDismiss = { mainViewModel.setShowAboutDialog(false) },
        onOpenBatteryHelp = if (mainViewModel.showBatteryHelp) ({ mainViewModel.openBatteryHelp() }) else null,
        onMaintenanceSheetDismiss = { mainViewModel.setShowMaintenanceSheet(false) },
        onDirectoryClick = onDirectoryClick,
        onLaunchBrowser = onLaunchBrowser,
        onBringToForeground = onBringToForeground,
        onImportSettingsNavigate = onImportSettingsNavigate,
        onRecreateActivity = onRecreateActivity,
        // Notifications
        notifications = notifications,
        // By handle, not by id: dismiss(id) removes EVERY card carrying that id, so on an allowMultiple
        // notification - patch alerts, automation messages, a failed plugin - dismissing one wiped them all.
        onDismissNotification = { notification -> notificationManager.dismiss(NotificationHandle(notification.instanceKey)) },
        onNotificationActionClick = onNotificationActionClick,
        autoShowNotificationSheet = autoShowNotificationSheet,
        onAutoShowConsumed = onAutoShowConsumed,
        silentAlertKinds = silentOrOff(alertKindChoices),
        bgAlarmsPausedUntil = pausedUntil(alertKindPauses),
        onResumeBgAlarms = { builtInSearchables.alertKindsSettings.resumeBgAlarms() },
        onOpenAlertKinds = onOpenAlertKinds.takeIf { builtInSearchables.alertKindsSettings.settingsItem != null },
        pumpSetupPlugin = pumpSetupPlugin,
        bgSetupPlugin = bgSetupPlugin,
        bgQualityBadgeIcon = bgQualityBadgeIcon,
        bgQualityBadgeTint = bgQualityBadgeTint,
        bgQualityBadgeDescription = bgQualityBadgeDescription,
        objectivesSetupPlugin = objectivesSetupPlugin,
        objectivesProgressText = objectivesProgressText,
        objectivesProgressDescription = objectivesProgressDescription,
        permissionsMissing = permState.hasAnyMissing,
        onPermissionsClick = { permissionsViewModel.showSheet() },
        // Toolbar
        quickLaunchItems = quickLaunchItems,
        onQuickLaunchActionClick = onQuickLaunchActionClick,
        calcProgress = calcProgress,
        graphViewModel = graphViewModel,
        chipsViewModel = chipsViewModel,
        statusLightsDef = builtInSearchables.statusLights,
        treatmentButtonsDef = builtInSearchables.treatmentButtons,
        // Pump activity
        bolusState = bolusState,
        pumpStatusText = pumpStatusBanner?.text ?: "",
        queueStatusText = pumpQueueStatus,
        isPumpCommunicating = pumpStatusBanner != null,
        onStopBolus = {
            if (config.AAPSCLIENT) {
                clientControlActionDispatcher.stopBolus()
                bolusProgressData.stopPressed()
            } else {
                commandQueue.cancelAllBoluses(null)
            }
        }
    )
}

/**
 * Whether the bottom bar shows the BG source button, which opens the source's own screen: the BG looks flat or doubled,
 * or a CGM driver needs the user ([attention], always null on a client: the master's driver is not its own).
 */
internal fun showBgSourceShortcut(quality: BgQualityCheck.State, attention: CgmAttention?, hasScreen: Boolean): Boolean =
    hasScreen && (quality == BgQualityCheck.State.FLAT || quality == BgQualityCheck.State.DOUBLED || attention != null)
