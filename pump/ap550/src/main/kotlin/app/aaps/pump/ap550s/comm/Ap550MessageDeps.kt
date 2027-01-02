package app.aaps.pump.ap550s.comm

import android.content.Context
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.database.AppRepository
import app.aaps.pump.ap550s.AP550Pump
import app.aaps.pump.ap550s.AP550PumpPlugin
import app.aaps.pump.ap550s.database.Ap550HistoryRecordDao
import dev.zacsweers.metro.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob

/**
 * Dependencies the protocol message classes need.
 *
 * The original driver used `HasAndroidInjector` (Dagger) to inject these into [MessageBase]
 * field by field. This branch uses Metro, which has no injector-style entry point, so the
 * same set of dependencies is passed as one plain container: `MessageBase(deps)` exposes
 * them under the same names the message classes always referenced (`ap550Pump`, `rxBus`,
 * `aapsLogger`, ...), so the message code keeps the original shape.
 *
 * Provided as a single instance for the whole app in `AP550Bindings`.
 */
class Ap550MessageDeps(
    val context: Context,
    val aapsLogger: AAPSLogger,
    val dateUtil: DateUtil,
    val ap550Pump: AP550Pump,
    // Injected as a Provider to break the construction cycle: AP550PumpPlugin field-injects
    // Ap550MessageDeps, and the plugin is only resolved lazily at handleMessage time.
    val pluginProvider: Provider<AP550PumpPlugin>,
    val rxBus: RxBus,
    val rh: ResourceHelper,
    val activePlugin: ActivePlugin,
    val configBuilder: ConfigBuilder,
    val commandQueue: CommandQueue,
    val detailedBolusInfoStorage: DetailedBolusInfoStorage,
    val temporaryBasalStorage: TemporaryBasalStorage,
    val notificationManager: NotificationManager,
    val constraintChecker: ConstraintsChecker,
    val pumpSync: PumpSync,
    val ap550HistoryRecord: Ap550HistoryRecordDao,
    val uiInteraction: UiInteraction,
    val profileFunction: ProfileFunction,
    val repository: AppRepository,
    val preferences: Preferences,
    val persistenceLayer: PersistenceLayer,
    // Core-controlled bolus progress state; bolus progress frames must be reported through it
    // (updateProgress) so the UI progress dialog and the deliverTreatment success check see the
    // real delivered amount.
    val bolusProgressData: BolusProgressData,
    // Application-level scope for fire-and-forget work started from message handlers.
    // handleMessage runs on the BLE binder callback thread, which must never block on a
    // commandQueue suspend call: the command it waits for can only complete through a pump
    // reply delivered as a GATT callback, which queues behind the very same handler.
    val scope: CoroutineScope
) {
    val ap550PumpPlugin: AP550PumpPlugin get() = pluginProvider()

    // Off-callback scope for persistence/sync work started from message handlers. Every GATT
    // callback (pump replies, write completions, connection changes) is serialized on the BLE
    // binder thread, so blocking there on pumpSync/persistenceLayer delays all later replies.
    // The single-lane dispatcher keeps the calls in the order the frames arrived.
    @OptIn(ExperimentalCoroutinesApi::class)
    val messageSyncScope: CoroutineScope = CoroutineScope(
        scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) +
            Dispatchers.IO.limitedParallelism(1)
    )

    // Lets a suspend caller wait for pending handler-side persistence work (e.g. the plugin
    // right after sending a temp basal command) without blocking the BLE callback thread.
    suspend fun awaitPendingMessageSync() {
        val job = messageSyncScope.coroutineContext[Job] ?: return
        // Loop so tasks queued while we are waiting are covered too.
        while (true) {
            val pending = job.children.toList()
            if (pending.isEmpty()) return
            pending.forEach { it.join() }
        }
    }
}
