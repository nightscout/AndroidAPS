package app.aaps.ios.shell.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.ComposeUIViewController
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.aaps.appshell.AapsAppRoot
import app.aaps.appshell.StartupFailedScreen
import app.aaps.appshell.navigation.AppRoute
import app.aaps.appshell.navigation.ElementNavigator
import app.aaps.appshell.navigation.appNavGraph
import app.aaps.appshell.navigation.handleNotificationAction
import app.aaps.appshell.navigation.handleQuickLaunchAction
import app.aaps.appshell.navigation.handleSearchResultClick
import app.aaps.appshell.navigation.openAlertKinds
import app.aaps.appshell.start.PluginSource
import app.aaps.appshell.start.mergePlugins
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.IosNotificationDelegate
import app.aaps.core.interfaces.plugin.IosPermission
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.protection.ProtectionResult
import app.aaps.core.interfaces.resources.TextRefValueRegistry
import app.aaps.core.interfaces.utils.fabric.CrashReporter
import app.aaps.core.keys.StringKey
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.LocalMetroViewModelFactory
import app.aaps.core.ui.compose.LocalSnackbarHostState
import app.aaps.core.ui.compose.icons.IcAaps
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.rememberOwnViewModelStoreOwner
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.utils.gitRemoteShort
import app.aaps.core.interfaces.lifecycle.IosBackgroundTime
import app.aaps.implementation.lifecycle.IosProtectionLifecycle
import app.aaps.implementation.logging.AAPSLoggerIos
import app.aaps.implementation.plugin.IosPermissionState
import app.aaps.implementation.protection.IosBiometricPrompt
import app.aaps.implementation.protection.KeychainUnavailableException
import app.aaps.implementation.protection.LocalAuthenticationEvaluator
import app.aaps.implementation.receivers.IosTimeDateOrTZChangeWatcher
import app.aaps.ios.shell.di.GeneratedStringOwners
import app.aaps.ios.shell.di.IosAppGraph
import app.aaps.ios.shell.platform.IosLanguage
import app.aaps.ios.shell.platform.notOnThisPlatform
import app.aaps.ios.shell.prefs.IosStorage
import app.aaps.ios.shell.start.IosStartPlatform
import app.aaps.plugins.sync.nsclientV3.ws.IosForegroundWatcher
import app.aaps.plugins.sync.nsclientV3.ws.NsSocketFactory
import app.aaps.shared.clientbindings.ClientViewModelFactory
import app.aaps.shared.impl.sharedPreferences.StoreUnreadableException
import app.aaps.ui.activities.AlertScreen
import app.aaps.ui.compose.configuration.ConfigurationViewModel
import app.aaps.ui.compose.insulinManagement.InsulinManagementViewModel
import app.aaps.ui.compose.loopSheet.LoopActionViewModel
import app.aaps.ui.compose.main.MainViewModel
import app.aaps.ui.compose.main.OverviewScreen
import app.aaps.ui.compose.maintenance.ImportViewModel
import app.aaps.ui.compose.maintenance.MaintenanceViewModel
import app.aaps.ui.compose.manageSheet.ManageViewModel
import app.aaps.ui.compose.overview.chips.ChipsViewModel
import app.aaps.ui.compose.overview.graphs.GraphViewModel
import app.aaps.ui.compose.overview.statusLights.StatusViewModel
import app.aaps.ui.compose.permissionsSheet.PermissionsSheet
import app.aaps.ui.compose.permissionsSheet.PermissionsViewModel
import app.aaps.ui.compose.profileManagement.viewmodels.ProfileEditorViewModel
import app.aaps.ui.compose.profileManagement.viewmodels.ProfileHelperViewModel
import app.aaps.ui.compose.profileManagement.viewmodels.ProfileManagementViewModel
import app.aaps.ui.compose.quickWizard.viewmodels.QuickWizardManagementViewModel
import app.aaps.ui.compose.runningMode.RunningModeManagementViewModel
import app.aaps.ui.compose.scenesSheet.ScenesViewModel
import app.aaps.ui.compose.siteRotationDialog.viewModels.SiteRotationManagementViewModel
import app.aaps.ui.compose.stats.viewmodels.StatsViewModel
import app.aaps.ui.compose.tempTarget.TempTargetManagementViewModel
import app.aaps.ui.compose.treatments.viewmodels.TreatmentsViewModel
import app.aaps.ui.compose.treatmentsSheet.TreatmentViewModel
import app.aaps.ui.search.SearchViewModel
import dev.zacsweers.metro.createGraphFactory
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.setUnhandledExceptionHook
import kotlin.native.terminateWithUnhandledException
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIViewController

/**
 * The real AAPS app, running on iOS - the counterpart of `ComposeMainActivity` in `:app`.
 *
 * [AapsAppRoot] is shared code and owns everything above a screen: the theme, the composition
 * locals, the splash gate and the four hosts (snackbar, dialog, password prompt, client-control
 * modal). This file supplies the two things it cannot: the platform's own graph, and the navigation
 * that fills the space it leaves for `content`.
 *
 * ## What this is not, yet
 *
 * The overview - the home screen with the graph and the treatment buttons - is still assembled
 * inline inside `ComposeMainActivity` rather than in the shared navigation graph, so there is
 * nothing here to call for it. The app therefore opens on the preference screen, which **is** in
 * `appNavGraph` and is a fair test of the layers underneath: it reads and writes real preferences
 * through the encrypted settings store ([IosStorage]).
 *
 * When the start fails, the window shows [StartupFailedScreen] instead, with "Start fresh" for settings
 * that cannot be read and "Try again" for a Keychain that did not answer.
 *
 * The callbacks below are placeholders and say so in the log when used. They are the wiring a
 * platform is supposed to supply - opening a document picker, asking for a permission - and each
 * needs an iOS answer of its own rather than a shared one.
 */
fun aapsAppViewController(nsSocketFactory: NsSocketFactory, crashReporter: CrashReporter): UIViewController {
    // Normally started already, by `App.init` through [startAapsApp]. This only starts it when nothing did.
    val startup = processStart(nsSocketFactory, crashReporter)
    return ComposeUIViewController {
        // State, because "Start fresh" and "Try again" on the failure screen start the app a second time
        // in place. iOS gives an app no way to restart itself.
        var current by remember { mutableStateOf(startup) }
        current.fold(
            onSuccess = { AapsApp(it) },
            onFailure = { error ->
                MaterialTheme {
                    StartupFailedScreen(
                        title = "AAPS - startup failed",
                        explanation = failureExplanation(error),
                        error = error,
                        // A failure of either one lands on this same screen again.
                        onRetry = if (error is KeychainUnavailableException) ({ current = runCatching { startApp(nsSocketFactory, crashReporter) } }) else null,
                        onStartFresh = if (error is StoreUnreadableException) ({
                            current = runCatching {
                                IosStorage.startFresh()
                                startApp(nsSocketFactory, crashReporter)
                            }
                        }) else null
                    )
                }
            }
        )
    }
}

/** Set once. [startAapsApp] runs once per process, but a second call must not add a second hook. */
private var crashLoggingInstalled = false

/**
 * Writes the exception that is about to stop the app into `aaps.log`.
 *
 * An uncaught Kotlin exception on iOS ends in `abort()`, so the process dies with SIGABRT. The crash
 * report iOS keeps afterwards holds the whole Kotlin stack, frame by frame - but not the exception
 * **type or message**. Kotlin prints those to stdout and stderr, and nothing on a phone records
 * either. A real crash of this app on 2026-10-25 left 49 readable frames in the system report and
 * not one line in the app's own log, so the only question anybody actually asks - what went wrong -
 * was the one thing missing.
 *
 * This hook writes the type, the message and the stack to the file the "Send logs" button shares,
 * and then ends the process the way the runtime would have.
 *
 * Installed here rather than inside [startApp], which runs again for "Try again" and "Start fresh".
 *
 * The logger is built here instead of taken from the graph on purpose: when this runs the graph may
 * be half built, or already gone, and a crash reporter that needs a working app is no use.
 */
@OptIn(ExperimentalNativeApi::class)
private fun installCrashLogging() {
    if (crashLoggingInstalled) return
    crashLoggingInstalled = true
    val logger = AAPSLoggerIos()
    setUnhandledExceptionHook { throwable ->
        // Nothing in here may throw. A failure inside the hook replaces a readable crash with a
        // confusing one, and the process still has to end either way.
        val _ = runCatching { logger.error(LTag.CORE, "Uncaught exception, the app is stopping", throwable) }
        terminateWithUnhandledException(throwable)
    }
}

/**
 * Tells Crashlytics which build this is - the same six keys Android has sent since 2019.
 *
 * Without them one report looks like any other. The version in the Crashlytics header comes from
 * the app bundle, and a clone that has never run `generateIosVersionXcconfig` falls back to the
 * version typed into the targets with build number 1 - so one person building two hundred times
 * is indistinguishable from two hundred users. These keys carry the truth instead: the commit,
 * the repository and whether the tree was clean, which is how a report out of a fork is told
 * apart from one from upstream.
 *
 * Set whether or not collection is on. Nothing leaves the device while it is off, because
 * Crashlytics writes no report at all then, and setting them unconditionally means a user who turns
 * reporting on later in the session does not get unlabelled reports until the next launch. A build
 * with no Firebase config ignores all of this: `CrashlyticsCrashReporter` returns early when it was
 * never configured, and `NoCrashReporter` does nothing at all.
 */
internal fun setBuildIdentityKeys(crashReporter: CrashReporter, config: Config) {
    crashReporter.setCustomKey("HEAD", config.HEAD)
    crashReporter.setCustomKey("Version", config.VERSION_NAME)
    crashReporter.setCustomKey("BuildType", config.BUILD_TYPE)
    crashReporter.setCustomKey("BuildFlavor", config.FLAVOR)
    crashReporter.setCustomKey("Remote", gitRemoteShort(config.REMOTE))
    crashReporter.setCustomKey("Committed", config.COMMITTED.toString())
}

/** The app, built and started: what the composition needs from outside it. */
private class StartedApp(
    val graph: IosAppGraph,
    val viewModelFactory: ClientViewModelFactory,
    val appName: String,
    val appIcon: ImageBitmap?
)

/** The first start of this process, kept for the first screen. Null until [startAapsApp] runs. */
private var firstStart: Result<StartedApp>? = null

/**
 * Starts AAPS once for the whole process. Swift calls it from `App.init`, before any window exists.
 *
 * iOS can start the app in the background with no window at all: after it ended the app to free
 * memory, it starts it again to hand over a Bluetooth event from the pump. SwiftUI then builds no
 * screen. The start used to be made by the first screen, so in that case it never came - no pump
 * driver, no loop, no alarms until the user opened the app. Starting here runs the graph and the start
 * sequence in that case too.
 *
 * A failed start is kept as well, and the first screen shows it with its "Try again" or "Start fresh".
 * Main thread only, as `App.init` is. A second call does nothing.
 */
fun startAapsApp(nsSocketFactory: NsSocketFactory, crashReporter: CrashReporter) {
    processStart(nsSocketFactory, crashReporter)
}

private fun processStart(nsSocketFactory: NsSocketFactory, crashReporter: CrashReporter): Result<StartedApp> =
    firstStart ?: run {
        installCrashLogging()
        runCatching { startApp(nsSocketFactory, crashReporter) }.also { firstStart = it }
    }

/**
 * Opens the settings store, then builds the graph on top of it and starts what has to run before the
 * first screen.
 *
 * The store first and on its own, so that a store that cannot be opened stops here with its own
 * message, which the failure screen can act on, instead of failing somewhere inside the first screen.
 * And so that the screen can call this again.
 */
private fun startApp(nsSocketFactory: NsSocketFactory, crashReporter: CrashReporter): StartedApp {
    val store = IosStorage.open()
    // Built once, outside the composition: a graph rebuilt on each recomposition would hand out new
    // singletons every frame - a new database wrapper, a new preference store.
    val graph = createGraphFactory<IosAppGraph.Factory>().create(nsSocketFactory, crashReporter)
    val viewModelFactory = ClientViewModelFactory(graph)
    val logger = graph.logger

    // Tell Crashlytics the stored answer before anything can crash. Its own signal handler catches a
    // fatal crash whether or not Kotlin calls it, so gating the call sites alone would cover the
    // non-fatals and silently miss the crashes. Pushed here rather than from the reporter's own
    // constructor, which runs whenever something first injects it - possibly never, possibly late.
    //
    // Asked through `fabricEnabled()`, not `preferences.get`: this key is `defaultedBySM`, so
    // `PreferencesImpl` answers the shared default - true - in Simple Mode, which would switch
    // collection on for precisely the users whose settings screen never shows them the row.
    crashReporter.setCollectionEnabled(graph.fabricPrivacy.fabricEnabled())
    setBuildIdentityKeys(crashReporter, graph.config)

    // Lets the calculation and the pump queue ask iOS for background time, so a run that a Bluetooth
    // wake started on a locked phone is not frozen half way. Before the start sequence, which can
    // start both; here because only the real app has a `UIApplication` - see `IosBackgroundTime`.
    IosBackgroundTime.install(logger)

    // Before anything can render: a screen composed before this shows string names rather than
    // words, and the plugin descriptions the start sequence builds carry names. The desktop does the
    // same thing in the same place, for the same reason.
    GeneratedStringOwners.registerAll()

    // Before the first screen composes, or it renders English and only corrects itself on the next
    // recomposition. Android gets this from `Resources`; here the registry has to be told.
    IosLanguage.apply(graph.preferences)
    logger.debug(LTag.CORE, "Language: ${TextRefValueRegistry.locale ?: "English"}")

    // The silence buttons of a warning notification. After the language, which their titles are in, and before the
    // install below, which publishes only the categories registered by then: a warning left in Notification Centre
    // from before a relaunch keeps its buttons, and a tap that launches the app finds its handler.
    graph.alertPlatform.registerAnswerButtons()

    // Attach to the notification centre. Registering a category only records it now, so that building
    // the graph does not need an app bundle - see `IosNotificationDelegate.install`. It is done here
    // rather than inside the start sequence because only the real app reaches this function, and
    // `currentNotificationCenter()` cannot be called from a test binary.
    //
    // Before the sequence is launched, not after: the first thing the sequence does is start the
    // snackbar fallback, which posts through this delegate. Installed later, every message the start
    // itself sends would be lost.
    IosNotificationDelegate.install()

    // Same placement and the same reason: this touches UIKit, so it cannot live in the graph or in
    // shared code. Until this ran, Nightscout sync was blocked forever - see `startBatteryWatch`.
    // Before the start sequence as well, rather than from `IosStartPlatform.startServices()`: the
    // sequence can spend seconds on the migrations and the database vacuum, and the first sync must
    // not wait for them.
    graph.receiverStatusStore.startBatteryWatch()

    // The network half, for the same reason: Android knows the network from its first moment, and iOS
    // has to be asked. Started on first use, the first question got "unknown" - see `startNetworkWatch`.
    graph.receiverStatusStore.startNetworkWatch()

    // Clears a granted PIN or biometric session when the app is backgrounded, which is what Android
    // gets from `ProcessLifecycleListener.onPause`. Same placement and the same UIKit reason.
    IosProtectionLifecycle(logger, graph.protectionCheck).start()

    // Sends EventTimeZoneChanged and tells the pump driver, which is what Android gets from
    // `TimeDateOrTZChangeReceiver`. Without it a flight left the IOB of the last hours calculated in
    // the old zone. Same placement: it attaches to the notification centre.
    IosTimeDateOrTZChangeWatcher(logger, graph.activePlugin, graph.appScope, graph.rxBus).start()

    // Read once, outside the composition, for the same reason as the graph: decoding the icon on
    // every recomposition would be work for nothing.
    // From the bundle, like the icon and for the same reason: one framework serves both AAPSClient
    // and AAPSClient2, so each target's own `CFBundleDisplayName` is the only thing that can tell
    // them apart. This was the literal "AAPS" before - the name of the *master*, on a follower.
    val appName = graph.textResolver.gs(graph.config.appName)
    val appIcon = loadAppIcon()
    if (appIcon == null) logger.error(LTag.CORE, "The app bundle gave no icon; showing the plain AAPS mark")
    logger.debug(LTag.CORE, "Starting the AAPS Compose root on iOS")

    // A change made just before the app went to the background may still wait for its background save,
    // and iOS can end a suspended app without a word. Same placement and the same UIKit reason as above.
    NSNotificationCenter.defaultCenter.addObserverForName(
        name = UIApplicationDidEnterBackgroundNotification,
        `object` = null,
        queue = NSOperationQueue.mainQueue,
        // Blocking on purpose: iOS can suspend the app as soon as this returns.
        usingBlock = { runBlocking { store.flush() } }
    )

    // The other half of the same problem. iOS suspends the process, and the websocket comes back
    // looking connected while delivering nothing, so no catch-up round is ever started and the
    // screen keeps showing the glucose value from before the suspension. Replacing the connection
    // is what starts that round. The pre-snooze goes first, so the maintenance pass that resumes
    // with the app cannot raise "BG readings missed" in the seconds before the round lands - the
    // same five minutes a cold start gets (nightscout/AndroidAPS#5495).
    //
    // Owned by the process and never stopped, like the observer above: it has to outlive a UI
    // restart, which rebuilds everything inside the composition. "Try again" and "Start fresh" on
    // the failure screen call `startApp` a second time, but cannot leave two watchers behind: every
    // failure that screen handles is thrown while the store and the graph are built, far above this
    // line, so a run that reaches here is the only run that registers anything.
    IosForegroundWatcher(
        aapsLogger = logger,
        onResumeAfterGap = { awayMs ->
            logger.debug(LTag.CORE, "Away for ${awayMs / 1000}s, replacing the Nightscout connection")
            graph.localAlertUtils.preSnoozeAlarms()
            graph.nsConnection.stop()
            graph.nsConnection.start("resume")
        }
    ).start()

    // iOS does not run the app at a time, so the phone itself has to ring when the pump is out of reach for too long.
    // It waits for the end of the start sequence below.
    graph.pumpUnreachableBooking.start()

    // The shared start sequence, the same one Android and the desktop run: the preference migrations,
    // the profile reload, the monthly database vacuum, the plugins and the wait for them, the running
    // mode reconciler and expiry scheduler, the profile switch scheduler, automation, the eat
    // reminder, the record migrations, the version record, the setup notices, the pre-snooze, the
    // keep-alive, `initCompleted()` and `EventAppInitialized`. This shell used to do a few of those
    // itself and silently skip the rest - the migrations and the vacuum never ran on iOS at all.
    //
    // In the background, behind the splash screen. The plugins are registered inside the sequence,
    // after the migrations, so they are no longer in place before the first composition - and that is
    // safe only because `IosClientConfig` now starts at `InitProgress(done = false)`. `AapsAppRoot`
    // composes `content` inside an `AnimatedVisibility(visible = initProgress.done)`, which builds
    // nothing while hidden, so no view model reads the active pump until `initCompleted()`. Without
    // that gate a view model would be built against an empty plugin list and abort the process, which
    // is the crash this shell was first written around. Android has always worked this way.
    graph.appScope.launch {
        // Merged rather than added together, the same way `MetroGraphs` does it on Android: no bucket
        // can see another bucket's contributions, so two plugins sharing an order key, or one plugin
        // contributed by both, is invisible to Metro. `mergePlugins` is what notices, and it names the
        // bucket a clashing plugin came from.
        //
        // The buckets are gated on the same flags `:app` uses, in the same order, and that is not
        // decoration. A follower has `PUMPDRIVERS = false`, and merging that bucket regardless would
        // list CareLevo in AAPSClient - offering the user a pump the build cannot drive. The flags
        // come from the bundle identifier, so the `AAPS` target is the only one that merges the
        // `@APS` and `@PumpDriver` buckets.
        val sources = buildList {
            add(PluginSource("Metro", graph.contributedPlugins))
            if (graph.config.APS) add(PluginSource("Metro @APS", graph.contributedApsPlugins))
            if (graph.config.PUMPDRIVERS) add(PluginSource("Metro @PumpDriver", graph.contributedPumpDriverPlugins))
            if (!graph.config.AAPSCLIENT) add(PluginSource("Metro @NotNSClient", graph.contributedNotNsClientPlugins))
        }
        val (plugins, problems) = mergePlugins(sources)
        problems.forEach { graph.logger.error(LTag.CORE, "Plugin list problem: $it") }
        graph.appStartSequence.run(plugins, IosStartPlatform(graph.config, graph.keepAliveRunner, graph.logger, graph.appScope, graph.clock))
    }

    return StartedApp(graph, viewModelFactory, appName, appIcon)
}

/** The app itself, once [startApp] has built it. */
@Composable
private fun AapsApp(app: StartedApp) {
    val graph = app.graph
    val logger = graph.logger
    val viewModelFactory = app.viewModelFactory
    val appName = app.appName
    val appIcon = app.appIcon
    // Rebuilds everything below when a rebuild is asked for - after an import, or a language
    // change. `key` discards the subtree's state, which is why it is keyed on this and nothing
    // else: a scroll position lost on a language change is fine, on every recomposition is not.
    // The language setting, applied while the app runs. Android answers this by recreating the
    // activity, which reloads the `Context` its `Resources` resolve against; here the registry is
    // repointed and the composition rebuilt - the same outcome without a restart iOS could not
    // perform anyway.
    LaunchedEffect(Unit) {
        graph.preferences.observe(StringKey.GeneralLanguage).drop(1).collect {
            IosLanguage.apply(graph.preferences)
            logger.debug(LTag.CORE, "Language changed to ${TextRefValueRegistry.locale ?: "English"}")
            graph.uiRestart.request()
        }
    }
    // The user's "keep screen on" choice, which iOS honours through the idle timer. Placed
    // beside the language effect because both are app wide settings applied while it runs.
    KeepScreenOnEffect(graph.preferences)

    // One prompt for the whole app, like the single `BiometricCheck` call Android makes. Held across
    // recompositions because `LAContext` is built per evaluation inside it, not here.
    val biometricPrompt = remember { IosBiometricPrompt(LocalAuthenticationEvaluator(), logger) }

    val restart by graph.uiRestart.signal.collectAsState()
    key(restart) {
    // iOS has no ambient application object, so the factory is provided here rather than found.
    CompositionLocalProvider(
        LocalMetroViewModelFactory provides viewModelFactory,
        // New with every rebuild, so the view models are rebuilt too, not only the screens
        LocalViewModelStoreOwner provides rememberOwnViewModelStoreOwner()
    ) {
        AapsAppRoot(
            config = graph.config,
            preferences = graph.preferences,
            dateUtil = graph.dateUtil,
            decimalFormatter = graph.decimalFormatter,
            profileUtil = graph.profileUtil,
            passwordHasher = graph.passwordHasher,
            passwordCheck = graph.passwordCheck,
            protectionCheck = graph.protectionCheck,
            // The one platform-specific part of protection, exactly as `ComposeMainActivity` passes
            // its `BiometricCheck` one. Without it the host falls back to its own default, which
            // answers "use the password" at once, so Face ID was never shown and application
            // protection could not be satisfied (nightscout/AndroidAPS#5520).
            showBiometricSimple = { title, onSuccess, onFallback, onCancel ->
                biometricPrompt.show(
                    title = title,
                    fallbackTitle = graph.textResolver.gs(CoreUiStrings.use_pin_password),
                    onSuccess = onSuccess,
                    onFallback = onFallback,
                    onCancel = onCancel
                )
            },
            exportPasswordDataStore = graph.exportPasswordDataStore,
            visibilityContext = graph.visibilityContext,
            nsClient = graph.nsClient,
            rxBus = graph.rxBus,
            snackbarHostPresence = graph.snackbarHostPresence,
            clientControlActionDispatcher = graph.clientControlActionDispatcher,
            bolusProgressData = graph.bolusProgressData,
            commandQueue = graph.commandQueue,
            pumpCommunicationStatus = graph.pumpCommunicationStatus,
            // The real app icon, so the About dialog and the drawer show what the home screen
            // shows. Icon() would tint a logo to one flat colour, so Image() draws it.
            appIcon = { modifier -> AppIconImage(appIcon, modifier) },
            splashLogo = { modifier -> AppIconImage(appIcon, modifier) },
            onNavControllerReady = {},
            onClose = { logger.error(LTag.CORE, "Initialization failed and iOS cannot close an app") }
        ) { navController ->
            // Application protection, the counterpart of the request `ComposeMainActivity`
            // makes from `onResume`. Without this nothing on iOS ever asks, so `ProtectionHost`
            // has no request to render and a configured app-launch password never appears - the
            // setting looked saved and did nothing, which is how it was found.
            //
            // Asked at launch **and every time the app comes back from the background**, which is
            // the case that matters: a phone handed to someone else while AAPS is backgrounded.
            // Android does the same from `onResume`. When protection is set to "No protection"
            // this costs nothing - `requestProtection` grants straight away without a dialog, so
            // the gate only appears for someone who asked for it.
            //
            // `WillEnterForeground` and **not** `DidBecomeActive`, which this used to listen to.
            // `DidBecomeActive` also fires when a system sheet closes, and the Face ID sheet is a
            // system sheet - so asking for Face ID re-locked the app the moment the scan succeeded
            // and the sheet went away, for ever (nightscout/AndroidAPS#5520). Control centre and
            // the notification shade did the same. Android does not see this because
            // `BiometricPrompt` is an overlay that never pauses the activity, so `onResume` does
            // not fire when it closes. `WillEnterForeground` fires only on a real return from the
            // background, which is what `onResume` means here, and it pairs with
            // `IosProtectionLifecycle`, which clears the authorization on `DidEnterBackground`.
            var unlocked by remember { mutableStateOf(false) }
            var asking by remember { mutableStateOf(false) }
            val requestUnlock = remember {
                {
                    // Guarded, as Android guards with `isProtectionCheckActive`: `didBecomeActive`
                    // can fire while a prompt is already up, and a second request would stack a
                    // second dialog on the first.
                    if (!asking) {
                        asking = true
                        // Re-locked before asking, or the app stays readable behind the prompt on
                        // the way back from the background.
                        unlocked = false
                        graph.protectionCheck.requestProtection(ProtectionCheck.Protection.APPLICATION) { result ->
                            asking = false
                            unlocked = result == ProtectionResult.GRANTED
                            if (!unlocked) logger.error(LTag.CORE, "Application protection was not granted: $result")
                        }
                    }
                }
            }

            DisposableEffect(Unit) {
                requestUnlock()
                val observer = NSNotificationCenter.defaultCenter.addObserverForName(
                    name = UIApplicationWillEnterForegroundNotification,
                    `object` = null,
                    queue = NSOperationQueue.mainQueue,
                    usingBlock = { requestUnlock() }
                )
                onDispose { NSNotificationCenter.defaultCenter.removeObserver(observer) }
            }

            // The alarm screen of a pump alert, shown over the app while the alert rings.
            //
            // Android opens `ErrorActivity` for this, over whatever is on screen and over the lock
            // screen. iOS cannot open a window from a background class, so `IosAlertPlatform`
            // only records which alert asked for the screen and this shows it. The alert that was
            // raised while the app was away therefore comes up the moment AAPS is opened. The ring
            // does not wait for that: the card carries the system sound in the background.
            //
            // Over the app, not in place of it. It used to replace the app, which took the app out of
            // the composition: when the screen closed, the app was built again, and the user was at
            // the top of Settings instead of on the screen they had open. Now the app stays under it,
            // on the same screen and at the same scroll position. The alarm screen takes every touch
            // and the back gesture, so nothing under it changes while it is up. The card is the same
            // one Android shows - `AlertScreen` is shared - and the same buttons do the same things.
            //
            // Over the protection gate too, on purpose, for the same reason `ErrorActivity`
            // ignores application protection: an alarm the user cannot see is an alarm that did not
            // happen, and what it says is "the pump stopped", not anything about them.
            val alarmScreen by graph.alertPlatform.alarmScreen.collectAsState()
            Box(modifier = Modifier.fillMaxSize()) {
                // Nothing is drawn until it is granted. Showing the app behind the prompt would make
                // the protection cosmetic - the screen it is meant to hide would be readable through
                // the dialog, and on iOS it would also be in the app-switcher snapshot.
                if (!unlocked) {
                    AppLockedScreen(showRetry = !asking, onRetry = requestUnlock)
                } else {
                    // Everything the shared screens ask a platform for that iOS cannot answer ends up in
                    // one of these two. Until now they only wrote a line in the log, so from the user's
                    // side the button did nothing at all and there was no way to tell a missing feature
                    // from a broken one. Both still log; they now also say so on screen.
                    //
                    // The two are kept apart because the answers are not the same. `reportNotReady` is
                    // work still to do - a document picker, a quick wizard - and will go away one at a
                    // time, so it logs at error like the rest of the missing pieces. `reportNotAvailable`
                    // is what an iOS client is: there is no Dexcom app to open and no Android permission
                    // to grant, and no amount of work will change that. Promising "not ready yet" there
                    // would be a lie, and logging it at error would fill the log with correct behaviour -
                    // which is exactly the split `notOnThisPlatform` already draws.
                    val snackbarHostState = LocalSnackbarHostState.current
                    val uiScope = rememberCoroutineScope()
                    val notReadyMessage = stringResource(CoreUiStrings.not_implemented_yet)
                    val notHereMessage = stringResource(CoreUiStrings.not_available_on_platform)
                    val reportNotReady: (String) -> Unit = { what ->
                        logger.notWiredYet(what)
                        uiScope.launch { snackbarHostState.showSnackbar(notReadyMessage) }
                    }
                    val reportNotAvailable: (String) -> Unit = { what ->
                        logger.notOnThisPlatform(what)
                        uiScope.launch { snackbarHostState.showSnackbar(notHereMessage) }
                    }

                    // Resolved here rather than inside the NavHost: `appNavGraph` is a builder, not a
                    // composable, so a view model cannot be asked for from within it.
                    val insulinManagement = metroViewModel<InsulinManagementViewModel>()
                    val profileManagement = metroViewModel<ProfileManagementViewModel>()
                    val profileEditor = metroViewModel<ProfileEditorViewModel>()
                    val profileHelper = metroViewModel<ProfileHelperViewModel>()
                    val tempTargetManagement = metroViewModel<TempTargetManagementViewModel>()
                    val quickWizardManagement = metroViewModel<QuickWizardManagementViewModel>()
                    val runningModeManagement = metroViewModel<RunningModeManagementViewModel>()
                    val import = metroViewModel<ImportViewModel>()
                    val configuration = metroViewModel<ConfigurationViewModel>()
                    val treatments = metroViewModel<TreatmentsViewModel>()
                    val stats = metroViewModel<StatsViewModel>()
                    val siteRotationManagement = metroViewModel<SiteRotationManagementViewModel>()
                    // Assisted rather than contributed, so it is built from its own factory. `fullWindow`
                    // is false here for the same reason as on Android: this is the app's own graph, not
                    // the full-screen history one.
                    val graphs: GraphViewModel = viewModel(
                        factory = viewModelFactory {
                            initializer { graph.graphViewModelFactory.create(graph.overviewDataCache, fullWindow = false) }
                        }
                    )
                    val mainViewModel = metroViewModel<MainViewModel>()

                    // The permission sheet `ComposeMainActivity` shows, here too. Until it was wired, a user
                    // who refused notifications got silent alarms and nothing ever said so. iOS asks the user
                    // itself, so "grant" asks once and after a refusal opens the app's page in Settings.
                    val permissionsViewModel = metroViewModel<PermissionsViewModel>()
                    val readPermissions: () -> Unit = { graph.permissionStatus.refresh { permissionsViewModel.refresh() } }
                    DisposableEffect(Unit) {
                        // Notifications are asked for at the first start, not at the first alarm: an alarm
                        // that comes while the app is in the background cannot show the question, so it would
                        // never be posted at all.
                        graph.permissionStatus.refresh {
                            if (graph.permissionStatus.state(IosPermission.NOTIFICATIONS) == IosPermissionState.NOT_ASKED)
                                graph.permissionStatus.ask(IosPermission.NOTIFICATIONS) { permissionsViewModel.refresh() }
                            else permissionsViewModel.refresh()
                        }
                        // Read again each time the app comes to the front, as Android does in onResume: the
                        // user may have changed something in Settings, or just answered an iOS question.
                        val center = NSNotificationCenter.defaultCenter
                        val observer = center.addObserverForName(UIApplicationDidBecomeActiveNotification, `object` = null, queue = NSOperationQueue.mainQueue) { _ ->
                            readPermissions()
                        }
                        onDispose { center.removeObserver(observer) }
                    }
                    val permissionsState by permissionsViewModel.uiState.collectAsState()
                    val permissionsSnackbarHostState = remember { SnackbarHostState() }
                    if (permissionsState.showSheet) {
                        PermissionsSheet(
                            items = permissionsState.items,
                            snackbarHostState = permissionsSnackbarHostState,
                            onRequestPermission = { group ->
                                group.permissions.firstOrNull()?.let { graph.permissionStatus.ask(it, readPermissions) }
                            },
                            // iOS has no optional permission today; the answer is kept the same way as on Android if one comes
                            onDecline = { permissionsViewModel.decline(it) },
                            onDismiss = { permissionsViewModel.dismissSheet() }
                        )
                    }

                    // The shared navigator: every route a tap can lead to is mapped in :appshell, so the
                    // only per-platform parts are the four actions below. iOS can honour one of them.
                    val navigator = ElementNavigator(
                        navController = navController,
                        mainViewModel = mainViewModel,
                        activePlugin = graph.activePlugin,
                        protectionCheck = graph.protectionCheck,
                        configBuilder = graph.configBuilder,
                        // The Dexcom build is an Android app; an iOS client reads glucose from Nightscout.
                        onOpenCgmApp = { packages -> reportNotAvailable("open CGM app $packages") },
                        // iOS gives an app no way to quit itself, and Apple treats that as a crash.
                        onExit = { reportNotAvailable("exit from the menu") },
                        // Needs a UIDocumentPicker, which nothing on iOS has yet.
                        onRequestDirectoryAccess = { reportNotReady("directory access") },
                        onOpenUrl = { url -> graph.urlOpener.open(url) }
                    )
                    val chips: ChipsViewModel = viewModel(
                        factory = viewModelFactory {
                            initializer { graph.chipsViewModelFactory.create(graph.overviewDataCache) }
                        }
                    )

                    // The overview is the start destination, the same as Android and desktop. Settings
                    // used to be, which left its back arrow inert - there was nothing behind it - and
                    // left every other screen unreachable, since they are all reached from the overview.
                    //
                    // The first run setup wizard is opened by `AapsAppRoot`, for every shell. Do not open
                    // it here as well: this shell had its own trigger from before the shared one, and a
                    // new install got the wizard twice - Finish closed one and showed the other.

                    NavHost(navController = navController, startDestination = AppRoute.Main.route) {
                        appNavGraph(
                            navController = navController,
                            insulinManagementViewModel = insulinManagement,
                            profileManagementViewModel = profileManagement,
                            profileEditorViewModel = profileEditor,
                            profileHelperViewModel = profileHelper,
                            tempTargetManagementViewModel = tempTargetManagement,
                            quickWizardManagementViewModel = quickWizardManagement,
                            runningModeManagementViewModel = runningModeManagement,
                            importViewModel = import,
                            configurationViewModel = configuration,
                            treatmentsViewModel = treatments,
                            statsViewModel = stats,
                            siteRotationManagementViewModel = siteRotationManagement,
                            graphViewModel = graphs,
                            chipsViewModel = chips,
                            swDefinition = graph.swDefinition,
                            rxBus = graph.rxBus,
                            activePlugin = graph.activePlugin,
                            pluginPermissions = graph.pluginPermissions,
                            // Passed so the rules can be read and edited here. A follower edits definitions
                            // and the master runs them - and `start()` is what the follower needs to do its
                            // half: it loads the rules and keeps them in step with the master. `AppStartSequence`
                            // calls it, on every platform and every flavour.
                            //
                            // This does not give this phone the power to fire anything. `start()` returns
                            // before the processing loop when `config.APS` is false, and `runEvent` - the one
                            // place in the runtime that runs an action - refuses on the same flag, which also
                            // covers the wear tile, quick launch, scenes and run-now. `executionEnabled` hides
                            // the Run button here as well. An earlier comment in this spot said the missing
                            // `start()` was the design and warned against calling it; it was not - the rule
                            // list was simply always empty on iOS and desktop.
                            automationRuntime = graph.automationRuntime,
                            preferences = graph.preferences,
                            rh = graph.textResolver,
                            builtInSearchables = graph.builtInSearchables,
                            configBuilder = graph.configBuilder,
                            prefFileList = graph.prefsFileInfo,
                            persistenceLayer = graph.persistenceLayer,
                            visibilityContext = graph.visibilityContext,
                            onNavigationRequest = { request, _ -> navigator.handleNavigationRequest(request) },
                            onShowDeliveryError = { comment, title ->
                                logger.error(LTag.CORE, "Delivery error: ${graph.textResolver.gs(title)} - $comment")
                            },
                            withProtection = guardedBy(graph.protectionCheck),
                            // The same check `ComposeMainActivity` makes. It used to grant unconditionally
                            // with a "not wired yet" line, which is a stub that fails open on a protection
                            // check: with settings protection configured, the edit pencil on the
                            // QuickWizard, profile, insulin and temp-target screens opened with no prompt.
                            // Those values feed dosing, and a client's edits are pushed to the master.
                            // `protectionCheck` was already on the graph - `withProtection` above uses it.
                            requestEditModeAuthorization = { onGranted ->
                                graph.protectionCheck.requestAuthorization(ProtectionCheck.Protection.PREFERENCES) { result ->
                                    if (result.grantedLevel != null) onGranted()
                                }
                            },
                            onRefreshPermissions = readPermissions,
                            onExecuteQuickWizard = { guid -> reportNotReady("quick wizard $guid") },
                            onRequestDirectoryAccess = { reportNotReady("directory access - iOS needs a document picker") },
                            onRequestPermission = { group -> group.permissions.firstOrNull()?.let { graph.permissionStatus.ask(it, readPermissions) } },
                            overview = {
                                OverviewScreen(
                                    mainViewModel = mainViewModel,
                                    manageViewModel = metroViewModel<ManageViewModel>(),
                                    maintenanceViewModel = metroViewModel<MaintenanceViewModel>(),
                                    statusViewModel = metroViewModel<StatusViewModel>(),
                                    treatmentViewModel = metroViewModel<TreatmentViewModel>(),
                                    scenesViewModel = metroViewModel<ScenesViewModel>(),
                                    loopActionViewModel = metroViewModel<LoopActionViewModel>(),
                                    searchViewModel = metroViewModel<SearchViewModel>(),
                                    permissionsViewModel = permissionsViewModel,
                                    graphViewModel = graphs,
                                    chipsViewModel = chips,
                                    activePlugin = graph.activePlugin,
                                    config = graph.config,
                                    objectives = graph.objectives,
                                    bgQualityCheck = graph.bgQualityCheck,
                                    notificationManager = graph.notificationManager,
                                    uiInteraction = graph.uiInteraction,
                                    builtInSearchables = graph.builtInSearchables,
                                    bolusProgressData = graph.bolusProgressData,
                                    clientControlActionDispatcher = graph.clientControlActionDispatcher,
                                    commandQueue = graph.commandQueue,
                                    pumpCommunicationStatus = graph.pumpCommunicationStatus,
                                    appName = appName,
                                    onNavigate = { request -> navigator.handleNavigationRequest(request) },
                                    onSearchResultClick = { entry -> navigator.handleSearchResultClick(entry) },
                                    onNotificationActionClick = { n -> navigator.handleNotificationAction(n.id) },
                                    onQuickLaunchActionClick = { action -> navigator.handleQuickLaunchAction(action) },
                                    // The destination is already in the shared graph and the view model is
                                    // already handed to it above, so this is the same call the other two
                                    // shells make. It was a placeholder only while iOS had no importer.
                                    onImportSettingsNavigate = { source -> navController.navigate(AppRoute.ImportSettings.createRoute(source.name)) },
                                    // Needs a UIDocumentPicker, which nothing on iOS has yet.
                                    onDirectoryClick = { reportNotReady("directory picker") },
                                    // The Google sign in, and the only thing that reaches this callback.
                                    // Shown *over* AAPS rather than handed to Safari: switching to Safari
                                    // lets iOS suspend this app within seconds, and the loopback listener
                                    // waiting for Google's redirect goes with it - so the sign in would
                                    // never complete. `urlOpener` is right for ordinary links and wrong
                                    // for this one. See AuthBrowser.
                                    onLaunchBrowser = { url -> graph.authBrowser.show(url) },
                                    // Android says "bring the app back" because the browser took over the
                                    // screen; on iOS the browser is a sheet this app presented, so the
                                    // same intent is to close it.
                                    //
                                    // Only ever after the wait has ended, never while it is running. This
                                    // event is also emitted when a sign in fails, and the first version
                                    // dismissed on that too - which closed the Google page while the user
                                    // was still typing into it, because the wait had timed out at a
                                    // minute. The timeout is now five minutes; this stays defensive
                                    // because "bring the app forward" is harmless on Android and
                                    // destructive here.
                                    onBringToForeground = { graph.authBrowser.dismiss() },
                                    // No activity to recreate. A Compose scene is not restarted this way.
                                    onRecreateActivity = { logger.debug(LTag.CORE, "Nothing to recreate on iOS after a database reset") },
                                    autoShowNotificationSheet = false,
                                    onAutoShowConsumed = {},
                                    onOpenAlertKinds = { navigator.openAlertKinds() }
                                )
                            }
                        )
                    }
                }

                alarmScreen?.let { alert ->
                    Box(modifier = Modifier.fillMaxSize().takeAllTouches()) {
                        AlertScreen(
                            alerts = graph.alerts,
                            source = alert.source,
                            key = alert.key,
                            uel = graph.uel,
                            onClose = { graph.alertPlatform.alarmScreenClosed(alert.source, alert.key) }
                        )
                    }
                    // The edge swipe would otherwise go back in the app under the screen. The alarm is
                    // answered with its buttons; it closes by itself when the alert ends.
                    NavigationBackHandler(
                        state = rememberNavigationEventState(NavigationEventInfo.None),
                        isBackEnabled = true,
                        onBackCompleted = {}
                    )
                }
            }
        }
    }
    }
}

/** One line, one shape, so a run makes it obvious which platform callbacks are still placeholders. */
private fun AAPSLogger.notWiredYet(what: String) = error(LTag.CORE, "Not wired up on iOS yet: $what")

/**
 * The app icon, or the plain AAPS mark when the bundle would not give one up.
 *
 * A fallback rather than nothing on screen: the About dialog and the drawer both have a place for
 * it, and an empty space there reads as a broken screen.
 */
/**
 * What is shown instead of the app while it is locked. An iOS app should not close itself, so after a
 * refusal the user needs a way to ask again: a blank screen looks like a broken app.
 */
@Composable
private fun AppLockedScreen(showRetry: Boolean, onRetry: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        // While the prompt is up, it says everything already
        if (showRetry) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(stringResource(CoreUiStrings.biometric_title), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onRetry) { Text(stringResource(CoreUiStrings.retry)) }
            }
        }
    }
}

@Composable
private fun AppIconImage(icon: ImageBitmap?, modifier: Modifier) {
    if (icon != null) Image(bitmap = icon, contentDescription = null, modifier = modifier)
    else Icon(imageVector = IcAaps, contentDescription = null, modifier = modifier)
}

/**
 * Runs an action only when the user clears the protection it sits behind.
 *
 * The same shape as desktop's `Main.kt` and Android's `navigator.guarded`. Named rather than written
 * inline at the call site so it can be tested: this used to be `{ _, action -> action() }`, left over
 * from when iOS had no `ProtectionCheck` of its own, and it ran **every** protected action without
 * asking - bolus entry and settings edits included. That is invisible on a device with protection
 * turned off, which is most of them, so it is worth a test rather than a look.
 *
 * Anything other than [ProtectionResult.GRANTED] - denied, or cancelled by backing out of the prompt
 * - must not run the action.
 */
internal fun guardedBy(protectionCheck: ProtectionCheck): (ProtectionCheck.Protection, () -> Unit) -> Unit =
    { protection, action ->
        protectionCheck.requestProtection(protection) { result ->
            if (result == ProtectionResult.GRANTED) action()
        }
    }

/**
 * Words a user can act on, for the two failures of the settings store. Both are normal events rather
 * than bugs. Any other failure gets none: its message is the useful part, and the screen shows it.
 */
private fun failureExplanation(error: Throwable): List<String> = when (error) {
    is StoreUnreadableException     -> listOf(
        "Your settings on this phone cannot be read. They are encrypted with a key kept in the Keychain of this " +
            "phone, and that key does not open them. This happens when the Keychain was reset, or when the file " +
            "is damaged.",
        "Start fresh moves the old file aside (it is kept) and starts with empty settings. " +
            "You then need to pair with the master again."
    )

    is KeychainUnavailableException -> listOf(
        "The Keychain did not answer. AAPS keeps the key to your settings there. Unlock the phone and try again."
    )

    else                            -> emptyList()
}

/**
 * Takes every touch, so the app under the alarm screen cannot be used through it. Being hit at all is enough: the
 * touch then stops here and does not reach what is drawn under it.
 */
private fun Modifier.takeAllTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent()
    }
}
