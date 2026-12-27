package app.aaps.appshell.navigation

import androidx.navigation.NavController
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.PatchPump
import app.aaps.core.interfaces.protection.ProtectionResult
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.keys.StringKey
import app.aaps.core.ui.compose.ScreenMode
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.search.SearchableItem
import app.aaps.ui.compose.careDialog.CareportalEventType
import app.aaps.ui.compose.fillDialog.FillPreselect
import app.aaps.ui.compose.main.MainViewModel
import app.aaps.ui.compose.quickLaunch.QuickLaunchAction
import app.aaps.ui.keys.UiIntentKey
import app.aaps.ui.search.SearchIndexEntry

/**
 * Where a tap in the drawer, the toolbar or a search result actually goes.
 *
 * This was inline in `ComposeMainActivity` and nothing in it was Android: it is a mapping from
 * [ElementType] to a route, plus the protection check that has to pass first. Leaving it there meant
 * every other platform had a drawer whose items did nothing - which is exactly what desktop showed
 * the moment the overview was hosted there.
 *
 * Two things genuinely are platform specific and are passed in: launching another app for a CGM, and
 * closing the app. Everything else is shared.
 *
 * @param onOpenCgmApp opens the first of these packages that is installed (a vendor app has several, for
 *   regions and units). Android only; elsewhere there is no app to open, and the caller should say so rather
 *   than doing nothing quietly.
 * @param onExit closes the window or activity. Called **before** `configBuilder.exitApp`, which is
 *   what the phone did: the UI goes first, then the app records the exit and stops the process.
 */
@Suppress("LongParameterList")
class ElementNavigator(
    val navController: NavController,
    val mainViewModel: MainViewModel,
    val activePlugin: ActivePlugin,
    val protectionCheck: ProtectionCheck,
    private val configBuilder: ConfigBuilder,
    private val onOpenCgmApp: (packages: List<String>) -> Unit,
    private val onExit: () -> Unit,
    val onRequestDirectoryAccess: () -> Unit,
    val onOpenUrl: (url: String) -> Unit
) {

    /** Where a tap in the drawer, a search result or a quick launch tile goes. */
    fun handleNavigationRequest(request: NavigationRequest) {
        when (request) {
            is NavigationRequest.Element           -> navigateProtected(request.type)

            is NavigationRequest.QuickWizard       -> guarded(ElementType.QUICK_WIZARD.protection) {
                mainViewModel.executeQuickWizard(request.guid)
            }

            is NavigationRequest.Plugin            -> {
                val plugin = activePlugin.getPluginsList()
                    .find { it::class.simpleName == request.className } ?: return
                openPlugin(plugin, navController, activePlugin)
            }

            is NavigationRequest.PluginPreferences -> guarded(ElementType.SETTINGS.protection) {
                navController.navigate(AppRoute.PluginPreferences.createRoute(request.pluginKey))
            }

            // Switching a plugin is a settings change, so the password is asked here, where the
            // switching happens. The Configuration list opens without it.
            is NavigationRequest.PluginCategory    -> guarded(ElementType.SETTINGS.protection) {
                navController.navigate(AppRoute.PluginCategory.createRoute(request.type.ordinal))
            }
        }
    }

    /**
     * Asks for authorization when the element needs it, then navigates.
     *
     * The granted level decides the mode: anything at or above "preferences" opens a management screen
     * for editing, anything less opens it read only. That is why the level is carried through rather
     * than just a yes or no.
     */
    @Suppress("LongParameterList")
    private fun navigateProtected(elementType: ElementType) {
        fun go(mode: ScreenMode) = navigateToElement(elementType, mode)

        val minLevel = elementType.protection
        if (minLevel == ProtectionCheck.Protection.NONE) {
            go(ScreenMode.EDIT)
            return
        }
        protectionCheck.requestAuthorization(minLevel) { result ->
            result.grantedLevel?.let { granted ->
                val mode = if (granted.level >= ProtectionCheck.Protection.PREFERENCES.level) ScreenMode.EDIT else ScreenMode.PLAY
                go(mode)
            }
        }
    }

    /** Runs [action] once the protection level is granted, or straight away when none is needed. */
    fun guarded(protection: ProtectionCheck.Protection, action: () -> Unit) {
        when (protection) {
            ProtectionCheck.Protection.NONE        -> action()
            ProtectionCheck.Protection.BOLUS,
            ProtectionCheck.Protection.APPLICATION,
            ProtectionCheck.Protection.MASTER,
            ProtectionCheck.Protection.PREFERENCES -> protectionCheck.requestProtection(protection) { result ->
                if (result == ProtectionResult.GRANTED) action()
            }
        }
    }

    @Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
    private fun navigateToElement(elementType: ElementType, mode: ScreenMode) {
        when (elementType) {
            // Navigation screens (drawer)
            ElementType.TREATMENTS              -> navController.navigate(AppRoute.Treatments.route)
            ElementType.STATISTICS,
            ElementType.TDD_CYCLE_PATTERN       -> navController.navigate(AppRoute.Stats.route)

            ElementType.PROFILE_HELPER          -> navController.navigate(AppRoute.ProfileHelper.route)
            ElementType.HISTORY_BROWSER         -> navController.navigate(AppRoute.HistoryBrowser.route)
            ElementType.SETUP_WIZARD            -> navController.navigate(AppRoute.SetupWizard.route)
            ElementType.MAINTENANCE             -> mainViewModel.setShowMaintenanceSheet(true)
            ElementType.CONFIGURATION           -> navController.navigate(AppRoute.Configuration.route)
            ElementType.ABOUT                   -> mainViewModel.setShowAboutDialog(true)

            // Management screens - mode determined by granted auth level
            ElementType.INSULIN_MANAGEMENT      -> navController.navigate(AppRoute.InsulinManagement.createRoute(mode))
            ElementType.PROFILE_MANAGEMENT      -> navController.navigate(AppRoute.Profile.createRoute(mode))
            ElementType.TEMP_TARGET_MANAGEMENT  -> navController.navigate(AppRoute.TempTargetManagement.createRoute(mode))
            ElementType.QUICK_WIZARD_MANAGEMENT -> navController.navigate(AppRoute.QuickWizardManagement.createRoute(mode))
            ElementType.FOOD_MANAGEMENT         -> navController.navigate(AppRoute.FoodManagement.route)
            ElementType.RUNNING_MODE            -> navController.navigate(AppRoute.RunningMode.route)
            ElementType.SCENE_MANAGEMENT        -> navController.navigate(AppRoute.SceneList.createRoute(mode))
            ElementType.AUTOMATION_MANAGEMENT   -> navController.navigate(AppRoute.AutomationList.route)
            ElementType.AUTHORIZED_CLIENTS      -> navController.navigate(AppRoute.AuthorizedClients.route)
            ElementType.PAIR_WITH_MASTER        -> navController.navigate(AppRoute.PairWithMaster.createRoute())
            ElementType.QUICK_LAUNCH_CONFIG     -> navController.navigate(AppRoute.QuickLaunchConfig.route)

            // Treatment dialogs
            ElementType.CARBS                   -> navController.navigate(AppRoute.CarbsDialog.route)
            ElementType.INSULIN                 -> navController.navigate(AppRoute.InsulinDialog.route)
            ElementType.TREATMENT               -> navController.navigate(AppRoute.TreatmentDialog.route)
            ElementType.FILL                    -> navController.navigate(AppRoute.FillDialog.createRoute(FillPreselect.CARTRIDGE_CHANGE.ordinal))
            ElementType.CANNULA_CHANGE          -> navController.navigate(AppRoute.FillDialog.createRoute(FillPreselect.SITE_CHANGE.ordinal))
            ElementType.BOLUS_WIZARD            -> navController.navigate(AppRoute.WizardDialog.createRoute())
            ElementType.TEMP_BASAL              -> navController.navigate(AppRoute.TempBasalDialog.route)
            ElementType.EXTENDED_BOLUS          -> navController.navigate(AppRoute.ExtendedBolusDialog.route)

            // CGM: a CGM driver's own screen, else the vendor app the source reads (packages from the CGM app catalog)
            ElementType.CGM                     -> activePlugin.activeBgSource.let { source ->
                if (source is CgmDriver && source is PluginBase) openPlugin(source, navController, activePlugin)
                else openSourceApp(source)
            }

            // The vendor app calibrates (OWN_APP): open it. Otherwise the AAPS dialog, which passes the value on (or, for a
            // sensor calibrated on the pump, says so: the button is hidden then, this is for any other way in)
            ElementType.CALIBRATION             -> activePlugin.activeBgSource.let { source ->
                if (source.calibrationMode == CalibrationMode.OWN_APP) openSourceApp(source)
                else navController.navigate(AppRoute.CalibrationDialog.route)
            }

            // Careportal
            ElementType.BG_CHECK                -> navController.navigate(AppRoute.CareDialog.createRoute(CareportalEventType.BGCHECK.ordinal))
            ElementType.SENSOR_INSERT           -> navController.navigate(AppRoute.CareDialog.createRoute(CareportalEventType.SENSOR_INSERT.ordinal))
            ElementType.BATTERY_CHANGE          -> navController.navigate(AppRoute.CareDialog.createRoute(CareportalEventType.BATTERY_CHANGE.ordinal))
            ElementType.NOTE                    -> navController.navigate(AppRoute.CareDialog.createRoute(CareportalEventType.NOTE.ordinal))
            ElementType.EXERCISE                -> navController.navigate(AppRoute.CareDialog.createRoute(CareportalEventType.EXERCISE.ordinal))
            ElementType.QUESTION                -> navController.navigate(AppRoute.CareDialog.createRoute(CareportalEventType.QUESTION.ordinal))
            ElementType.ANNOUNCEMENT            -> navController.navigate(AppRoute.CareDialog.createRoute(CareportalEventType.ANNOUNCEMENT.ordinal))
            ElementType.SITE_ROTATION           -> navController.navigate(AppRoute.SiteRotationManagement.route)

            // Settings
            ElementType.SETTINGS                -> navController.navigate(AppRoute.Preferences.route)

            // App lifecycle
            ElementType.EXIT                    -> {
                onExit()
                configBuilder.exitApp("Menu", Sources.Aaps, false)
            }

            ElementType.PUMP                    -> openPlugin(activePlugin.activePumpInternal as PluginBase, navController, activePlugin)

            // The Bolus protection has passed, so the pump's screen starts the change without asking again
            ElementType.PATCH_CHANGE            -> (activePlugin.activePumpInternal as? PatchPump)?.let { pump ->
                pump.requestPatchChange()
                openPlugin(pump as PluginBase, navController, activePlugin)
            }

            // Non-searchable types - listed explicitly so the compiler catches new enum values
            ElementType.QUICK_WIZARD,
            ElementType.SCENE,
            ElementType.AUTOMATION,
            ElementType.NFC,
            ElementType.COB,
            ElementType.SENSITIVITY,
            ElementType.USER_ENTRY,
            ElementType.LOOP,
            ElementType.AAPS                    -> {
            }
        }
    }

    private fun openSourceApp(source: BgSource) = onOpenCgmApp(source.appPackages)
}



/** Opens a plugin's own screen, when it has one. Public because search results reach a plugin directly. */
fun openPlugin(plugin: PluginBase, navController: NavController, activePlugin: ActivePlugin) {
    val pluginIndex = activePlugin.getPluginsList().indexOf(plugin)
    if (plugin.hasComposeContent()) navController.navigate(AppRoute.PluginContent.createRoute(pluginIndex))
}


/**
 * A quick launch tile.
 *
 * Static tiles are ordinary navigation; the rest execute something and go through the same
 * protection check first, because a tile is a shortcut to an action, not permission to skip it.
 */
fun ElementNavigator.handleQuickLaunchAction(action: QuickLaunchAction) {
    when (action) {
        is QuickLaunchAction.StaticAction      -> handleNavigationRequest(NavigationRequest.Element(action.elementType))

        is QuickLaunchAction.QuickWizardAction -> guarded(ElementType.QUICK_WIZARD.protection) {
            mainViewModel.executeQuickWizard(action.guid)
        }

        is QuickLaunchAction.AutomationAction  -> mainViewModel.requestAutomationConfirmation(action.automationId)

        is QuickLaunchAction.TempTargetPreset  -> guarded(ElementType.TEMP_TARGET_MANAGEMENT.protection) {
            mainViewModel.requestTempTargetPresetConfirmation(action.presetId)
        }

        is QuickLaunchAction.ProfileAction     -> guarded(ProtectionCheck.Protection.BOLUS) {
            mainViewModel.requestProfileConfirmation(action.profileName, action.percentage, action.durationMinutes)
        }

        // Not guarded here: the view model asks for protection itself, so the overview scenes sheet gets the
        // same check. Guarding here too would ask twice when the protection timeout is 0.
        is QuickLaunchAction.SceneAction       -> mainViewModel.requestSceneConfirmation(action.sceneId)

        is QuickLaunchAction.PluginAction      -> {
            val index = activePlugin.getPluginsList().indexOfFirst { it::class.simpleName == action.className }
            if (index >= 0) navController.navigate(AppRoute.PluginContent.createRoute(index))
        }
    }
}

/**
 * Tapping a notification that offers to fix what it is complaining about.
 *
 * Only the three that have somewhere to go do anything; the rest are informational, and sending
 * the user to an unrelated screen would be worse than doing nothing.
 */
fun ElementNavigator.handleNotificationAction(notificationId: NotificationId) {
    when (notificationId) {
        NotificationId.IDENTIFICATION_NOT_SET  ->
            navController.navigate(AppRoute.PreferenceScreen.createRoute("data_choice_setting", StringKey.MaintenanceIdentification.key))

        NotificationId.MASTER_PASSWORD_NOT_SET ->
            navController.navigate(AppRoute.PreferenceScreen.createRoute("protection", StringKey.ProtectionMasterPassword.key))

        // Both go to the same picker: one has never chosen a directory, the other chose one and lost
        // the permission behind it. Re-granting is the same action in each case.
        NotificationId.AAPS_DIR_NOT_SELECTED,
        NotificationId.AAPS_DIR_ACCESS_LOST    -> onRequestDirectoryAccess()

        else                                   -> Unit
    }
}

/**
 * From the line in the notification sheet: the local alert settings, with "Alert kinds" marked, where the user
 * chooses Ring, Silent or Off for each kind (`_docs/ALARMS.md`, section 6).
 */
fun ElementNavigator.openAlertKinds() =
    navController.navigate(AppRoute.PreferenceScreen.createRoute("alerts", UiIntentKey.AlertKinds.key))

/**
 * A search result.
 *
 * The search stays active on purpose, so back returns to the results rather than to the overview.
 */
fun ElementNavigator.handleSearchResultClick(entry: SearchIndexEntry) {
    when (val item = entry.item) {
        is SearchableItem.Category   -> guarded(ProtectionCheck.Protection.PREFERENCES) {
            navController.navigate(AppRoute.PreferenceScreen.createRoute(item.screenDef.key))
        }

        is SearchableItem.Preference -> guarded(ProtectionCheck.Protection.PREFERENCES) {
            val screenKey = item.parentScreenKey
            if (screenKey != null) navController.navigate(AppRoute.PreferenceScreen.createRoute(screenKey, item.preferenceKey.key))
            else navController.navigate(AppRoute.Preferences.route)
        }

        is SearchableItem.Dialog     -> handleNavigationRequest(NavigationRequest.Element(item.elementType))
        is SearchableItem.Plugin     -> openPlugin(item.pluginRef, navController, activePlugin)
        is SearchableItem.Wiki       -> onOpenUrl(item.url)
    }
}
