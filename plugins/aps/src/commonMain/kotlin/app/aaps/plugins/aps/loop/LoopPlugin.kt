package app.aaps.plugins.aps.loop

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.DS
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.APSResult
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.Loop.LastRun
import app.aaps.core.interfaces.aps.SmbIntervalGate
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.constraints.PluginConstraints
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpStatusProvider
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.SmbPause
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventAcceptOpenLoopChange
import app.aaps.core.interfaces.rx.events.EventLoopUpdateGui
import app.aaps.core.interfaces.rx.events.EventMobileToWear
import app.aaps.core.interfaces.rx.events.EventNewOpenLoopNotification
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.aps.IsfForCarbs
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.objects.extensions.asAnnouncement
import app.aaps.core.objects.extensions.convertedToAbsolute
import app.aaps.core.objects.extensions.convertedToPercent
import app.aaps.core.objects.extensions.jsonObject
import app.aaps.core.objects.extensions.plannedRemainingMinutes
import app.aaps.core.objects.extensions.with
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcLoopClosed
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.plugins.aps.ApsStrings
import app.aaps.plugins.aps.loop.events.EventLoopSetLastRunGui
import app.aaps.plugins.aps.loop.extensions.jsonObject
import app.aaps.plugins.aps.loop.runningMode.RunningModeReconciler
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import dev.zacsweers.metro.IntKey as MetroIntKey

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@MetroIntKey(200)
@ContributesBinding(AppScope::class, binding = binding<Loop>())
@SingleIn(AppScope::class)
@Inject
class LoopPlugin(
    aapsLogger: AAPSLogger,
    private val rxBus: RxBus,
    private val preferences: Preferences,
    private val config: Config,
    private val constraintChecker: ConstraintsChecker,
    override val rh: TextResolver,
    private val profileFunction: ProfileFunction,
    private val commandQueue: CommandQueue,
    private val activePlugin: ActivePlugin,
    private val processedTbrEbData: ProcessedTbrEbData,
    private val receiverStatusStore: ReceiverStatusStore,
    private val fabricPrivacy: FabricPrivacy,
    private val dateUtil: DateUtil,
    private val uel: UserEntryLogger,
    private val persistenceLayer: PersistenceLayer,
    notificationManager: NotificationManager,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val pumpStatusProvider: PumpStatusProvider,
    private val ch: ConcentrationHelper,
    private val loopNotifier: LoopNotifier,
    private val runningModeReconciler: RunningModeReconciler,
    private val smbPause: SmbPause,

    @ApplicationScope private val appScope: CoroutineScope
) : PluginBase(
    PluginDescription()
        .mainType(PluginType.LOOP)
        .composeContent { plugin ->
            app.aaps.plugins.aps.loop.compose.LoopComposeContent(
                loop = plugin as Loop,
                rxBus = rxBus,
                rh = rh,
                dateUtil = dateUtil,
                aapsLogger = aapsLogger,
                preferences = preferences
            )
        }
        .icon(IcLoopClosed)
        .pluginName(CoreUiStrings.loop)
        // Only a build with an APS of its own may run the loop, and it is not the user's to switch off
        // where there is one. Both directions matter: without the forced-off half, a client that imports a
        // master's settings gets ConfigBuilder_Enabled_LOOP_* = true and runs the algorithm on synced data.
        // See #5145.
        .enforceEnabledOnlyWhen { config.APS }
        .description(ApsStrings.description_loop),
    aapsLogger, rh, notificationManager
), Loop, PluginConstraints {

    // Volatile: this is now the only gate against a second automatic loop run for the same BG. It is
    // written by the calculation worker thread and read by the next one, which may be a different one.
    @Volatile override var lastBgTriggeredRun: Long = 0
    private var carbsSuggestionsSuspendedUntil: Long = 0
    private var prevCarbsreq = 0
    override var lastRun: LastRun? = null
    override var closedLoopEnabled: Constraint<Boolean>? = null

    // Debounces the device-status upload. Was a Handler on its own HandlerThread; a Job on the app
    // scope does the same and is the only part of this class that was ever Android.
    private var deviceStatusJob: Job? = null

    /**
     * The deferred loop re-run scheduled when an SMB fails, held so [onStop] can take it back.
     *
     * It used to be a bare `appScope.launch`, which nothing owned: the plugin could be stopped and its
     * pump driver torn down, and a second later this would still wake up and run a loop that queues
     * commands against the driver being dismantled. A settings import does exactly that - stop, apply,
     * start - so the one-second delay lands squarely in the window.
     *
     * Replaced rather than stacked, the same way [scheduleBuildAndStoreDeviceStatus] debounces. Two
     * failures inside a second would otherwise schedule two re-runs, and `invokeMutex` would then run
     * them back to back for no benefit. Holding only the latest job also means there is never an older
     * one left that nothing can cancel.
     */
    // internal, not private, so the test can see it was really cancelled. The scan test only checks
    // that this site is DECLARED, not that the job is owned, so without this there is nothing pinning
    // the fix - a later edit could go back to a bare launch and the scan would still pass.
    internal var smbFallbackJob: Job? = null

    // The collectors onStart puts on the application scope. That scope outlives the plugin, so onStop
    // has to cancel them by hand or they keep running - and a later onStart stacks a second pair on top,
    // so one temp-target change would then invoke the loop twice.
    private val collectors = mutableListOf<Job>()

    // Serializes loop runs. Master's invoke() was @Synchronized; the suspend migration dropped that
    // (and @Synchronized cannot span suspension points). invoke() is reachable concurrently — the
    // per-BG PostCalculationRunner, the Accept-temp button, loop pull-to-refresh, the temp-target
    // change flow, and the deferred SMB fallback — so without this lock two runs can overlap and
    // double-apply or mis-order TBR/SMB commands. Not reentrant: the SMB fallback re-invoke is
    // deferred (postDelayed + appScope.launch) and runs after the current run releases the lock.
    private val invokeMutex = Mutex()

    // Serializes running-mode reconciliation. runningModePreCheck() is a read-check-write across two
    // separate IO calls, and its triggers (the pump-status collector and invoke()) can arrive together, so
    // without this two of them read the same stale mode and each writes its own row.
    private val reconcileMutex = Mutex()

    @OptIn(FlowPreview::class)
    override suspend fun onStart() {
        super.onStart()
        // TempTarget changes
        persistenceLayer.observeChanges(TT::class)
            // Skip db change of ending previous TT
            .debounce(10.seconds)
            // try/catch keeps this app-lifetime subscription alive: an uncaught throw in onEach would
            // permanently cancel the collection (invoke() is try/finally, not try/catch, so it propagates).
            .onEach {
                try {
                    invoke("TempTargetChange", true)
                } catch (e: Exception) {
                    aapsLogger.error(LTag.APS, "invoke on TempTarget change failed", e)
                }
            }
            .launchIn(appScope).also(collectors::add)
        // Pump-state changes (suspend/resume, typically detected on a status read): reconcile the running
        // mode promptly instead of waiting for the next loop/keepalive tick (~5 min). EventPumpStatusChanged
        // is fired centrally by the command queue after every command, so it is pump-agnostic and arrives
        // exactly when isSuspended() may have flipped. This is one of only two triggers for the pre-check
        // (the other is invoke()); it is deliberately NOT reached from a read of the mode any more, and
        // reconcileMutex keeps the two triggers from racing each other. It emits only EventRefreshOverview —
        // never EventPumpStatusChanged — so there is no feedback loop, and the debounce collapses
        // connection chatter.
        rxBus.toFlow(EventPumpStatusChanged::class)
            .debounce(1.seconds)
            .onEach {
                try {
                    runningModePreCheck()
                } catch (e: Exception) {
                    aapsLogger.error(LTag.APS, "runningModePreCheck on pump status change failed", e)
                }
            }
            .launchIn(appScope).also(collectors::add)
    }

    override suspend fun onStop() {
        deviceStatusJob?.cancel()
        // The deferred SMB fallback re-runs the loop a second later, so without this it fires into the
        // restart window and queues commands against a driver being torn down.
        smbFallbackJob?.cancel()
        smbFallbackJob = null
        collectors.forEach { it.cancel() }
        collectors.clear()
        super.onStop()
    }

    override suspend fun minutesToEndOfSuspend(): Int =
        runningModeRecord().let { runningMode ->
            when {
                runningMode.mode.pausesLoopExecution().not() -> 0
                runningMode.isTemporary()                    -> T.msecs(runningMode.timestamp + runningMode.duration - dateUtil.now()).mins().toInt()
                else                                         -> Int.MAX_VALUE
            }
        }

    override suspend fun runningMode(): RM.Mode = runningModeRecord().mode

    /**
     * A pure read. It used to call [runningModePreCheck] first, which made every reader of the mode a
     * writer - and there are about 36 of them, across ViewModels, the Glance widget, wear, KeepAliveWorker,
     * SMS and automation. One pump suspend wakes many of them at once through the central
     * `EventPumpStatusChanged`, they all read the pre-suspend mode before any of them commits, and each
     * inserts its own row: that was the duplicate `Pump suspended` history. Reconciliation now has its own
     * triggers - see [runningModePreCheck].
     */
    override suspend fun runningModeRecord(): RM = persistenceLayer.getRunningModeActiveAt(dateUtil.now())

    override suspend fun allowedNextModes(): List<RM.Mode> {
        if (profileFunction.isProfileValid("allowedNextModes").not()) return emptyList()
        val modes = when (runningMode()) {
            RM.Mode.DISABLED_LOOP     ->
                mutableListOf(RM.Mode.OPEN_LOOP, RM.Mode.CLOSED_LOOP, RM.Mode.CLOSED_LOOP_LGS, RM.Mode.DISCONNECTED_PUMP, RM.Mode.SUPER_BOLUS)

            RM.Mode.OPEN_LOOP         -> mutableListOf(RM.Mode.DISABLED_LOOP, RM.Mode.CLOSED_LOOP, RM.Mode.CLOSED_LOOP_LGS, RM.Mode.DISCONNECTED_PUMP, RM.Mode.SUSPENDED_BY_USER, RM.Mode.SUPER_BOLUS)
            RM.Mode.CLOSED_LOOP       -> mutableListOf(RM.Mode.DISABLED_LOOP, RM.Mode.OPEN_LOOP, RM.Mode.CLOSED_LOOP_LGS, RM.Mode.DISCONNECTED_PUMP, RM.Mode.SUSPENDED_BY_USER, RM.Mode.SUPER_BOLUS)
            RM.Mode.CLOSED_LOOP_LGS   -> mutableListOf(RM.Mode.DISABLED_LOOP, RM.Mode.OPEN_LOOP, RM.Mode.CLOSED_LOOP, RM.Mode.DISCONNECTED_PUMP, RM.Mode.SUSPENDED_BY_USER, RM.Mode.SUPER_BOLUS)
            RM.Mode.SUPER_BOLUS       -> mutableListOf(RM.Mode.DISCONNECTED_PUMP, RM.Mode.RESUME)
            // The same temporary mode is allowed again: it means "new duration from now" (extend).
            RM.Mode.DISCONNECTED_PUMP -> mutableListOf(RM.Mode.DISCONNECTED_PUMP, RM.Mode.RESUME)
            RM.Mode.SUSPENDED_BY_DST  -> mutableListOf(RM.Mode.DISCONNECTED_PUMP)
            RM.Mode.SUSPENDED_BY_PUMP -> mutableListOf() // handled independently
            RM.Mode.SUSPENDED_BY_USER -> mutableListOf(RM.Mode.DISCONNECTED_PUMP, RM.Mode.SUSPENDED_BY_USER, RM.Mode.RESUME)
            RM.Mode.RESUME            -> error("Invalid mode")
        }
        if (constraintChecker.isLoopInvocationAllowed().value().not()) {
            modes.remove(RM.Mode.OPEN_LOOP)
            modes.remove(RM.Mode.CLOSED_LOOP)
            modes.remove(RM.Mode.CLOSED_LOOP_LGS)
        }
        if (constraintChecker.isClosedLoopAllowed().value().not()) {
            modes.remove(RM.Mode.CLOSED_LOOP)
        }
        return modes
    }

    /**
     * A precondition that is reported rather than enforced.
     *
     * These used to be `assert`, which is not one behaviour across platforms. The JVM checks
     * assertions only under `-ea`, which Android never sets, so on a phone they have always done
     * nothing. Kotlin/Native turns them on in a **debug** binary, so the very same lines threw
     * `AssertionError` on iOS - out of the middle of a running mode change, failing a user action
     * that Android completes without complaint. A precondition that is ignored on one platform and
     * aborts on another is worse than one that only reports, especially where the failure lands on
     * the insulin path.
     *
     * Logging is the behaviour worth keeping of the two. Every case below is a combination the UI is
     * meant to prevent and the code that follows already copes with; what was missing was any way to
     * learn that a caller had got it wrong, which `assert` never provided on Android either.
     */
    private inline fun expected(condition: Boolean, message: () -> String) {
        if (!condition) aapsLogger.error(LTag.CORE, "Running mode precondition failed: ${message()}")
    }

    override suspend fun handleRunningModeChange(newRM: RM.Mode, action: Action, source: Sources, listValues: List<ValueWithUnit>, durationInMinutes: Int, profile: Profile): Boolean {
        val now = dateUtil.now()
        val currentRM = runningModeRecord()
        if (currentRM.mode == RM.Mode.SUSPENDED_BY_PUMP) {
            // do nothing. Handled in runningModePreCheck
            return false
        }
        // Preconditions (hardcoded logic). Logged rather than asserted - see `expected`.
        expected(!newRM.mustBeTemporary() || durationInMinutes > 0) { "$newRM must be temporary but duration is $durationInMinutes" }
        expected(!newRM.isLoopRunning() || durationInMinutes == 0) { "$newRM is a running mode but carries duration $durationInMinutes" }
        expected(newRM != RM.Mode.RESUME || currentRM.isTemporary()) { "RESUME from a permanent mode ${currentRM.mode}" }

        // Change running mode
        when (newRM) {
            // Modes with zero temping
            RM.Mode.SUPER_BOLUS, RM.Mode.DISCONNECTED_PUMP                                         -> {
                goToZeroTemp(durationInMinutes = durationInMinutes, mode = newRM, action = action, source = source, listValues = listValues)
                endReplacedTemporaryMode(currentRM, newRM, now, action, source)
                return true
            }

            RM.Mode.SUSPENDED_BY_PUMP                                                              -> {} // handled in runningModePreCheck()
            RM.Mode.DISABLED_LOOP, RM.Mode.CLOSED_LOOP, RM.Mode.OPEN_LOOP, RM.Mode.CLOSED_LOOP_LGS -> {
                val inserted = persistenceLayer.insertOrUpdateRunningMode(
                    runningMode = RM(
                        timestamp = now,
                        mode = newRM,
                        autoForced = false,
                        duration = T.mins(durationInMinutes.toLong()).msecs()
                    ),
                    action = action,
                    source = source,
                    listValues = listValues
                )
                rxBus.send(EventRefreshOverview("handleRunningModeChange"))
                return inserted.inserted.isNotEmpty()
            }

            RM.Mode.SUSPENDED_BY_USER, RM.Mode.SUSPENDED_BY_DST                                    -> {
                suspendLoop(
                    mode = newRM,
                    autoForced = false,
                    reasons = null,
                    durationInMinutes = durationInMinutes,
                    action = action,
                    source = source,
                    listValues = listValues
                )
                endReplacedTemporaryMode(currentRM, newRM, now, action, source)
                return true
            }

            RM.Mode.RESUME                                                                         -> {
                // Cancel temporary mode if really temporary. The RunningModeReconciler observes
                // the DB change and cancels any zero-TBR left by a zero-delivery mode; no inline
                // commandQueue call needed here.
                val updated = persistenceLayer.cancelCurrentRunningMode(
                    timestamp = now,
                    action = action,
                    source = source
                )
                rxBus.send(EventRefreshOverview("handleRunningModeChange"))
                return updated.updated.isNotEmpty()
            }
        }
        return false
    }

    /**
     * Bring the running mode into line with the pump state and the constraints, writing a new mode row if
     * they disagree.
     *
     * This is a write, so it must NOT be called from a read of the mode - see [runningModeRecord]. It has
     * two triggers instead: the `EventPumpStatusChanged` collector in [onStart], and the start of
     * [invoke], which reconciles before the loop reads the mode and decides anything.
     *
     * The constraint branches therefore apply at the next loop run rather than the next time some screen
     * happens to read the mode. That is a display lag of at most one cycle and nothing more: the loop
     * reconciles before it acts, and `constraintChecker` is consulted again for the dosing decision
     * itself, so no decision is ever taken on a stale mode.
     *
     * [reconcileMutex] keeps two triggers from doing the read-check-write at the same time. The lock is
     * safe here only because this is off the read path: on it, the mode had about 36 readers, four of them
     * blocking with `runBlocking`, and it was re-entered from inside [invokeMutex].
     */
    suspend fun runningModePreCheck() = reconcileMutex.withLock { reconcileRunningMode() }

    override suspend fun verifyZeroDelivery() = runningModeReconciler.verifyZeroDelivery()

    /**
     * The body of [runningModePreCheck]. Call it only with [reconcileMutex] held.
     *
     * Written as a loop rather than the recursive call it used to be: ending a SUSPENDED_BY_PUMP mode has
     * to re-run the other conditions, and `Mutex` is not reentrant, so recursing here would deadlock.
     */
    private suspend fun reconcileRunningMode() {
        while (true) {
            val runningMode = persistenceLayer.getRunningModeActiveAt(dateUtil.now())
            val closedLoopAllowed = constraintChecker.isClosedLoopAllowed()
            val loopInvocationAllowed = constraintChecker.isLoopInvocationAllowed()
            val lgsModeForced = constraintChecker.isLgsForced()

            // Pump-state reconciliation: only on the device that actually owns the pump.
            // Followers (config.APS=false) must not react to their own local activePump.isSuspended()
            // state because they have no real pump — doing so rewrites NS-synced SUSPENDED_BY_PUMP
            // rows with garbage durations and triggers a cross-device feedback loop.
            if (config.APS) {
                // Suspended pump found but suspended running mode not set
                if (activePlugin.activePump.isSuspended() && runningMode.mode != RM.Mode.SUSPENDED_BY_PUMP) {
                    suspendLoop(
                        mode = RM.Mode.SUSPENDED_BY_PUMP,
                        autoForced = true,
                        reasons = rh.gs(InterfacesStrings.pumpsuspended),
                        durationInMinutes = Int.MAX_VALUE,
                        action = Action.SUSPEND,
                        source = Sources.Loop
                    )
                    rxBus.send(EventRefreshOverview("runningModePreCheck"))
                    return
                }
                // Pump not suspended anymore but running mode is suspended by pump -> end running mode
                if (!activePlugin.activePump.isSuspended() && runningMode.mode == RM.Mode.SUSPENDED_BY_PUMP) {
                    runningMode.duration = dateUtil.now() - runningMode.timestamp
                    persistenceLayer.insertOrUpdateRunningMode(
                        runningMode = runningMode,
                        action = Action.PUMP_RUNNING,
                        source = Sources.Loop,
                        listValues = listOf(ValueWithUnit.SimpleString(rh.gs(CoreUiStrings.pump_running)))
                    )
                    // re-run to process other conditions
                    continue
                }
            }

            var action = Action.CLOSED_LOOP_MODE
            var newMode = runningMode.mode
            var reasons: String? = null

            // Check for LoopInvocation limitation on CLOSED_LOOP mode
            if (runningMode.mode.isLoopRunning() && loopInvocationAllowed.value().not()) {
                action = Action.LOOP_DISABLED
                newMode = RM.Mode.DISABLED_LOOP
                reasons = loopInvocationAllowed.getReasons()
            }
            // Check for OPEN_LOOP limitation on CLOSED_LOOP mode
            else if (runningMode.mode == RM.Mode.CLOSED_LOOP && closedLoopAllowed.value().not()) {
                action = Action.OPEN_LOOP_MODE
                newMode = RM.Mode.OPEN_LOOP
                reasons = closedLoopAllowed.getReasons()
            }
            // Check for LGS limitation on CLOSED_LOOP mode
            else if (runningMode.mode == RM.Mode.CLOSED_LOOP && lgsModeForced.value()) {
                action = Action.LGS_LOOP_MODE
                newMode = RM.Mode.CLOSED_LOOP_LGS
                reasons = lgsModeForced.getReasons()
            }

            // Perform change if needed
            if (reasons != null) {
                persistenceLayer.insertOrUpdateRunningMode(
                    runningMode = RM(
                        timestamp = dateUtil.now(),
                        mode = newMode,
                        reasons = reasons,
                        autoForced = true,
                        duration = Long.MAX_VALUE
                    ),
                    action = action,
                    source = Sources.Loop,
                    listValues = listOf(ValueWithUnit.SimpleString(reasons))
                )
                rxBus.send(EventRefreshOverview("runningModePreCheck"))
            }

            if (
            // Revert back from DISABLED_LOOP temporary mode
                runningMode.autoForced && runningMode.mode == RM.Mode.DISABLED_LOOP && loopInvocationAllowed.value() ||
                // Revert back from OPEN_LOOP temporary mode
                runningMode.autoForced && runningMode.mode == RM.Mode.OPEN_LOOP && closedLoopAllowed.value() ||
                // Revert back from LGS temporary mode
                runningMode.autoForced && runningMode.mode == RM.Mode.CLOSED_LOOP_LGS && !lgsModeForced.value()
            ) {
                // End now
                runningMode.duration = dateUtil.now() - runningMode.timestamp
                persistenceLayer.insertOrUpdateRunningMode(
                    runningMode = runningMode,
                    action = Action.LOOP_CHANGE,
                    source = Sources.Loop,
                    listValues = listOf(ValueWithUnit.SimpleString(rh.gs(CoreUiStrings.mode_reverted)))
                )
                rxBus.send(EventRefreshOverview("runningModePreCheck"))
            }
            return
        }
    }

    override suspend fun applyMaxIOBConstraints(maxIob: Constraint<Double>): Constraint<Double> {
        if (runningMode() == RM.Mode.CLOSED_LOOP_LGS)
            maxIob.setIfSmaller(
                HardLimits.MAX_IOB_LGS,
                rh.gs(CoreUiStrings.limiting_iob, HardLimits.MAX_IOB_LGS, rh.gs(CoreUiStrings.lowglucosesuspend)),
                this
            )
        return maxIob
    }

    @Suppress("SameParameterValue")
    private suspend fun treatmentTimeThreshold(durationMinutes: Int): Boolean {
        val threshold = dateUtil.now() + durationMinutes * 60 * 1000
        var bool = false
        val lastBolusTime = persistenceLayer.getNewestBolus()?.timestamp ?: 0L
        val lastCarbsTime = persistenceLayer.getNewestCarbs()?.timestamp ?: 0L
        if (lastBolusTime > threshold || lastCarbsTime > threshold) bool = true
        return bool
    }

    suspend fun isEmptyQueue(): Boolean {
        val maxMinutes = 2L
        val start = dateUtil.now()
        while (start + T.mins(maxMinutes).msecs() > dateUtil.now()) {
            if (commandQueue.size() == 0 && commandQueue.performing() == null) return true
            delay(1.seconds)
        }
        return false
    }

    override suspend fun invoke(initiator: String, allowNotification: Boolean, tempBasalFallback: Boolean): Unit = withContext(Dispatchers.Default) {
        // Restores master's @Synchronized contract: serialize loop runs so they cannot overlap.
        invokeMutex.lock()
        try {
            aapsLogger.debug(LTag.APS, "invoke from $initiator")
            // Reconcile before reading the mode: reads are pure now, so this is what makes the loop act on
            // a mode that matches the pump state and the current constraints.
            runningModePreCheck()
            if (runningMode() == RM.Mode.DISABLED_LOOP) {
                val message = rh.gs(CoreUiStrings.loop_disabled_by_user)
                aapsLogger.debug(LTag.APS, message)
                rxBus.send(EventLoopSetLastRunGui(message))
                return@withContext
            }
            val pump = activePlugin.activePump
            var apsResult: APSResult? = null
            if (!isEnabled()) return@withContext
            val profile = profileFunction.getProfile()
            if (profile == null || !profileFunction.isProfileValid("Loop")) {
                aapsLogger.debug(LTag.APS, rh.gs(CoreUiStrings.no_profile_set))
                rxBus.send(EventLoopSetLastRunGui(rh.gs(CoreUiStrings.no_profile_set)))
                return@withContext
            }

            if (!isEmptyQueue()) {
                aapsLogger.debug(LTag.APS, rh.gs(CoreUiStrings.pump_busy))
                rxBus.send(EventLoopSetLastRunGui(rh.gs(CoreUiStrings.pump_busy)))
                return@withContext
            }

            // Check if pump info is loaded
            if (ch.fromPump(pump.baseBasalRate) < 0.01) return@withContext
            val usedAPS = activePlugin.activeAPS ?: return@withContext
            if (usedAPS.isEnabled()) {
                usedAPS.invoke(initiator, tempBasalFallback)
                apsResult = usedAPS.lastAPSResult
            }

            // Check if we have any result
            if (apsResult == null) {
                rxBus.send(EventLoopSetLastRunGui(rh.gs(ApsStrings.no_aps_selected)))
                return@withContext
            }

            storeApsResult(apsResult)

            // Prepare for pumps using % basals
            if (pump.pumpDescription.tempBasalStyle == PumpDescription.PERCENT && allowPercentage()) {
                apsResult.usePercent = true
            }
            apsResult.percent = (apsResult.rate / profile.getBasal() * 100).toInt()

            // check rate for constraints
            val resultAfterConstraints = apsResult.newAndClone()
            resultAfterConstraints.rateConstraint = ConstraintObject(resultAfterConstraints.rate, aapsLogger)
            resultAfterConstraints.rate = constraintChecker.applyBasalConstraints(resultAfterConstraints.rateConstraint!!, profile).value()
            resultAfterConstraints.percentConstraint = ConstraintObject(resultAfterConstraints.percent, aapsLogger)
            resultAfterConstraints.percent = constraintChecker.applyBasalPercentConstraints(resultAfterConstraints.percentConstraint!!, profile).value()
            resultAfterConstraints.smbConstraint = ConstraintObject(resultAfterConstraints.smb, aapsLogger)
            resultAfterConstraints.smb = constraintChecker.applyBolusConstraints(resultAfterConstraints.smbConstraint!!).value()

            prevCarbsreq = lastRun?.constraintsProcessed?.carbsReq ?: prevCarbsreq
            if (lastRun == null) lastRun = LastRun()
            lastRun?.let { lastRun ->
                lastRun.request = apsResult
                lastRun.constraintsProcessed = resultAfterConstraints
                lastRun.lastAPSRun = dateUtil.now()
                lastRun.source = (usedAPS as PluginBase).name
                lastRun.tbrSetByPump = null
                lastRun.smbSetByPump = null
                lastRun.lastTBREnact = 0
                lastRun.lastTBRRequest = 0
                lastRun.lastSMBEnact = 0
                lastRun.lastSMBRequest = 0
                scheduleBuildAndStoreDeviceStatus("APS result")

                if (runningMode().pausesLoopExecution()) {
                    aapsLogger.debug(LTag.APS, rh.gs(InterfacesStrings.loopsuspended))
                    rxBus.send(EventLoopSetLastRunGui(rh.gs(InterfacesStrings.loopsuspended)))
                    // Take back an open loop suggestion shown before the pause, on the phone and on
                    // the watch. It cannot be accepted any more (#5192), so it must not be offered.
                    if (allowNotification) dismissSuggestion()
                    return@withContext
                }
                // Store reasons
                closedLoopEnabled = constraintChecker.isClosedLoopAllowed()
                if (runningMode().isClosedLoopOrLgs()) {
                    if (allowNotification) {
                        if (resultAfterConstraints.isCarbsRequired && carbsSuggestionsSuspendedUntil < dateUtil.now() && !treatmentTimeThreshold(-15)
                        ) {
                            if (preferences.get(BooleanKey.AlertCarbsRequired) && !preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)
                            ) {
                                notificationManager.post(NotificationId.CARBS_REQUIRED, resultAfterConstraints.carbsRequiredText)
                            }
                            if (preferences.get(BooleanKey.NsClientCreateAnnouncementsFromCarbsReq) && config.APS) {
                                persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
                                    therapyEvent = TE.asAnnouncement(resultAfterConstraints.carbsRequiredText),
                                    timestamp = dateUtil.now(),
                                    action = Action.TREATMENT,
                                    source = Sources.Loop,
                                    note = resultAfterConstraints.carbsRequiredText,
                                    listValues = listOf()
                                )
                            }
                            if (preferences.get(BooleanKey.AlertCarbsRequired) && preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)
                            ) {
                                loopNotifier.carbsRequired(resultAfterConstraints.carbsRequiredText)
                                uel.log(
                                    action = Action.CAREPORTAL,
                                    source = Sources.Loop,
                                    note = rh.gs(CoreUiStrings.carbsreq, resultAfterConstraints.carbsReq, resultAfterConstraints.carbsReqWithin),
                                    listValues = listOf(
                                        ValueWithUnit.Gram(resultAfterConstraints.carbsReq),
                                        ValueWithUnit.Minute(resultAfterConstraints.carbsReqWithin)
                                    )
                                )
                                rxBus.send(EventNewOpenLoopNotification())

                                //only send to wear if Native notifications are turned off
                                if (!preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)) {
                                    // Send to Wear
                                    sendToWear(resultAfterConstraints.carbsRequiredText)
                                }
                            }
                        } else {
                            //If carbs were required previously, but are no longer needed, dismiss notifications
                            if (prevCarbsreq > 0) {
                                dismissSuggestion()
                                notificationManager.dismiss(NotificationId.CARBS_REQUIRED)
                            }
                        }
                    }
                    // `isHeld()` is the settings-import hold. Do NOT start an enactment under it: the
                    // executor will not pick the commands up, so the temp basal and the SMB would sit in
                    // the queue and both land after the hold ends - against pump drivers that were just
                    // stopped and restarted. Waiting for a running enactment instead was tried and
                    // refuted: `withHold` raises the flag BEFORE it waits, so the loop's second queue
                    // call is never picked up and the import always times out.
                    //
                    // Skipping a loop run is cheap - the next one is five minutes away and re-decides
                    // from fresh data. Enacting into a driver being torn down is not.
                    if (resultAfterConstraints.isChangeRequested()
                        && !commandQueue.bolusInQueue()
                        && !commandQueue.isHeld()
                    ) {
                        val waiting = pumpEnactResultProvider()
                        waiting.queued = true
                        if (resultAfterConstraints.isTempBasalRequested) lastRun.tbrSetByPump = waiting
                        if (resultAfterConstraints.isBolusRequested) lastRun.smbSetByPump =
                            waiting
                        rxBus.send(EventLoopUpdateGui())
                        fabricPrivacy.logCustom("APSRequest")
                        // TBR request must be applied first to prevent situation where
                        // SMB was executed and zero TBR afterward failed
                        //
                        // The temp basal and the SMB are one decision, so they are protected from
                        // cancellation together. Issue #5100: applying the temp basal makes the pump
                        // driver read the pump back and write the new temp basal into the database.
                        // That raises the new history event, and five seconds later
                        // IobCobCalculatorPlugin stops the calculation as a barrier before it
                        // invalidates the IOB tables. The loop runs inside that calculation, so the
                        // stop landed in the middle of the pump conversation: the temp basal was
                        // already programmed, the SMB the same result asked for was never reached,
                        // and nothing was logged. The requested bolus simply disappeared.
                        //
                        // Only the pump conversation is protected, never the decision above it.
                        // `usedAPS.invoke` reads the IOB tables, and the barrier exists exactly so
                        // that no calculation is running over them while they are being invalidated,
                        // so that part has to stay cancellable.
                        //
                        // Protecting this part cannot act on stale data: the dose is already decided
                        // here, and applySMBRequest reads nothing back from the IOB tables. It is
                        // also short and self limiting - if the pump is slow enough that the SMB
                        // would go out late, `CommandSMBBolus` refuses it once deliverAt is more
                        // than a minute old.
                        withContext(NonCancellable) {
                            val tbrResult = applyTBRRequest(resultAfterConstraints, profile)
                            lastRun.tbrSetByPump = tbrResult
                            lastRun.lastTBRRequest = lastRun.lastAPSRun
                            if (tbrResult.enacted || tbrResult.success) {
                                lastRun.lastTBREnact = dateUtil.now()
                                // deliverAt is used to prevent executing too old SMB request (older than 1 min)
                                // executing TBR may take some time thus give more time to SMB
                                resultAfterConstraints.deliverAt = lastRun.lastTBREnact
                                rxBus.send(EventLoopUpdateGui())
                                if (resultAfterConstraints.isBolusRequested) {
                                    val smbResult = applySMBRequest(resultAfterConstraints)
                                    if (smbResult.enacted || smbResult.success) {
                                        lastRun.smbSetByPump = smbResult
                                        lastRun.lastSMBRequest = lastRun.lastAPSRun
                                        lastRun.lastSMBEnact = dateUtil.now()
                                        scheduleBuildAndStoreDeviceStatus("applySMBRequest")
                                    } else {
                                        scheduleSmbFallback(allowNotification)
                                    }
                                } else {
                                    aapsLogger.debug(LTag.APS, "No SMB requested")
                                    scheduleBuildAndStoreDeviceStatus("applyTBRRequest")
                                }
                            }
                        }
                        rxBus.send(EventLoopUpdateGui())
                    } else {
                        lastRun.tbrSetByPump = null
                        lastRun.smbSetByPump = null
                    }
                } else {
                    // LGS
                    if (resultAfterConstraints.isChangeRequested() && allowNotification) {
                        presentSuggestion(resultAfterConstraints.resultAsString())
                    } else if (allowNotification) {
                        dismissSuggestion()
                    }
                }
                rxBus.send(EventLoopUpdateGui())
            }
        } finally {
            invokeMutex.unlock()
            aapsLogger.debug(LTag.APS, "invoke end")
        }
    }

    override fun disableCarbSuggestions(durationMinutes: Int) {
        carbsSuggestionsSuspendedUntil = dateUtil.now() + durationMinutes * 60 * 1000
        aapsLogger.debug(LTag.CORE, "CarbSuggestion disabled until ${dateUtil.dateAndTimeAndSecondsString(carbsSuggestionsSuspendedUntil)}")
        dismissSuggestion()
    }

    private fun presentSuggestion(contentText: String) {
        loopNotifier.openLoopSuggestion(contentText, localOnly = preferences.get(BooleanKey.WearControl))
        rxBus.send(EventNewOpenLoopNotification())
        sendToWear(contentText)
    }

    private fun dismissSuggestion() {
        loopNotifier.dismiss()
        rxBus.send(EventMobileToWear(EventData.CancelNotification(dateUtil.now())))
    }

    private fun sendToWear(contentText: String) {
        // With Wear control off the watch must not get an "accept" button; it gets the phone's bridged
        // notification instead (presentSuggestion leaves localOnly false in that case).
        if (!preferences.get(BooleanKey.WearControl)) return
        lastRun?.let {
            rxBus.send(
                EventMobileToWear(
                    EventData.OpenLoopRequest(
                        rh.gs(ApsStrings.open_loop_new_suggestion),
                        contentText,
                        EventData.OpenLoopRequestConfirmed(dateUtil.now())
                    )
                )
            )
        }
    }

    override suspend fun acceptChangeRequest(): String? {
        val profile = profileFunction.getProfile() ?: return null
        // Same hold as in `invoke`, and this path needs its own check: it enacts OUTSIDE `invokeMutex`
        // and is reachable from the phone and the watch, so nothing `invoke` does protects it. The user
        // pressed a button, so say why nothing happened rather than failing silently.
        if (commandQueue.isHeld()) {
            aapsLogger.debug(LTag.APS, "acceptChangeRequest: queue is held (settings being applied), not enacting")
            return null
        }
        // Issue #5192. The same gate as `invoke` and `applySMBRequest`. Accepting is APS driven, so a
        // paused loop must refuse it too. The suggestion can wait on the watch long after the user
        // paused the loop, and in SUPER_BOLUS it would replace the zero temp basal of the super bolus.
        val mode = runningMode()
        if (mode.pausesLoopExecution()) {
            aapsLogger.debug(LTag.APS, "acceptChangeRequest: running mode $mode pauses the loop, not enacting")
            dismissSuggestion()
            return rh.gs(InterfacesStrings.loopsuspended)
        }
        val lastRun = lastRun ?: return null
        val constraintsProcessed = lastRun.constraintsProcessed ?: return null
        // A suggestion is only as good as the BG it was calculated from. Older than an old BG, it is
        // not enacted - the next loop run makes a new one.
        if (lastRun.lastAPSRun < dateUtil.now() - T.mins(Constants.OLD_BG_MINUTES).msecs()) {
            aapsLogger.debug(LTag.APS, "acceptChangeRequest: suggestion from ${dateUtil.dateAndTimeAndSecondsString(lastRun.lastAPSRun)} is too old, not enacting")
            dismissSuggestion()
            return rh.gs(ApsStrings.open_loop_suggestion_too_old)
        }
        // Protected for the same reason as the enactment in `invoke`, and it matters more
        // here: the callers run this on a screen scope, so leaving the screen during the
        // pump conversation used to abort a dose the user had just pressed a button for.
        // Nothing is decided in this block, the request was calculated earlier, so there is
        // no calculation to keep out of the invalidation barrier.
        withContext(NonCancellable) {
            val result = applyTBRRequest(constraintsProcessed, profile)
            if (result.enacted) {
                lastRun.tbrSetByPump = result
                lastRun.lastTBRRequest = lastRun.lastAPSRun
                lastRun.lastTBREnact = dateUtil.now()
                lastRun.lastOpenModeAccept = dateUtil.now()
                scheduleBuildAndStoreDeviceStatus("acceptChangeRequest")
                preferences.inc(IntNonKey.ObjectivesManualEnacts)
            }
            rxBus.send(EventAcceptOpenLoopChange())
        }
        fabricPrivacy.logCustom("AcceptTemp")
        return null
    }

    /**
     * expect absolute request and allow both absolute and percent response based on pump capabilities
     * TODO: update pump drivers to support APS request in %
     *
     * A running temp of the same rate is kept when it has more than 5 minutes left and the request would
     * not make it end at least 30 minutes later. This saves pump commands.
     *
     * The running temp is kept also when the request is shorter. This is on purpose, do not change it.
     * A running zero temp may be paying back an SMB (insulin given in advance) or protecting against a
     * predicted low. Cutting it short would deliver insulin that an earlier decision held back, and that
     * can lead to overdosing. So the algorithm's request "Shortening ...m long zero temp to 30m", made
     * when the CGM data is not reliable, is never sent to the pump. See issue #5735.
     */
    private suspend fun applyTBRRequest(request: APSResult, profile: Profile): PumpEnactResult {
        if (!request.isTempBasalRequested)
            return pumpEnactResultProvider().enacted(false).success(true).comment(CoreUiStrings.nochangerequested)
        val pump = activePlugin.activePump
        if (!pump.isInitialized()) {
            aapsLogger.debug(LTag.APS, "applyAPSRequest: " + rh.gs(ApsStrings.pump_not_initialized))
            return pumpEnactResultProvider().comment(ApsStrings.pump_not_initialized).enacted(false).success(false)
        }
        if (pump.isSuspended()) {
            aapsLogger.debug(LTag.APS, "applyAPSRequest: " + rh.gs(InterfacesStrings.pumpsuspended))
            return pumpEnactResultProvider().comment(InterfacesStrings.pumpsuspended).enacted(false).success(false)
        }
        aapsLogger.debug(LTag.APS, "applyAPSRequest: $request")
        val now = dateUtil.now()
        val activeTemp = processedTbrEbData.getTempBasalIncludingConvertedExtended(now)
        if (request.rate == 0.0 && request.duration == 0 || abs(request.rate - ch.fromPump(pump.baseBasalRate)) < pump.pumpDescription.basalStep) {
            if (activeTemp != null) {
                aapsLogger.debug(LTag.APS, "applyAPSRequest: cancelTempBasal()")
                uel.log(Action.CANCEL_TEMP_BASAL, Sources.Loop)
                return commandQueue.cancelTempBasal(enforceNew = false)
            } else {
                aapsLogger.debug(LTag.APS, "applyAPSRequest: Basal set correctly")
                return pumpEnactResultProvider().absolute(request.rate).duration(0)
                    .enacted(false).success(true).comment(ApsStrings.basal_set_correctly)
            }
        } else if (request.usePercent && allowPercentage()) {
            if (request.percent == 100 && request.duration == 0) {
                if (activeTemp != null) {
                    aapsLogger.debug(LTag.APS, "applyAPSRequest: cancelTempBasal()")
                    uel.log(Action.CANCEL_TEMP_BASAL, Sources.Loop)
                    return commandQueue.cancelTempBasal(enforceNew = false)
                } else {
                    aapsLogger.debug(LTag.APS, "applyAPSRequest: Basal set correctly")
                    return pumpEnactResultProvider().percent(request.percent).duration(0)
                        .enacted(false).success(true).comment(ApsStrings.basal_set_correctly)
                }
            } else if (activeTemp != null && activeTemp.plannedRemainingMinutes > 5 && request.duration - activeTemp.plannedRemainingMinutes < 30 && request.percent == activeTemp.convertedToPercent(
                    now,
                    profile
                )
            ) {
                // Same rate: the running temp is kept, also when the request is shorter. See the KDoc above.
                aapsLogger.debug(LTag.APS, "applyAPSRequest: Temp basal set correctly")
                return pumpEnactResultProvider().percent(request.percent)
                    .enacted(false).success(true).duration(activeTemp.plannedRemainingMinutes)
                    .comment(CoreUiStrings.let_temp_basal_run)
            } else {
                aapsLogger.debug(LTag.APS, "applyAPSRequest: tempBasalPercent()")
                uel.log(
                    action = Action.TEMP_BASAL,
                    source = Sources.Loop,
                    listValues = listOf(
                        ValueWithUnit.Percent(request.percent),
                        ValueWithUnit.Minute(request.duration)
                    )
                )
                return commandQueue.tempBasalPercent(request.percent, request.duration, false, profile, PumpSync.TemporaryBasalType.NORMAL)
            }
        } else {
            if (activeTemp != null && activeTemp.plannedRemainingMinutes > 5 && request.duration - activeTemp.plannedRemainingMinutes < 30 && abs(
                    request.rate - activeTemp.convertedToAbsolute(now, profile)
                ) < pump.pumpDescription.basalStep
            ) {
                // Same rate: the running temp is kept, also when the request is shorter. See the KDoc above.
                aapsLogger.debug(LTag.APS, "applyAPSRequest: Temp basal set correctly")
                return pumpEnactResultProvider().absolute(activeTemp.convertedToAbsolute(now, profile))
                    .enacted(false).success(true).duration(activeTemp.plannedRemainingMinutes)
                    .comment(CoreUiStrings.let_temp_basal_run)
            } else {
                aapsLogger.debug(LTag.APS, "applyAPSRequest: setTempBasalAbsolute()")
                uel.log(
                    action = Action.TEMP_BASAL,
                    source = Sources.Loop,
                    listValues = listOf(
                        ValueWithUnit.UnitPerHour(request.rate),
                        ValueWithUnit.Minute(request.duration)
                    )
                )
                return commandQueue.tempBasalAbsolute(request.rate, request.duration, false, profile, PumpSync.TemporaryBasalType.NORMAL)
            }
        }
    }

    /**
     * Stores what the algorithm calculated. A run that stopped early on bad CGM data calculated nothing and
     * is not stored, see [APSResult.stoppedEarly]. Internal for its test, without driving a whole loop run.
     */
    internal suspend fun storeApsResult(apsResult: APSResult) {
        if (apsResult.stoppedEarly) aapsLogger.debug(LTag.APS, "Stopped early, the result is not stored")
        else persistenceLayer.insertOrUpdateApsResult(apsResult)
    }

    // Internal for the tests of its checks, without driving a whole loop run to the SMB branch.
    internal suspend fun applySMBRequest(request: APSResult): PumpEnactResult {
        val pump = activePlugin.activePump
        // Safety check for multiple SMBs, independent of the APS. It runs after the temp basal, so it also
        // sees a bolus the pump driver wrote while the temp basal was being set.
        val lastBolusTime = persistenceLayer.getNewestBolus()?.timestamp ?: 0L
        if (SmbIntervalGate.tooSoon(lastBolusTime, preferences.get(IntKey.ApsMaxSmbFrequency), dateUtil.now())) {
            aapsLogger.debug(LTag.APS, "SMB requested but still in ${preferences.get(IntKey.ApsMaxSmbFrequency)} min interval")
            return pumpEnactResultProvider().comment(ApsStrings.smb_frequency_exceeded).enacted(false).success(false)
        }
        if (!pump.isInitialized()) {
            aapsLogger.debug(LTag.APS, "applySMBRequest: " + rh.gs(ApsStrings.pump_not_initialized))
            return pumpEnactResultProvider().comment(ApsStrings.pump_not_initialized).enacted(false).success(false)
        }
        if (runningMode().pausesLoopExecution()) {
            aapsLogger.debug(LTag.APS, "applySMBRequest: " + rh.gs(InterfacesStrings.pumpsuspended))
            return pumpEnactResultProvider().comment(InterfacesStrings.pumpsuspended).enacted(false).success(false)
        }
        // The user is confirming a bolus that was calculated without this SMB. Checked here, before the user entry
        // below, so the log does not show an SMB that was never given. The queue checks again.
        if (smbPause.isActive()) {
            aapsLogger.debug(LTag.APS, "applySMBRequest: no SMB while a bolus is waiting for confirmation")
            return pumpEnactResultProvider().comment(CoreUiStrings.smb_paused_for_bolus).enacted(false).success(false)
        }
        aapsLogger.debug(LTag.APS, "applySMBRequest: $request")

        // deliver SMB
        val detailedBolusInfo = DetailedBolusInfo()
        detailedBolusInfo.lastKnownBolusTime = lastBolusTime
        detailedBolusInfo.eventType = TE.Type.CORRECTION_BOLUS
        detailedBolusInfo.insulin = request.smb
        detailedBolusInfo.bolusType = BS.Type.SMB
        detailedBolusInfo.deliverAtTheLatest = request.deliverAt
        aapsLogger.debug(LTag.APS, "applyAPSRequest: bolus()")
        if (request.smb > 0.0)
            uel.log(action = Action.SMB, source = Sources.Loop, value = ValueWithUnit.Insulin(detailedBolusInfo.insulin))
        return commandQueue.bolus(detailedBolusInfo)
    }

    private fun allowPercentage(): Boolean = activePlugin.activePump.selectedActivePump() is VirtualPump

    /**
     * The user picked the temporary mode that is already active, to extend it (a second
     * suspend or pump disconnect). The new row is inserted first, so it is already the active
     * one and the `RunningModeReconciler` only sees the same mode with a longer duration: no
     * cancel of the zero-TBR, no gap. Then the old row is ended at [now], so history and
     * Nightscout do not keep two overlapping rows. Nothing to do when the mode is different
     * or the current row is permanent.
     */
    private suspend fun endReplacedTemporaryMode(currentRM: RM, newRM: RM.Mode, now: Long, action: Action, source: Sources) {
        if (currentRM.mode != newRM || !currentRM.isTemporary()) return
        persistenceLayer.cancelRunningMode(id = currentRM.id, timestamp = now, action = action, source = source)
    }

    /**
     * Enter a zero-delivery running mode (DISCONNECTED_PUMP / SUPER_BOLUS). Pure DB write:
     * the RunningModeReconciler observes the change and issues zero-TBR (+ cancels any
     * active extended bolus) on the pump side.
     */
    private suspend fun goToZeroTemp(durationInMinutes: Int, mode: RM.Mode, action: Action, source: Sources, listValues: List<ValueWithUnit>) {
        persistenceLayer.insertOrUpdateRunningMode(
            runningMode = RM(
                timestamp = dateUtil.now(),
                duration = T.mins(durationInMinutes.toLong()).msecs(),
                mode = mode
            ),
            action = action,
            source = source,
            note = null,
            listValues = listValues
        )
    }

    /**
     * Enter a suspended running mode (SUSPENDED_BY_USER / SUSPENDED_BY_PUMP / SUSPENDED_BY_DST).
     * Pure DB write: the RunningModeReconciler observes the change and cancels any active TBR
     * on the pump side.
     */
    suspend fun suspendLoop(mode: RM.Mode, autoForced: Boolean, reasons: String?, durationInMinutes: Int, action: Action, source: Sources, note: String? = null, listValues: List<ValueWithUnit> = emptyList()) {
        expected(mode == RM.Mode.SUSPENDED_BY_PUMP || mode == RM.Mode.SUSPENDED_BY_USER || mode == RM.Mode.SUSPENDED_BY_DST) { "$mode is not a suspend mode" }
        persistenceLayer.insertOrUpdateRunningMode(
            runningMode = RM(timestamp = dateUtil.now(), duration = T.mins(durationInMinutes.toLong()).msecs(), mode = mode, autoForced = autoForced, reasons = reasons),
            action = action,
            source = source,
            note = note,
            listValues = listValues
        )
    }

    /**
     * Re-run the loop shortly after an SMB that was not enacted, so the temp basal still gets a chance.
     *
     * A named function rather than a launch buried in [invoke], so the cancellation can be tested
     * without driving a whole loop run to its SMB branch. See [smbFallbackJob] for why the job is held.
     */
    internal fun scheduleSmbFallback(allowNotification: Boolean) {
        smbFallbackJob?.cancel()
        smbFallbackJob = appScope.launch {
            delay(1.seconds)
            invoke("tempBasalFallback", allowNotification, true)
        }
    }

    override fun scheduleBuildAndStoreDeviceStatus(reason: String) {
        // Debounce, as the Handler version did: each call replaces the pending one, so a burst of loop
        // steps stores the device status once, five seconds after the last of them.
        deviceStatusJob?.cancel()
        deviceStatusJob = appScope.launch {
            delay(5.seconds)
            buildAndStoreDeviceStatus(reason)
        }
    }

    suspend fun buildAndStoreDeviceStatus(reason: String) {
        aapsLogger.debug(LTag.NSCLIENT, "Building DeviceStatus for $reason")
        val profile = profileFunction.getProfile() ?: return

        var apsResult: JsonObject? = null
        var iob: JsonObject? = null
        var enacted: JsonObject? = null
        lastRun?.let { lastRun ->
            if (lastRun.lastAPSRun > dateUtil.now() - 300 * 1000L) {
                // do not send if result is older than 1 min
                // A client of this version works the ISF for carbs out itself from the stored results
                // (IsfForCarbs). The finished value stays in the device status for older clients.
                val now = dateUtil.now()
                val isfMgdlForCarbs = IsfForCarbs.load(persistenceLayer, now, now).isfMgdl(profile, now)
                apsResult = lastRun.request?.json()?.with {
                    put("timestamp", dateUtil.toISOString(lastRun.lastAPSRun))
                    put("isfMgdlForCarbs", isfMgdlForCarbs)
                }
                iob = lastRun.request?.iob?.jsonObject(dateUtil)?.with {
                    put("time", dateUtil.toISOString(lastRun.lastAPSRun))
                }
                // Snapshot the mutable fields once: the APS loop (invoke()) can null/reassign
                // lastRun.tbrSetByPump concurrently, so re-dereferencing it with !! below raced and
                // threw NPE. A single read is also a consistent snapshot (it was read 3x before).
                // Null when the pump did not enact it.
                val tbrSetByPump = lastRun.tbrSetByPump?.takeIf { it.enacted }
                val smbSetByPump = lastRun.smbSetByPump?.takeIf { it.enacted }
                // Also a run that gave only an SMB and kept the running temp basal. Such a run sent no
                // enacted, and the SMB was read from the temp basal result, so it was always 0 (#5797).
                if (tbrSetByPump != null || smbSetByPump != null) {
                    enacted = lastRun.request?.let { request ->
                        request.json()?.let { json ->
                            // No temp basal was set: the rate and duration of the request must not go up.
                            // Nightscout shows the rate and duration of enacted as a temp basal started.
                            if (tbrSetByPump != null) json else JsonObject(json - "rate" - "duration")
                        }?.with {
                            tbrSetByPump?.let {
                                val pumpJson = it.jsonObject(profile.getBasal())
                                // The elements straight through, not the numbers: a cancelled temp reports
                                // integer 0 and re-reading it as a Double would upload 0.0. `getValue`
                                // throws when the result carries neither, as it always has - that is an
                                // SMB only result, which `tbrSetByPump` never holds.
                                put("rate", pumpJson.getValue("rate"))
                                put("duration", pumpJson.getValue("duration"))
                            }
                            put("received", true)
                            putJsonObject("requested") {
                                put("duration", request.duration)
                                put("rate", request.rate)
                                put("temp", "absolute")
                                put("smb", request.smb)
                            }
                            put("smb", smbSetByPump?.bolusDelivered ?: 0.0)
                        }
                    }
                }
            }
        }
        // NOTE: the previous `?: { … }` elvis branch was a lambda that was never invoked
        // (a long-standing no-op bug). Leaving the null-case as a no-op preserves prior
        // behavior — fixing it is a separate change.
        persistenceLayer.insertDeviceStatus(
            DS(
                timestamp = dateUtil.now(),
                suggested = apsResult?.toString(),
                iob = iob?.toString(),
                enacted = enacted?.toString(),
                device = "openaps://" + config.deviceModelForUpload,
                pump = pumpStatusProvider.generatePumpJsonStatus().toString(),
                uploaderBattery = receiverStatusStore.batteryLevel,
                isCharging = receiverStatusStore.isCharging,
            )
        )
    }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "loop_settings",
        title = CoreUiStrings.loop,
        items = listOf(
            IntKey.LoopOpenModeMinChange
        ),
        icon = pluginDescription.icon
    )
}