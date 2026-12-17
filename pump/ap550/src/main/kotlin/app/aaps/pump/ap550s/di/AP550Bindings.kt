package app.aaps.pump.ap550s.di

import android.content.Context
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.database.AppRepository
import app.aaps.pump.ap550s.AP550Pump
import app.aaps.pump.ap550s.AP550PumpPlugin
import app.aaps.pump.ap550s.comm.Ap550MessageDeps
import app.aaps.pump.ap550s.database.Ap550HistoryDatabase
import app.aaps.pump.ap550s.database.Ap550HistoryRecordDao
import app.aaps.pump.ap550s.utils.ConnectUtil
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provider
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope

/**
 * The dependency set the protocol message classes need, and the driver's own history database.
 *
 * The message classes (MessageBase and its Msg* subclasses) take [Ap550MessageDeps] in their
 * constructor - the same set of dependencies the original driver injected through Dagger's
 * HasAndroidInjector. [MessageHashTableAP550] is constructed by Metro through its own
 * @Inject constructor, so it needs no provider here.
 *
 * The history database lives in this module rather than in the app, for the same reason the Dana
 * one does - nothing here needs the app, so the app names no AP550 type.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object AP550Bindings {

    // ----- protocol messages -----

    @Provides
    @SingleIn(AppScope::class)
    fun provideAp550MessageDeps(
        context: Context,
        aapsLogger: AAPSLogger,
        dateUtil: DateUtil,
        ap550Pump: AP550Pump,
        ap550PumpPluginProvider: Provider<AP550PumpPlugin>,
        rxBus: RxBus,
        rh: ResourceHelper,
        activePlugin: ActivePlugin,
        configBuilder: ConfigBuilder,
        commandQueue: CommandQueue,
        detailedBolusInfoStorage: DetailedBolusInfoStorage,
        temporaryBasalStorage: TemporaryBasalStorage,
        notificationManager: NotificationManager,
        constraintChecker: ConstraintsChecker,
        pumpSync: PumpSync,
        ap550HistoryRecordDao: Ap550HistoryRecordDao,
        uiInteraction: UiInteraction,
        profileFunction: ProfileFunction,
        repository: AppRepository,
        preferences: Preferences,
        persistenceLayer: PersistenceLayer,
        bolusProgressData: BolusProgressData,
        @ApplicationScope appScope: CoroutineScope
    ): Ap550MessageDeps = Ap550MessageDeps(
        context = context,
        aapsLogger = aapsLogger,
        dateUtil = dateUtil,
        ap550Pump = ap550Pump,
        pluginProvider = ap550PumpPluginProvider,
        rxBus = rxBus,
        rh = rh,
        activePlugin = activePlugin,
        configBuilder = configBuilder,
        commandQueue = commandQueue,
        detailedBolusInfoStorage = detailedBolusInfoStorage,
        temporaryBasalStorage = temporaryBasalStorage,
        notificationManager = notificationManager,
        constraintChecker = constraintChecker,
        pumpSync = pumpSync,
        ap550HistoryRecord = ap550HistoryRecordDao,
        uiInteraction = uiInteraction,
        profileFunction = profileFunction,
        repository = repository,
        preferences = preferences,
        persistenceLayer = persistenceLayer,
        bolusProgressData = bolusProgressData,
        scope = appScope
    )

    @Provides
    @SingleIn(AppScope::class)
    fun provideConnectUtil(): ConnectUtil = ConnectUtil()

    // ----- history database -----

    @Provides
    @SingleIn(AppScope::class)
    fun provideDatabase(context: Context): Ap550HistoryDatabase = Ap550HistoryDatabase.build(context)

    @Provides
    @SingleIn(AppScope::class)
    fun provideHistoryRecordDao(ap550HistoryDatabase: Ap550HistoryDatabase): Ap550HistoryRecordDao =
        ap550HistoryDatabase.historyRecordDao()
}
