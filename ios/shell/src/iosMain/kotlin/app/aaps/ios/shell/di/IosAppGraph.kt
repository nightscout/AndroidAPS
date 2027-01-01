package app.aaps.ios.shell.di

import app.aaps.appshell.start.AppStartSequence
import app.aaps.core.interfaces.alerts.LocalAlertUtils
import app.aaps.core.interfaces.bgQualityCheck.BgQualityCheck
import app.aaps.core.interfaces.clientcontrol.ClientControlActionDispatcher
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.constraints.Objectives
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.di.APS
import app.aaps.core.interfaces.di.NotNSClient
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.maintenance.PrefsFileInfo
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.overview.graph.OverviewDataCache
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginPermissions
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.protection.ExportPasswordDataStore
import app.aaps.core.interfaces.protection.PasswordCheck
import app.aaps.core.interfaces.protection.PasswordHasher
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.ui.SnackbarHostPresence
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.ui.UiRestart
import app.aaps.core.interfaces.ui.UrlOpener
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.fabric.CrashReporter
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.VisibilityContext
import app.aaps.core.objects.di.CoreObjectsGraph
import app.aaps.core.ui.compose.pump.PumpCommunicationStatus
import app.aaps.database.AppRepository
import app.aaps.database.di.IosAppDatabaseBuilder
import app.aaps.implementation.maintenance.KeepAliveRunner
import app.aaps.implementation.maintenance.cloud.AuthBrowser
import app.aaps.implementation.plugin.IosPermissionStatus
import app.aaps.implementation.alerts.IosAlertPlatform
import app.aaps.implementation.alerts.PumpUnreachableBooking
import app.aaps.implementation.receivers.IosReceiverStatusStore
import app.aaps.plugins.automation.AutomationRuntime
import app.aaps.plugins.configuration.setupwizard.SWDefinition
import app.aaps.plugins.sync.nsclientV3.ws.NsConnection
import app.aaps.plugins.sync.nsclientV3.ws.NsSocketFactory
import app.aaps.shared.clientbindings.ClientGraphBindings
import app.aaps.shared.clientbindings.ClientHistoryWindowGraph
import app.aaps.ui.compose.overview.chips.ChipsViewModel
import app.aaps.ui.compose.overview.graphs.GraphViewModel
import app.aaps.ui.search.BuiltInSearchables
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metrox.viewmodel.MetroViewModelMultibindings
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope

/**
 * The real app's object graph on iOS - the counterpart of `AppRootGraph` in `:app`.
 *
 * [IosProbeGraph] answers "can Metro build this class at all". This one answers the question after
 * it: can the app itself be assembled and shown. They share every leaf through
 * [IosPlatformBindings] and differ only in what they expose and which database file they open.
 *
 * ## What is real and what is not
 *
 * Almost everything below is production AAPS code. The exceptions live in
 * `app.aaps.ios.shell.missing` and are there so this graph can be built at all: each one satisfies
 * a binding iOS has no implementation for yet, logs loudly when touched, and refuses to invent an
 * answer that a screen would act on. They are listed in `_docs/ios_blockers.md` and are meant to be
 * deleted one at a time.
 *
 * [CoreObjectsGraph] and [ClientGraphBindings] are plain binding containers rather than contributed
 * ones, so the graph names them - the same way `AppRootGraph` takes `CoreObjectsGraph` on Android.
 * Both are objects, so they go in `bindingContainers`: Metro calls their `@Provides` directly and
 * needs no instance from the factory.
 */
@DependencyGraph(AppScope::class, bindingContainers = [CoreObjectsGraph::class, ClientGraphBindings::class])
interface IosAppGraph : MetroViewModelMultibindings {

    // Everything AapsAppRoot needs.
    val config: Config
    val preferences: Preferences

    /**
     * Exposed so startup can read the reporting opt-out through [FabricPrivacy.fabricEnabled] and
     * push it into Crashlytics, rather than through [preferences], which answers the shared default
     * for this Simple-Mode-defaulted key.
     */
    val fabricPrivacy: FabricPrivacy

    /** Collected by the composition root, which rebuilds when it moves. */
    val uiRestart: UiRestart
    val dateUtil: DateUtil
    val decimalFormatter: DecimalFormatter
    val profileUtil: ProfileUtil
    val passwordHasher: PasswordHasher
    val passwordCheck: PasswordCheck

    /**
     * Real protection now, not the placeholder that granted everything.
     * `ProtectionCheckImpl` moved to commonMain, and `AapsAppRoot` places `ProtectionHost`, so the
     * request published here is rendered rather than left waiting.
     */
    val protectionCheck: ProtectionCheck
    val exportPasswordDataStore: ExportPasswordDataStore
    val visibilityContext: VisibilityContext
    val nsClient: NsClient
    val rxBus: RxBus
    val snackbarHostPresence: SnackbarHostPresence
    val clientControlActionDispatcher: ClientControlActionDispatcher

    // Shared pieces the navigation graph reads.
    val activePlugin: ActivePlugin
    val pluginPermissions: PluginPermissions
    val textResolver: TextResolver
    val configBuilder: ConfigBuilder
    val prefsFileInfo: PrefsFileInfo
    val persistenceLayer: PersistenceLayer
    val logger: AAPSLogger

    /**
     * The factory for a history browsing window.
     *
     * Declared here rather than discovered: a `@GraphExtension` is only reachable through an
     * accessor its parent graph states, the same way `AppRootGraph` states this one. Without it the
     * factory looks like an ordinary missing binding, which is exactly how it first failed.
     *
     * Each window it creates is a separate scope with its own calculation objects - see
     * [ClientHistoryWindowGraph] for why that matters. Shared with desktop.
     */
    val historyWindowFactory: ClientHistoryWindowGraph.Factory

    /** The loop's own calculator and cache, exposed so a test can prove a window does not share them. */
    val iobCobCalculator: IobCobCalculator

    /**
     * The shared app start, the same one `MainApp` and the desktop `Main` run.
     *
     * It owns the order of everything that happens at start up, the plugin registration included, so
     * the shell only launches it and gives it an [app.aaps.appshell.start.AppStartPlatform]. Nothing
     * else here fills `PluginStore.plugins` any more - the sequence does, after the migrations.
     */
    val appStartSequence: AppStartSequence

    /**
     * Plugins that register themselves with `@ContributesIntoMap`, keyed by their order.
     *
     * The unqualified bucket. [contributedPumpDriverPlugins] is the second one, and because there
     * are now two, the shell merges them through
     * [app.aaps.appshell.start.mergePlugins] exactly as `MetroGraphs` does on Android, rather than
     * adding the maps together. A bucket cannot see another bucket's contributions, so two plugins
     * on one order key, or one plugin contributed by both, is silent without that check - and
     * silently dropping a pump driver is not a failure anyone would notice until the pump was gone.
     */
    val contributedPlugins: Map<Int, PluginBase>

    /**
     * The pump drivers, keyed by their order. CareLevo registers here through
     * `CarelevoIosRegistration`, Dana RS and Dana-i through `DanaRSIosRegistration`, the Diaconn
     * G8 through `DiaconnIosRegistration`, the Equil through `EquilIosRegistration`, the Medtrum through `MedtrumIosRegistration`.
     *
     * `@Multibinds(allowEmpty = true)` for the reason `AppRootGraph` gives: a map with no
     * contributions has no binding at all, and Metro reports "no binding found" rather than an empty
     * map. Every other driver is still Android-only, so on a build without these drivers this is
     * legitimately empty.
     */
    @Multibinds(allowEmpty = true)
    @PumpDriver
    val contributedPumpDriverPlugins: Map<Int, PluginBase>

    /**
     * Plugins that a follower does not get. Empty on iOS today - `VersionChecker`, OpenHumans and
     * Tidepool are all Android-only - and declared so that the graph can be built for a master,
     * where `!config.AAPSCLIENT` makes `:app` merge this bucket too.
     */
    @Multibinds(allowEmpty = true)
    @NotNSClient
    val contributedNotNsClientPlugins: Map<Int, PluginBase>

    /**
     * Plugins only the full app gets, merged when `config.APS` - the same condition `:app` uses.
     *
     * On iOS this holds `ObjectivesPlugin` and `StorageConstraintPlugin`. Android has a third,
     * `SignatureVerifierPlugin`, which is Android-only: it checks the APK signature, and there is no
     * APK here. `allowEmpty` for the same reason as the buckets above, so the graph still builds if
     * both ever move elsewhere.
     *
     * The loop and the three openAPS plugins are not in here. They are unqualified, so they are in
     * [contributedPlugins] and a follower builds them too; what keeps a follower from looping is
     * `APS`, not which bucket a plugin sits in.
     */
    @Multibinds(allowEmpty = true)
    @APS
    val contributedApsPlugins: Map<Int, PluginBase>
    val automationRuntime: AutomationRuntime
    /** The 5-minute checks shared with Android, run by `IosStartPlatform.startKeepAlive` on [appScope]. */
    val keepAliveRunner: KeepAliveRunner

    /** The wall clock, for waits that have to follow the time of day. */
    val clock: Clock

    /**
     * The local alarms, for one call Android makes and this shell has to make too:
     * `preSnoozeAlarms` holds the pump unreachable alarm back for five minutes so the first Nightscout
     * round can land before the database is judged out of date.
     */
    val localAlertUtils: LocalAlertUtils

    /** The pump unreachable alarm for the time when AAPS does not run. Only iOS starts it. */
    val pumpUnreachableBooking: PumpUnreachableBooking

    /**
     * The Nightscout websocket, so that coming back from a suspension can replace it. iOS freezes
     * the socket with the process and no close event is ever seen, so nothing else notices it is
     * dead - see `IosForegroundWatcher`.
     */
    val nsConnection: NsConnection
    val appScope: CoroutineScope
    val swDefinition: SWDefinition
    val builtInSearchables: BuiltInSearchables

    /**
     * These two view models are assisted, not contributed: they are built with the overview data
     * cache rather than from the map, so `metroViewModel()` cannot find them. Android reaches them
     * the same way, through their own factories.
     */
    val graphViewModelFactory: GraphViewModel.Factory
    val chipsViewModelFactory: ChipsViewModel.Factory
    val overviewDataCache: OverviewDataCache

    // What the overview needs beyond the above. `Objectives` and `PumpCommunicationStatus` became
    // available when ObjectivesPlugin and the pump status moved to commonMain.
    val objectives: Objectives
    val bgQualityCheck: BgQualityCheck
    val uiInteraction: UiInteraction
    val bolusProgressData: BolusProgressData
    val commandQueue: CommandQueue
    val pumpCommunicationStatus: PumpCommunicationStatus
    /** Concrete, not the interface: the app has to start the battery watch, which is iOS-only. */
    val receiverStatusStore: IosReceiverStatusStore

    /** What iOS says about notifications, Bluetooth and location, for the permission sheet. */
    val permissionStatus: IosPermissionStatus

    val urlOpener: UrlOpener

    /** Where a Google sign in is shown. Not [urlOpener] - see `AuthBrowser` for why they differ. */
    val authBrowser: AuthBrowser
    val notificationManager: NotificationManager

    /** What the user did, for the pump alert screen's buttons. */
    val uel: UserEntryLogger

    /**
     * Pump alerts, and the iOS half of them.
     *
     * The concrete class as well as the interface, because the alarm screen is not a window iOS can
     * open: [IosAlertPlatform.alarmScreen] says which alert wants it and `AapsAppHost` shows
     * `AlertScreen` for it. Everything else - the card, the sound, the silence, the re-ring -
     * is the shared `AlertsImpl` behind [alerts], the same as on Android.
     */
    val alerts: Alerts
    val alertPlatform: IosAlertPlatform

    /**
     * The view model maps come from [MetroViewModelMultibindings], the same interface `AppRootGraph`
     * implements. `ClientViewModelFactory` turns them into the factory `metroViewModel()` asks for:
     * Android reaches that through the `Application` object, and iOS has no ambient equivalent, so
     * the host provides it as `LocalMetroViewModelFactory` around the shared UI.
     */

    /**
     * The app's own database, under the name the app uses rather than the probe's.
     *
     * The logger is passed in so that a database that could not be moved out of Documents says so in
     * `aaps.log`, where it will actually be read. `:database:impl` cannot see `AAPSLogger` itself.
     */
    /**
     * The emulated pumps of this app run, kept outside the graph so a test that restarts the app can
     * hand the old one back. iOS has no such test, so it is simply made here - one holder per graph,
     * which means new emulated pumps on every app start, exactly as production does on Android.
     *
     * `CarelevoBleBindings`, `DanaRSTransportBindings` and `EquilTransportBindings` need it to decide
     * between the emulated pump and the phone's Bluetooth.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun pumpEmulators(): PumpEmulators = PumpEmulators()

    @Provides
    @SingleIn(AppScope::class)
    fun repository(aapsLogger: AAPSLogger): AppRepository =
        IosAppDatabaseBuilder(
            log = { failed, message ->
                if (failed) aapsLogger.error(LTag.DATABASE, message) else aapsLogger.debug(LTag.DATABASE, message)
            }
        ).provideAppRepository("aaps-ios.db")

    @DependencyGraph.Factory
    fun interface Factory {

        fun create(
            /**
             * The Nightscout socket, handed in by the app because it is written in Swift.
             *
             * Every other platform contributes its own: `SocketIoNsSocketFactory` in `jvmSharedMain`
             * carries `@ContributesBinding` and Android and desktop pick it up for free. iOS cannot,
             * because the implementation is `SwiftNsSocketFactory` on `socket.io-client-swift` - the
             * same project's client as the Java one, which is what keeps both platforms speaking to
             * Nightscout identically - and a Swift class cannot carry a Kotlin annotation.
             *
             * So it arrives here instead. Until it did, iOS had a placeholder that returned null and
             * the client simply never connected, while desktop worked.
             */
            @Provides nsSocketFactory: NsSocketFactory,
            /**
             * Firebase Crashlytics, handed in for the same reason as the socket: the implementation
             * is a Swift class on the Firebase Apple SDK, and a Swift class cannot carry a Kotlin
             * annotation. `FabricPrivacyImpl` takes it and reports through it.
             */
            @Provides crashReporter: CrashReporter
        ): IosAppGraph
    }
}
