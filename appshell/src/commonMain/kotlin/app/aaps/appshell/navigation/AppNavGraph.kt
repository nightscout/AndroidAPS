package app.aaps.appshell.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.savedstate.read
import app.aaps.core.data.model.TE
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.constraints.Objectives
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.maintenance.PrefsFileInfo
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PermissionGroup
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginPermissions
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.VisibilityContext
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ScreenMode
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.navigation.LocalPluginNavigationRequest
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.preference.PluginPreferencesScreen
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.compose.preference.holdsSetting
import app.aaps.core.ui.compose.siteRotation.SiteLocationPickerScreen
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.ui.search.SearchableItem
import app.aaps.core.ui.search.SearchableProvider
import app.aaps.plugins.automation.AutomationRuntime
import app.aaps.plugins.configuration.setupwizard.SWDefinition
import app.aaps.plugins.configuration.setupwizard.SetupWizardScreen
import app.aaps.plugins.main.MainStrings
import app.aaps.plugins.sync.nsclientV3.clientcontrol.compose.AuthorizedClientsScreen
import app.aaps.plugins.sync.nsclientV3.clientcontrol.compose.PairWithMasterScreen
import app.aaps.plugins.sync.nsclientV3.clientcontrol.compose.ScanMasterQrScreen
import app.aaps.ui.compose.calibrationDialog.CalibrationDialogScreen
import app.aaps.ui.compose.carbsDialog.CarbsDialogScreen
import app.aaps.ui.compose.careDialog.CareDialogScreen
import app.aaps.ui.compose.configuration.ConfigurationScreen
import app.aaps.ui.compose.configuration.ConfigurationViewModel
import app.aaps.ui.compose.configuration.PluginCategoryScreen
import app.aaps.ui.compose.extendedBolusDialog.ExtendedBolusDialogScreen
import app.aaps.ui.compose.fillDialog.FillDialogScreen
import app.aaps.ui.compose.foodManagement.FoodManagementViewModel
import app.aaps.ui.compose.history.HistoryScreen
import app.aaps.ui.compose.insulinDialog.InsulinDialogScreen
import app.aaps.ui.compose.insulinManagement.InsulinManagementScreen
import app.aaps.ui.compose.insulinManagement.InsulinManagementViewModel
import app.aaps.ui.compose.maintenance.ImportSettingsScreen
import app.aaps.ui.compose.maintenance.ImportSource
import app.aaps.ui.compose.maintenance.ImportViewModel
import app.aaps.ui.compose.overview.chips.ChipsViewModel
import app.aaps.ui.compose.preferences.AllPreferencesScreen
import app.aaps.ui.compose.preferences.PreferenceScreenView
import app.aaps.ui.compose.profileHelper.ProfileHelperScreen
import app.aaps.ui.compose.profileManagement.ProfileActivationScreen
import app.aaps.ui.compose.profileManagement.ProfileEditorScreen
import app.aaps.ui.compose.profileManagement.ProfileManagementScreen
import app.aaps.ui.compose.profileManagement.viewmodels.ProfileEditorViewModel
import app.aaps.ui.compose.profileManagement.viewmodels.ProfileHelperViewModel
import app.aaps.ui.compose.profileManagement.viewmodels.ProfileManagementViewModel
import app.aaps.ui.compose.quickLaunch.QuickLauchConfigScreen
import app.aaps.ui.compose.quickLaunch.QuickLaunchConfigViewModel
import app.aaps.ui.compose.quickWizard.QuickWizardManagementScreen
import app.aaps.ui.compose.quickWizard.viewmodels.QuickWizardManagementViewModel
import app.aaps.ui.compose.runningMode.RunningModeManagementViewModel
import app.aaps.ui.compose.runningMode.RunningModeScreen
import app.aaps.ui.compose.scenes.SceneListScreen
import app.aaps.ui.compose.scenes.wizard.SceneWizardScreen
import app.aaps.ui.compose.siteRotationDialog.SiteRotationManagementScreen
import app.aaps.ui.compose.siteRotationDialog.viewModels.SiteRotationManagementViewModel
import app.aaps.ui.compose.stats.StatsScreen
import app.aaps.ui.compose.stats.viewmodels.StatsViewModel
import app.aaps.ui.compose.tempBasalDialog.TempBasalDialogScreen
import app.aaps.ui.compose.tempTarget.TempTargetManagementScreen
import app.aaps.ui.compose.tempTarget.TempTargetManagementViewModel
import app.aaps.ui.compose.treatmentDialog.TreatmentDialogScreen
import app.aaps.ui.compose.treatments.TreatmentsScreen
import app.aaps.ui.compose.treatments.viewmodels.TreatmentsViewModel
import app.aaps.ui.compose.wizardDialog.WizardDialogScreen
import app.aaps.ui.search.BuiltInSearchables
import kotlinx.coroutines.launch
import kotlin.time.Clock

private const val FOOD_CALCULATOR_CARBS_RESULT = "food_calculator_carbs_result"
private const val FOOD_CALCULATOR_NOTES_RESULT = "food_calculator_notes_result"

/**
 * Safe popBackStack that prevents double-navigation during transitions.
 * Only pops if the current entry is in RESUMED state (fully visible and interactive).
 */
fun NavHostController.safePopBackStack() {
    if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) {
        popBackStack()
    }
}

/**
 * All navigation routes except the Main route.
 * The Main route stays in the Activity because it has many Activity-context-dependent callbacks.
 */
@Suppress("LongMethod")
fun NavGraphBuilder.appNavGraph(
    navController: NavHostController,
    // ViewModels
    insulinManagementViewModel: InsulinManagementViewModel,
    profileManagementViewModel: ProfileManagementViewModel,
    profileEditorViewModel: ProfileEditorViewModel,
    profileHelperViewModel: ProfileHelperViewModel,
    tempTargetManagementViewModel: TempTargetManagementViewModel,
    quickWizardManagementViewModel: QuickWizardManagementViewModel,
    runningModeManagementViewModel: RunningModeManagementViewModel,
    importViewModel: ImportViewModel,
    configurationViewModel: ConfigurationViewModel,
    treatmentsViewModel: TreatmentsViewModel,
    statsViewModel: StatsViewModel,
    siteRotationManagementViewModel: SiteRotationManagementViewModel,
    graphViewModel: app.aaps.ui.compose.overview.graphs.GraphViewModel,
    chipsViewModel: ChipsViewModel,
    // Dependencies
    swDefinition: SWDefinition,
    rxBus: RxBus,
    activePlugin: ActivePlugin,
    pluginPermissions: PluginPermissions,
    automationRuntime: AutomationRuntime,
    preferences: Preferences,
    rh: TextResolver,
    builtInSearchables: BuiltInSearchables,
    configBuilder: ConfigBuilder,
    prefFileList: PrefsFileInfo,
    persistenceLayer: PersistenceLayer,
    visibilityContext: VisibilityContext,
    // Callbacks
    onNavigationRequest: (NavigationRequest, NavHostController) -> Unit,
    onShowDeliveryError: (comment: String, title: TextRef) -> Unit,
    withProtection: (ProtectionCheck.Protection, () -> Unit) -> Unit,
    requestEditModeAuthorization: (onGranted: () -> Unit) -> Unit,
    onRefreshPermissions: () -> Unit,
    onExecuteQuickWizard: (guid: String) -> Unit,
    onRequestDirectoryAccess: () -> Unit,
    onRequestPermission: (PermissionGroup) -> Unit,
    /**
     * The overview, which is the app home screen.
     *
     * A slot rather than another twenty parameters: `OverviewScreen` in `:ui` does the assembly and
     * needs about thirty things, and threading those through here would take this function past
     * sixty parameters for one screen. Each platform builds it once and hands it in.
     *
     * Null leaves `AppRoute.Main` unregistered, which is what a caller that has no overview to show
     * should get - an unresolved route rather than a blank screen.
     */
    overview: (@Composable () -> Unit)? = null,
) {
    // Walked once, here, rather than on every navigation: this builder runs once when the graph is
    // assembled, which is where the Android implementation's `by lazy` field effectively put it.
    val pluginScreenDefs = activePlugin.getPluginsList()
        .mapNotNull { it.getPreferenceScreenContent() as? PreferenceSubScreenDef }

    overview?.let { content ->
        composable(AppRoute.Main.route) { content() }
    }

    composable(
        AppRoute.InsulinManagement.route,
        arguments = listOf(navArgument("mode") { type = NavType.StringType; defaultValue = "EDIT" })
    ) { backStackEntry ->
        val mode = ScreenMode.fromRoute(backStackEntry.stringArg("mode"))
        InsulinManagementScreen(
            viewModel = insulinManagementViewModel,
            initialMode = mode,
            onNavigateBack = { navController.safePopBackStack() },
            onRequestEditMode = {
                requestEditModeAuthorization { insulinManagementViewModel.setScreenMode(ScreenMode.EDIT) }
            }
        )
    }

    composable(
        AppRoute.Profile.route,
        arguments = listOf(navArgument("mode") { type = NavType.StringType; defaultValue = "EDIT" })
    ) { backStackEntry ->
        val mode = ScreenMode.fromRoute(backStackEntry.stringArg("mode"))
        ProfileManagementScreen(
            viewModel = profileManagementViewModel,
            initialMode = mode,
            onNavigateBack = { navController.safePopBackStack() },
            onRequestEditMode = {
                requestEditModeAuthorization { profileManagementViewModel.setScreenMode(ScreenMode.EDIT) }
            },
            onEditProfile = { index ->
                profileEditorViewModel.selectProfile(index)
                navController.navigate(AppRoute.ProfileEditor.createRoute(index))
            },
            onActivateProfile = { index ->
                withProtection(ProtectionCheck.Protection.BOLUS) {
                    navController.navigate(AppRoute.ProfileActivation.createRoute(index))
                }
            },
            onAddProfile = { navController.navigate(AppRoute.ProfileEditorNew.route) },
            onInsulinManager = { navController.navigate(AppRoute.InsulinManagement.createRoute(mode)) }
        )
    }

    composable(
        AppRoute.TempTargetManagement.route,
        arguments = listOf(navArgument("mode") { type = NavType.StringType; defaultValue = "EDIT" })
    ) { backStackEntry ->
        val mode = ScreenMode.fromRoute(backStackEntry.stringArg("mode"))
        TempTargetManagementScreen(
            viewModel = tempTargetManagementViewModel,
            initialMode = mode,
            onNavigateBack = { navController.safePopBackStack() },
            onRequestEditMode = {
                requestEditModeAuthorization { tempTargetManagementViewModel.setScreenMode(ScreenMode.EDIT) }
            }
        )
    }

    composable(
        AppRoute.QuickWizardManagement.route,
        arguments = listOf(navArgument("mode") { type = NavType.StringType; defaultValue = "EDIT" })
    ) { backStackEntry ->
        val mode = ScreenMode.fromRoute(backStackEntry.stringArg("mode"))
        QuickWizardManagementScreen(
            viewModel = quickWizardManagementViewModel,
            initialMode = mode,
            onNavigateBack = { navController.safePopBackStack() },
            onRequestEditMode = {
                requestEditModeAuthorization { quickWizardManagementViewModel.setScreenMode(ScreenMode.EDIT) }
            },
            onExecuteClick = { guid ->
                withProtection(ElementType.QUICK_WIZARD.protection) {
                    onExecuteQuickWizard(guid)
                }
            }
        )
    }

    composable(AppRoute.RunningMode.route) {
        RunningModeScreen(
            viewModel = runningModeManagementViewModel,
            onNavigateBack = { navController.safePopBackStack() }
        )
    }

    composable(
        route = AppRoute.CareDialog.route,
        arguments = listOf(navArgument("eventTypeOrdinal") { type = NavType.IntType })
    ) { backStackEntry ->
        val siteLocation = backStackEntry.savedStateHandle.get<String>("site_location")
        val siteArrow = backStackEntry.savedStateHandle.get<String>("site_arrow")
        val siteResult = if (siteLocation != null || siteArrow != null) Pair(siteLocation, siteArrow) else null

        CareDialogScreen(
            onNavigateBack = { navController.safePopBackStack() },
            onPickSiteLocation = {
                navController.navigate(AppRoute.SiteLocationPicker.createRoute(TE.Type.SENSOR_CHANGE))
            },
            siteLocationResult = siteResult
        )
    }

    composable(
        route = AppRoute.FillDialog.route,
        arguments = listOf(navArgument("preselect") { type = NavType.IntType })
    ) { backStackEntry ->
        val siteLocation = backStackEntry.savedStateHandle.get<String>("site_location")
        val siteArrow = backStackEntry.savedStateHandle.get<String>("site_arrow")
        val siteResult = if (siteLocation != null || siteArrow != null) Pair(siteLocation, siteArrow) else null

        FillDialogScreen(
            fillButtonsDef = builtInSearchables.fillButtons,
            onNavigateBack = { navController.safePopBackStack() },
            // No delivery-error callback: this dialog's failures all land after it has navigated away, so the
            // ViewModel reports them on the app-level dialog bus instead of through a screen-scoped collector.
            onPickSiteLocation = {
                navController.navigate(AppRoute.SiteLocationPicker.createRoute(TE.Type.CANNULA_CHANGE))
            },
            siteLocationResult = siteResult
        )
    }

    composable(route = AppRoute.CarbsDialog.route) { backStackEntry ->
        val foodCarbsResult = backStackEntry.savedStateHandle.getStateFlow<Int?>(
            FOOD_CALCULATOR_CARBS_RESULT,
            null
        )
        CarbsDialogScreen(
            carbsButtonsDef = builtInSearchables.carbsButtons,
            bgInfoState = graphViewModel.bgInfoState,
            iobUiState = chipsViewModel.iobUiState,
            cobUiState = chipsViewModel.cobUiState,
            onNavigateBack = { navController.safePopBackStack() },
            onNavigateToFood = { navController.navigate(AppRoute.FoodManagement.route) },
            foodCarbsResult = foodCarbsResult,
            onFoodCarbsResultConsumed = {
                backStackEntry.savedStateHandle[FOOD_CALCULATOR_CARBS_RESULT] = null
            },
            onShowDeliveryError = { comment ->
                onShowDeliveryError(comment, CoreUiStrings.treatmentdeliveryerror)
            }
        )
    }

    composable(route = AppRoute.InsulinDialog.route) {
        InsulinDialogScreen(
            insulinButtonsDef = builtInSearchables.insulinButtons,
            bgInfoState = graphViewModel.bgInfoState,
            iobUiState = chipsViewModel.iobUiState,
            cobUiState = chipsViewModel.cobUiState,
            onNavigateBack = { navController.safePopBackStack() },
            onShowDeliveryError = { comment ->
                onShowDeliveryError(comment, CoreUiStrings.treatmentdeliveryerror)
            }
        )
    }

    composable(route = AppRoute.TreatmentDialog.route) {
        TreatmentDialogScreen(
            bgInfoState = graphViewModel.bgInfoState,
            iobUiState = chipsViewModel.iobUiState,
            cobUiState = chipsViewModel.cobUiState,
            onNavigateBack = { navController.safePopBackStack() },
            onShowDeliveryError = { comment ->
                onShowDeliveryError(comment, CoreUiStrings.treatmentdeliveryerror)
            }
        )
    }

    composable(route = AppRoute.CalibrationDialog.route) {
        CalibrationDialogScreen(
            onNavigateBack = { navController.safePopBackStack() }
        )
    }

    composable(route = AppRoute.TempBasalDialog.route) {
        TempBasalDialogScreen(
            onNavigateBack = { navController.safePopBackStack() },
            onShowDeliveryError = { comment ->
                onShowDeliveryError(comment, CoreUiStrings.temp_basal_delivery_error)
            }
        )
    }

    composable(route = AppRoute.ExtendedBolusDialog.route) {
        ExtendedBolusDialogScreen(
            onNavigateBack = { navController.safePopBackStack() },
            onShowDeliveryError = { comment ->
                onShowDeliveryError(comment, CoreUiStrings.treatmentdeliveryerror)
            }
        )
    }

    composable(
        route = AppRoute.WizardDialog.route,
        arguments = listOf(
            navArgument("carbs") {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            },
            navArgument("notes") {
                type = NavType.StringType
                nullable = true
                defaultValue = null
            }
        )
    ) { backStackEntry ->
        val foodCarbsResult = backStackEntry.savedStateHandle.getStateFlow<Int?>(
            FOOD_CALCULATOR_CARBS_RESULT,
            null
        )
        val foodNotesResult = backStackEntry.savedStateHandle.getStateFlow<String?>(
            FOOD_CALCULATOR_NOTES_RESULT,
            null
        )
        WizardDialogScreen(
            wizardSettingsDef = builtInSearchables.wizardSettings,
            onNavigateBack = { navController.safePopBackStack() },
            onNavigateToFood = { navController.navigate(AppRoute.FoodManagement.route) },
            foodCarbsResult = foodCarbsResult,
            foodNotesResult = foodNotesResult,
            onFoodCalculatorResultConsumed = {
                backStackEntry.savedStateHandle[FOOD_CALCULATOR_CARBS_RESULT] = null
                backStackEntry.savedStateHandle[FOOD_CALCULATOR_NOTES_RESULT] = null
            }
        )
    }

    composable(
        route = AppRoute.ImportSettings.route,
        arguments = listOf(navArgument("source") { type = NavType.StringType })
    ) { backStackEntry ->
        val source = try {
            ImportSource.valueOf(backStackEntry.stringArg("source") ?: "LOCAL")
        } catch (_: IllegalArgumentException) {
            ImportSource.LOCAL
        }
        LaunchedEffect(source) { importViewModel.startImport(source) }
        ImportSettingsScreen(
            viewModel = importViewModel,
            prefFileList = prefFileList,
            rxBus = rxBus,
            onClose = { navController.safePopBackStack() },
            // The import marks the wizard processed (prepareImportedSettings): the imported settings replace
            // it. Going back into it restarted it at Welcome after the import's UI rebuild, and the user had
            // to skip 18 steps that would now change what was just restored. So it goes too, as in 3.x, where
            // the import restarted the app and the wizard did not open again.
            onApplied = {
                if (navController.previousBackStackEntry?.destination?.route == AppRoute.SetupWizard.route)
                    navController.popBackStack(AppRoute.SetupWizard.route, inclusive = true)
                else navController.safePopBackStack()
            }
        )
    }

    composable(
        route = AppRoute.ProfileActivation.route,
        arguments = listOf(navArgument("profileIndex") { type = NavType.IntType })
    ) { backStackEntry ->
        val profileIndex = backStackEntry.intArg("profileIndex", 0)
        val profileName = profileManagementViewModel.uiState.value.profileNames.getOrNull(profileIndex) ?: ""
        val reuseValues = profileManagementViewModel.getReuseValues()
        val coroutineScope = rememberCoroutineScope()
        // Resolving "is an insulin in force?" is suspending, so the screen starts with no picker and gains
        // one only if the answer comes back empty-handed (first-ever switch).
        val insulinChoice by produceState(
            initialValue = ProfileManagementViewModel.InsulinChoice(emptyList(), null),
            key1 = profileIndex
        ) { value = profileManagementViewModel.insulinChoice() }

        ProfileActivationScreen(
            profileName = profileName,
            currentPercentage = reuseValues?.first ?: 100,
            currentTimeshiftHours = reuseValues?.second ?: 0,
            hasReuseValues = reuseValues != null,
            showNotesField = preferences.get(BooleanKey.OverviewShowNotesInDialogs),
            initialTimestamp = profileManagementViewModel.dateUtil.nowWithoutMilliseconds(),
            rh = rh,
            onNavigateBack = { navController.safePopBackStack() },
            checkPumpCompatible = { percentage -> profileManagementViewModel.isPumpCompatible(profileIndex, percentage) },
            insulinChoices = insulinChoice.choices,
            preselectedInsulin = insulinChoice.preselected,
            onActivate = { duration, percentage, timeshift, withTT, notes, timestamp, timeChanged, iCfg ->
                coroutineScope.launch {
                    profileManagementViewModel.activateProfile(
                        profileIndex = profileIndex,
                        durationMinutes = duration,
                        percentage = percentage,
                        timeshiftHours = timeshift,
                        withTT = withTT,
                        notes = notes,
                        timestamp = timestamp,
                        timeChanged = timeChanged,
                        iCfg = iCfg,
                        // Close only AFTER the user confirms and the switch actually commits (not when the confirm
                        // dialog is merely shown). Opened from Profile management, inclusive = true pops that screen
                        // too so we land on whatever opened it (e.g. Overview). Opened from the setup wizard there is
                        // no Profile route on the stack at all — that call then pops nothing and returns false, which
                        // used to leave this screen sitting open after a successful first-ever switch. Fall back to
                        // popping this destination by its own route (not lifecycle-dependent, unlike safePopBackStack).
                        onSuccess = {
                            if (!navController.popBackStack(AppRoute.Profile.route, inclusive = true))
                                navController.popBackStack(AppRoute.ProfileActivation.route, inclusive = true)
                        }
                    )
                }
            }
        )
    }

    composable(
        route = AppRoute.ProfileEditor.route,
        arguments = listOf(navArgument("profileIndex") { type = NavType.IntType })
    ) { backStackEntry ->
        val profileIndex = backStackEntry.intArg("profileIndex", 0)
        val initialized = rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (!initialized.value) {
                profileEditorViewModel.selectProfile(profileIndex)
                initialized.value = true
            }
        }
        ProfileEditorScreen(
            viewModel = profileEditorViewModel,
            onBackClick = { navController.safePopBackStack() }
        )
    }

    composable(AppRoute.ProfileEditorNew.route) {
        val initialized = rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (!initialized.value) {
                profileEditorViewModel.startNewProfileDraft()
                initialized.value = true
            }
        }
        ProfileEditorScreen(
            viewModel = profileEditorViewModel,
            onBackClick = { navController.safePopBackStack() }
        )
    }

    composable(AppRoute.Treatments.route) {
        TreatmentsScreen(
            viewModel = treatmentsViewModel,
            onNavigateBack = { navController.safePopBackStack() }
        )
    }

    composable(AppRoute.Stats.route) {
        StatsScreen(
            viewModel = statsViewModel,
            onNavigateBack = { navController.safePopBackStack() }
        )
    }

    composable(AppRoute.ProfileHelper.route) {
        ProfileHelperScreen(
            viewModel = profileHelperViewModel,
            onBackClick = { navController.safePopBackStack() }
        )
    }

    composable(AppRoute.HistoryBrowser.route) {
        HistoryScreen(
            title = stringResource(MainStrings.nav_history_browser),
            onNavigateBack = { navController.safePopBackStack() }
        )
    }

    // The Simple mode banner of a settings screen opens the switch in General.
    val openSimpleMode = {
        navController.navigate(
            AppRoute.PreferenceScreen.createRoute(builtInSearchables.general.key, BooleanKey.GeneralSimpleMode.key)
        )
    }

    composable(AppRoute.Preferences.route) {
        AllPreferencesScreen(
            activePlugin = activePlugin,
            rh = rh,
            builtInSearchables = builtInSearchables,
            configBuilder = configBuilder,
            onBackClick = { navController.safePopBackStack() },
            onOpenSimpleMode = openSimpleMode
        )
    }

    composable(
        route = AppRoute.PluginContent.route,
        arguments = listOf(navArgument("pluginIndex") { type = NavType.IntType })
    ) { backStackEntry ->
        val pluginIndex = backStackEntry.intArg("pluginIndex", -1)
        val plugin = activePlugin.getPluginsList().getOrNull(pluginIndex)
        val composeContent = plugin?.getComposeContent()
        if (plugin != null && composeContent is ComposablePluginContent) {
            PluginContentRoute(
                navController = navController,
                plugin = plugin,
                composeContent = composeContent,
                onNavigationRequest = onNavigationRequest,
            )
        } else {
            NavigationErrorFallback(
                rxBus = rxBus,
                message = stringResource(CoreUiStrings.navigation_error_screen_not_found),
                onDismiss = { navController.safePopBackStack() }
            )
        }
    }

    composable(AppRoute.QuickLaunchConfig.route) {
        val quickLaunchConfigViewModel: QuickLaunchConfigViewModel = metroViewModel()
        QuickLauchConfigScreen(
            viewModel = quickLaunchConfigViewModel,
            onNavigateBack = { navController.safePopBackStack() }
        )
    }

    composable(AppRoute.AutomationList.route) {
        // remember so the content wrapper isn't re-allocated on every recomposition of the route.
        val automationContent = remember { automationRuntime.composeContent() }
        AutomationContentRoute(
            navController = navController,
            composeContent = automationContent,
            withProtection = withProtection,
        )
    }

    composable(
        AppRoute.SceneList.route,
        arguments = listOf(navArgument("mode") { type = NavType.StringType; defaultValue = "EDIT" })
    ) { backStackEntry ->
        val mode = ScreenMode.fromRoute(backStackEntry.stringArg("mode"))
        SceneListScreen(
            initialMode = mode,
            onRequestEditMode = requestEditModeAuthorization,
            onNavigateToWizard = {
                navController.navigate(AppRoute.SceneWizard.createRoute())
            },
            onNavigateToEditor = { sceneId ->
                navController.navigate(AppRoute.SceneWizard.createRoute(sceneId))
            },
            onNavigateBack = { navController.popBackStack() }
        )
    }

    composable(AppRoute.AuthorizedClients.route) {
        AuthorizedClientsScreen(
            onNavigateBack = { navController.popBackStack() }
        )
    }

    // Opened from the setup wizard, a pairing (or a used QR code) finishes the wizard: the steps after it would only
    // show what it did. Marked processed like the wizard's own Finish, and back to the screen under the wizard.
    val finishSetupWizard: () -> Unit = {
        preferences.put(BooleanNonKey.GeneralSetupWizardProcessed, true)
        navController.popBackStack(AppRoute.SetupWizard.route, inclusive = true)
    }
    val goBack: () -> Unit = { navController.popBackStack() }

    composable(
        AppRoute.PairWithMaster.route,
        arguments = listOf(navArgument("wizard") { type = NavType.BoolType; defaultValue = false })
    ) { backStackEntry ->
        val fromSetupWizard = backStackEntry.booleanArg("wizard")
        PairWithMasterScreen(
            onNavigateBack = goBack,
            onPaired = if (fromSetupWizard) finishSetupWizard else goBack,
            onScanQr = { navController.navigate(AppRoute.ScanMasterQr.createRoute(fromSetupWizard)) }
        )
    }

    composable(
        AppRoute.ScanMasterQr.route,
        arguments = listOf(navArgument("wizard") { type = NavType.BoolType; defaultValue = false })
    ) { backStackEntry ->
        val fromSetupWizard = backStackEntry.booleanArg("wizard")
        ScanMasterQrScreen(
            onNavigateBack = goBack,
            onDone = if (fromSetupWizard) finishSetupWizard else goBack
        )
    }

    composable(AppRoute.SceneWizard.route) {
        SceneWizardScreen(
            onFinished = { navController.popBackStack() },
            onCancel = { navController.popBackStack() }
        )
    }

    composable(AppRoute.Configuration.route) {
        val configState by configurationViewModel.uiState.collectAsStateWithLifecycle()
        ConfigurationScreen(
            categories = configState.categories,
            hardwarePumpConfirmation = configState.hardwarePumpConfirmation,
            onNavigateBack = { navController.safePopBackStack() },
            onNavigate = { request -> onNavigationRequest(request, navController) },
            onConfirmHardwarePump = {
                configurationViewModel.confirmHardwarePumpSwitch()
                onRefreshPermissions()
            },
            onDismissHardwarePump = { configurationViewModel.dismissHardwarePumpDialog() }
        )
    }

    composable(
        AppRoute.PluginCategory.route,
        arguments = listOf(navArgument("typeOrdinal") { type = NavType.IntType })
    ) { backStackEntry ->
        val typeOrdinal = backStackEntry.intArgOrNull("typeOrdinal") ?: return@composable
        val configState by configurationViewModel.uiState.collectAsStateWithLifecycle()
        val category = configState.categories.find { it.type.ordinal == typeOrdinal }
        PluginCategoryScreen(
            category = category,
            hardwarePumpConfirmation = configState.hardwarePumpConfirmation,
            pluginSwitchConfirmation = configState.pluginSwitchConfirmation,
            onNavigateBack = { navController.safePopBackStack() },
            onNavigate = { request -> onNavigationRequest(request, navController) },
            onPluginEnableToggle = { pluginId, type, enabled ->
                configurationViewModel.togglePluginEnabled(pluginId, type, enabled)
                onRefreshPermissions()
            },
            onConfirmHardwarePump = {
                configurationViewModel.confirmHardwarePumpSwitch()
                onRefreshPermissions()
            },
            onDismissHardwarePump = { configurationViewModel.dismissHardwarePumpDialog() },
            onConfirmPluginSwitch = {
                configurationViewModel.confirmPluginSwitch()
                onRefreshPermissions()
            },
            onDismissPluginSwitch = { configurationViewModel.dismissPluginSwitchDialog() }
        )
    }

    composable(AppRoute.PluginPreferences.route) { backStackEntry ->
        val pluginKey = backStackEntry.stringArg("pluginKey")
        val plugin = activePlugin.getPluginsList().find {
            it::class.simpleName == pluginKey
        }
        if (plugin != null) {
            PluginPreferencesScreen(
                plugin = plugin,
                visibilityContext = visibilityContext,
                onBackClick = { navController.safePopBackStack() },
                onOpenSimpleMode = openSimpleMode
            )
        } else {
            NavigationErrorFallback(
                rxBus = rxBus,
                message = stringResource(CoreUiStrings.navigation_error_screen_not_found),
                onDismiss = { navController.safePopBackStack() }
            )
        }
    }

    composable(AppRoute.PreferenceScreen.route) { backStackEntry ->
        val screenKey = backStackEntry.stringArg("screenKey")
        val highlightKey = backStackEntry.stringArg("highlightKey")
        val screenDef = screenKey?.let { key -> findPreferenceScreen(key, builtInSearchables, pluginScreenDefs) }
        if (screenDef != null) {
            PreferenceScreenView(
                screenDef = screenDef,
                highlightKey = highlightKey,
                onBackClick = { navController.safePopBackStack() },
                // No link on the screen that holds the switch: it would open this screen again.
                onOpenSimpleMode = openSimpleMode.takeUnless { screenDef.holdsSetting(BooleanKey.GeneralSimpleMode.key) }
            )
        } else {
            NavigationErrorFallback(
                rxBus = rxBus,
                message = stringResource(CoreUiStrings.navigation_error_screen_not_found),
                onDismiss = { navController.safePopBackStack() }
            )
        }
    }

    composable(
        AppRoute.SiteLocationPicker.route,
        arguments = listOf(navArgument("siteTypeOrdinal") { type = NavType.IntType })
    ) { backStackEntry ->
        val siteTypeOrdinal = backStackEntry.intArg("siteTypeOrdinal", 0)
        val siteType = TE.Type.entries[siteTypeOrdinal]
        val entries by produceState(initialValue = emptyList()) {
            value = persistenceLayer.getTherapyEventDataFromTime(
                Clock.System.now().toEpochMilliseconds() - T.days(45).msecs(), false
            ).filter { it.type == TE.Type.CANNULA_CHANGE || it.type == TE.Type.SENSOR_CHANGE }
        }
        SiteLocationPickerScreen(
            siteType = siteType,
            bodyType = app.aaps.core.ui.compose.siteRotation.BodyType.fromPref(
                preferences.get(IntKey.SiteRotationUserProfile)
            ),
            onClose = { navController.safePopBackStack() },
            onLocationConfirmed = { location, arrow ->
                navController.previousBackStackEntry?.savedStateHandle?.apply {
                    set("site_location", location.name)
                    set("site_arrow", arrow.name)
                }
                navController.safePopBackStack()
            },
            entries = entries
        )
    }

    composable(AppRoute.FoodManagement.route) {
        val foodManagementViewModel: FoodManagementViewModel = metroViewModel()
        app.aaps.ui.compose.foodManagement.FoodManagementScreen(
            viewModel = foodManagementViewModel,
            onNavigateBack = { navController.safePopBackStack() },
            onNavigateToWizard = { carbs, name ->
                withProtection(ProtectionCheck.Protection.BOLUS) {
                    val previousEntry = navController.previousBackStackEntry
                    when (previousEntry?.destination?.route) {
                        AppRoute.WizardDialog.route -> {
                            previousEntry.savedStateHandle[FOOD_CALCULATOR_CARBS_RESULT] = carbs
                            previousEntry.savedStateHandle[FOOD_CALCULATOR_NOTES_RESULT] = name
                            navController.popBackStack()
                        }

                        AppRoute.CarbsDialog.route -> {
                            previousEntry.savedStateHandle[FOOD_CALCULATOR_CARBS_RESULT] = carbs
                            navController.popBackStack()
                        }

                        else -> navController.navigate(
                            AppRoute.WizardDialog.createRoute(carbs = carbs, notes = name)
                        ) {
                            popUpTo(AppRoute.FoodManagement.route) { inclusive = true }
                        }
                    }
                }
            }
        )
    }

    composable(AppRoute.SiteRotationManagement.route) {
        SiteRotationManagementScreen(
            viewModel = siteRotationManagementViewModel,
            onClose = { navController.safePopBackStack() },
            siteRotationDef = builtInSearchables.siteRotation
        )
    }

    composable(AppRoute.SetupWizard.route) {
        SetupWizardScreen(
            swDefinition = swDefinition,
            onFinish = {
                preferences.put(BooleanNonKey.GeneralSetupWizardProcessed, true)
                navController.safePopBackStack()
            },
            // Closing counts as processed, the same as finishing. The flag is "processed", not
            // "completed": its only job is to decide whether the app opens the wizard by itself on
            // start. Leaving it unset meant anyone who closed the wizard met it again on every
            // launch, and on a client there was no way out - the last page is the patient name,
            // which is not skippable, so with no name typed the Finish button is never drawn at
            // all. This is only reached from the exit dialog's confirm, so it is a deliberate
            // close, and the wizard stays reachable from the menu.
            onBack = {
                preferences.put(BooleanNonKey.GeneralSetupWizardProcessed, true)
                navController.safePopBackStack()
            },
            onImportSettings = { navController.navigate(AppRoute.ImportSettings.createRoute("LOCAL")) },
            onPluginPreferences = { pluginId -> navController.navigate(AppRoute.PluginPreferences.createRoute(pluginId)) },
            onPluginOpen = { pluginId -> onNavigationRequest(NavigationRequest.Plugin(pluginId), navController) },
            onSetMasterPassword = { navController.navigate(AppRoute.PreferenceScreen.createRoute("protection", StringKey.ProtectionMasterPassword.key)) },
            onManageInsulin = { navController.navigate(AppRoute.InsulinManagement.createRoute()) },
            onManageProfile = { navController.navigate(AppRoute.Profile.createRoute()) },
            onProfileSwitch = { navController.navigate(AppRoute.ProfileActivation.createRoute(0)) },
            onOpenAuthorizedClients = { navController.navigate(AppRoute.AuthorizedClients.route) },
            onPairWithMaster = { navController.navigate(AppRoute.PairWithMaster.createRoute(fromSetupWizard = true)) },
            onScanMasterQr = { navController.navigate(AppRoute.ScanMasterQr.createRoute(fromSetupWizard = true)) },
            onRunObjectives = {
                val index = activePlugin.getPluginsList().indexOfFirst { it is Objectives }
                if (index >= 0) navController.navigate(AppRoute.PluginContent.createRoute(index))
            },
            onRequestDirectoryAccess = onRequestDirectoryAccess,
            onRequestPermission = onRequestPermission,
            permissionItems = {
                val allGroups = pluginPermissions.collectAllPermissions()
                val missingGroups = pluginPermissions.collectMissingPermissions()
                val missingSets = missingGroups.map { it.permissions.toSet() }.toSet()
                allGroups.map { group -> group to (group.permissions.toSet() !in missingSets) }
            },
            isDirectoryAccessGranted = { prefFileList.isDirectoryAccessGranted() },
            rxBus = rxBus
        )
    }
}

/**
 * Shows the main screen of a plugin, with a toolbar that the plugin can replace.
 *
 * `openSettings` is the only way to the plugin's settings. The default toolbar button and the
 * `onSettings` of the plugin screen both use it, so they cannot disagree. It is null when the plugin
 * has no preference screen ([PluginBase.hasPreferences]). Then the screen shows no settings button.
 */
@Composable
internal fun PluginContentRoute(
    navController: NavHostController,
    plugin: PluginBase,
    composeContent: ComposablePluginContent,
    onNavigationRequest: (NavigationRequest, NavHostController) -> Unit,
) {
    val openSettings: (() -> Unit)? = remember(plugin, navController, onNavigationRequest) {
        if (plugin.hasPreferences()) {
            {
                onNavigationRequest(
                    NavigationRequest.PluginPreferences(plugin::class.simpleName.orEmpty()),
                    navController
                )
            }
        } else null
    }
    val navigateBack: @Composable () -> Unit = {
        IconButton(onClick = { navController.safePopBackStack() }) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(CoreUiStrings.back)
            )
        }
    }
    val settingsAction: @Composable RowScope.() -> Unit = {
        openSettings?.let { action ->
            IconButton(onClick = action) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = stringResource(CoreUiStrings.settings)
                )
            }
        }
    }
    var toolbarConfig by remember {
        mutableStateOf(
            ToolbarConfig(
                title = plugin.name,
                navigationIcon = navigateBack,
                actions = settingsAction
            )
        )
    }
    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text(toolbarConfig.title) },
                navigationIcon = { toolbarConfig.navigationIcon() },
                actions = { toolbarConfig.actions(this) }
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // remember so the lambda identity stays stable across recompositions —
            // otherwise CompositionLocalProvider invalidates every consumer in the subtree
            // on every PluginContentRoute recomposition.
            val navigationRequestLambda = remember(onNavigationRequest, navController) {
                { request: NavigationRequest -> onNavigationRequest(request, navController) }
            }
            CompositionLocalProvider(LocalPluginNavigationRequest provides navigationRequestLambda) {
                composeContent.Render(
                    setToolbarConfig = { config -> toolbarConfig = config },
                    onNavigateBack = { navController.safePopBackStack() },
                    onSettings = openSettings
                )
            }
        }
    }
}

/**
 * Fallback for routes whose navigation target cannot be resolved (unknown preference key, missing
 * plugin index, …). Replaces the previous behavior where such routes rendered nothing, leaving the
 * user on a blank, stuck screen: posts an error snackbar via [rxBus] and immediately pops back so
 * the dead route never stays on screen.
 */
@Composable
private fun NavigationErrorFallback(
    rxBus: RxBus,
    message: String,
    onDismiss: () -> Unit
) {
    LaunchedEffect(Unit) {
        rxBus.send(EventShowSnackbar(message, EventShowSnackbar.Type.Error))
        onDismiss()
    }
}

/**
 * Host for the standalone Automation screen — mirrors [PluginContentRoute] but sources its content
 * from [AutomationRuntime.composeContent] instead of a plugin, and opens the settings subscreen via
 * the generic [AppRoute.PreferenceScreen] route. Automation does not use `LocalPluginNavigationRequest`.
 */
@Composable
private fun AutomationContentRoute(
    navController: NavHostController,
    composeContent: ComposablePluginContent,
    withProtection: (ProtectionCheck.Protection, () -> Unit) -> Unit,
) {
    val openSettings = {
        withProtection(ElementType.SETTINGS.protection) {
            navController.navigate(AppRoute.PreferenceScreen.createRoute("automation_settings"))
        }
    }
    val navigateBack: @Composable () -> Unit = {
        IconButton(onClick = { navController.safePopBackStack() }) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(CoreUiStrings.back)
            )
        }
    }
    val settingsAction: @Composable RowScope.() -> Unit = {
        IconButton(onClick = openSettings) {
            Icon(
                Icons.Filled.Settings,
                contentDescription = stringResource(CoreUiStrings.settings)
            )
        }
    }
    val title = stringResource(CoreUiStrings.automation)
    var toolbarConfig by remember {
        mutableStateOf(
            ToolbarConfig(
                title = title,
                navigationIcon = navigateBack,
                actions = settingsAction
            )
        )
    }
    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text(toolbarConfig.title) },
                navigationIcon = { toolbarConfig.navigationIcon() },
                actions = { toolbarConfig.actions(this) }
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            composeContent.Render(
                setToolbarConfig = { config -> toolbarConfig = config },
                onNavigateBack = { navController.safePopBackStack() },
                onSettings = openSettings
            )
        }
    }
}

// `NavBackStackEntry.arguments` is a `Bundle` on Android but a `SavedState` in multiplatform
// navigation, and only the SavedState API exists in shared code. These two keep the call sites
// reading the way they did.
private fun NavBackStackEntry.stringArg(key: String): String? =
    arguments?.read { if (contains(key)) getStringOrNull(key) else null }

private fun NavBackStackEntry.booleanArg(key: String): Boolean =
    arguments?.read { if (contains(key)) getBoolean(key) else false } ?: false

private fun NavBackStackEntry.intArg(key: String, default: Int): Int =
    arguments?.read { if (contains(key)) getInt(key) else default } ?: default

/** Null when the argument is absent, for routes that cannot render without it. */
private fun NavBackStackEntry.intArgOrNull(key: String): Int? =
    arguments?.read { if (contains(key)) getInt(key) else null }

/**
 * The preference screen registered under [key], or null when nothing claims it.
 *
 * This used to be a parameter of [appNavGraph], implemented in `ComposeMainActivity` and passed as
 * `findScreenDef = { null }` by **both** the iOS and the desktop shells. Every `PreferenceScreen`
 * route therefore fell through to the navigation-error fallback on those two platforms - "Screen
 * could not be opened (not available in this configuration)" - which is what a user saw when they
 * pressed *Set* for the master password in the setup wizard. Nothing about it was to do with
 * passwords: `onSetMasterPassword` is an ordinary navigation to `PreferenceScreen("protection")`, so
 * every jump to a preference screen failed the same way, from search results and element navigation
 * as well as from the wizard.
 *
 * It is computed here rather than passed in because `appNavGraph` already receives both things it
 * needs, so the parameter could only ever be wrong. Nothing in it is platform specific:
 * [BuiltInSearchables] and [ActivePlugin] are on all three graphs, and `PreferenceSubScreenDef` and
 * `SearchableItem` are both in `core/ui` commonMain.
 *
 * Built-in screens are searched before plugin ones, matching the order the Android implementation
 * used - `"protection"` is a built-in, declared in `BuiltInSearchables`.
 */
internal fun findPreferenceScreen(
    key: String,
    builtInSearchables: SearchableProvider,
    pluginScreenDefs: List<PreferenceSubScreenDef>
): PreferenceSubScreenDef? {
    builtInSearchables.getSearchableItems().forEach { item ->
        if (item is SearchableItem.Category) {
            if (item.screenDef.key == key) return item.screenDef
            findNestedPreferenceScreen(item.screenDef, key)?.let { return it }
        }
    }
    for (content in pluginScreenDefs) {
        if (content.key == key) return content
        findNestedPreferenceScreen(content, key)?.let { return it }
    }
    return null
}

/**
 * A sub-screen of [screen], at any depth.
 *
 * Preference screens nest, and a key may name a screen several levels down - so matching only the
 * top level would report a screen that exists as missing.
 */
internal fun findNestedPreferenceScreen(screen: PreferenceSubScreenDef, key: String): PreferenceSubScreenDef? {
    for (item in screen.items) {
        if (item is PreferenceSubScreenDef) {
            if (item.key == key) return item
            findNestedPreferenceScreen(item, key)?.let { return it }
        }
    }
    return null
}
