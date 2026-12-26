package app.aaps.plugins.dexcomg7

import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.TE
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.alerts.AlertAction
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.source.BgSourceGroup
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.interfaces.source.CgmAttention
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.interfaces.source.CgmSensorLifecycle
import app.aaps.core.interfaces.source.CgmSensorProblem
import app.aaps.core.interfaces.source.CgmSensorProblemProvider
import app.aaps.core.interfaces.source.CgmSensorStatusProvider
import app.aaps.core.interfaces.source.CgmStagingEvidence
import app.aaps.core.interfaces.source.CgmWarmupProvider
import app.aaps.core.interfaces.source.CgmWarmupStatus
import app.aaps.core.interfaces.source.PromotionRejectReason
import app.aaps.core.interfaces.source.PromotionResult
import app.aaps.core.interfaces.source.StagingState
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcPluginDexcomG7
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.plugins.dexcomg7.compose.DexcomG7ComposeContent
import app.aaps.plugins.dexcomg7.compose.DexcomG7SensorFacts
import app.aaps.plugins.dexcomg7.driver.G7CgmDriver
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7GlucoseWatcher
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrateTx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusals
import app.aaps.plugins.dexcomg7.driver.session.G7BondRepairState
import app.aaps.plugins.dexcomg7.driver.session.G7CalibrationGate
import app.aaps.plugins.dexcomg7.keys.DexcomG7BooleanKey
import app.aaps.plugins.dexcomg7.keys.DexcomG7IntKey
import app.aaps.plugins.dexcomg7.keys.DexcomG7LongKey
import app.aaps.plugins.source.AbstractBgSourcePlugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Native Dexcom ONE+ / G7 BG source: the BLE driver of `:plugins:source:dexcomg7:driver` runs inside AAPS,
 * no Dexcom app or xDrip is needed.
 *
 * Two sensor slots. The production slot feeds the loop. The staging slot can pre-soak the next
 * sensor while the old one still works; its readings are only collected and shown, never given to
 * the loop, until the user (or the optional automatic switch) promotes it.
 *
 * Everything that needs an Android `Context` (driver registry, foreground service) is asked of [DexcomG7Host], so this
 * class can be tested without one.
 *
 * `DexcomG7Registration` puts it into the plugin list. Scoped with Metro's own [SingleIn].
 */
@SingleIn(AppScope::class)
@Inject
class DexcomG7Plugin(
    rh: TextResolver,
    aapsLogger: AAPSLogger,
    preferences: Preferences,
    config: Config,
    // Not a `val`: PluginBase already keeps it as a protected property, so a second one here would
    // shadow it. This only carries it to the super constructor.
    notificationManager: NotificationManager,
    private val host: DexcomG7Host,
    private val persistenceLayer: PersistenceLayer,
    private val activePlugin: ActivePlugin,
    private val rxBus: RxBus,
    private val alertRaiser: DexcomG7AlertRaiser,
) : AbstractBgSourcePlugin(
    pluginDescription = PluginDescription()
        .mainType(PluginType.BGSOURCE)
        // No `showInList` call: the plugin is listed in every build, like the other BG sources.
        // Two tabs: the sensor status (shown first, it leads on to the driver log) and the readings
        // list every BG source shows.
        .composeContent { _ ->
            DexcomG7ComposeContent(
                title = rh.gs(DexcomG7Strings.dexcom_g7_native),
            )
        }
        .icon(IcPluginDexcomG7)
        .pluginName(DexcomG7Strings.dexcom_g7_native)
        .preferencesVisibleInSimpleMode(false)
        .description(DexcomG7Strings.description_source_dexcom_g7_native),
    ownPreferences = DexcomG7BooleanKey.entries + DexcomG7IntKey.entries + DexcomG7LongKey.entries,
    aapsLogger,
    rh,
    preferences,
    config,
    notificationManager,
), CgmDriver, G7GlucoseWatcher, CgmSensorStatusProvider, CgmSensorProblemProvider {

    private val resources: TextResolver = rh

    /**
     * Scope of the work this plugin starts: database writes of readings, the sensor age repair, the
     * reconnect watchdog and the automatic promotion.
     *
     * Made when work is first needed (normally by [onStart]) and cancelled in [onStop], so nothing
     * runs for a user who never enables the plugin, and nothing keeps running after it is stopped.
     * After [onStop] no new one is made until the next [onStart], see [stopped].
     */
    private var workScope: CoroutineScope? = null

    /** Guards [workScope] and [stopped]. */
    private val workScopeLock = AapsLock()

    /**
     * True from [onStop] until the next [onStart].
     *
     * While it is true [ioScope] gives no scope, so a late driver callback, the reconnect watchdog or
     * the automatic promotion cannot start work that nothing would ever cancel, for example a
     * Bluetooth reconnect while the plugin is switched off. The setup screens ask [isStopped] and
     * refuse their actions with a message.
     */
    @Volatile
    private var stopped = false

    /** True after [onStop] until the next [onStart]. The setup screens refuse their actions then. */
    fun isStopped(): Boolean = stopped

    /** The work scope, or null while the plugin is [stopped]. */
    private fun ioScope(): CoroutineScope? = workScopeLock.withLock {
        if (stopped) {
            aapsLogger.debug(LTag.BGSOURCE, "DEXCOM_G7_SESSION: plugin is stopped, no new work started")
            null
        } else {
            workScope ?: CoroutineScope(SupervisorJob() + aapsIoDispatcher).also { workScope = it }
        }
    }

    /** Cancels everything started on [ioScope]. */
    private fun cancelWork() {
        workScopeLock.withLock {
            workScope?.cancel()
            workScope = null
        }
    }

    /** True while a job started by this plugin is still running. For tests. */
    internal fun hasRunningWork(): Boolean = workScopeLock.withLock {
        workScope?.coroutineContext?.get(Job)?.children?.any { it.isActive } == true
    }

    /** True while a work scope exists, even an idle one. For tests. */
    internal fun hasWorkScope(): Boolean = workScopeLock.withLock { workScope != null }

    /** True while the reconnect watchdog waits. For tests. */
    internal fun isReconnectWatchdogArmed(): Boolean = reconnectWatchdog?.isActive == true

    /** How long the reconnect watchdog waits between two questions. Only a test changes it. */
    internal var reconnectWatchdogMs = RECONNECT_WATCHDOG_MS

    /**
     * The last resort that brings a sensor back.
     *
     * The driver has its own ladder of retries and it is the one that should do the work. This is
     * the net for the case where that ladder itself stops, whatever the reason: as long as a sensor
     * is stored and the session is down, the plugin asks for a connection again. Without it the
     * only way back was to open the start wizard and connect by hand.
     */
    private var reconnectWatchdog: Job? = null

    /** The same net for the pre-soak slot. The production watchdog never asks for that sensor. */
    private var stagingReconnectWatchdog: Job? = null

    /** Guards [stagingReconnectWatchdog]. The session thread and the UI both arm and cancel it. */
    private val stagingWatchdogLock = AapsLock()

    /**
     * Recomputes the state of the pre-soak as time passes. The state used to be written only when a reading
     * arrived, so a sensor that went quiet before the twelve hours were up stayed on "Settling"
     * with no promote button after the soak had in fact ended.
     */
    private var stagingClock: Job? = null

    private val driver: G7CgmDriver
        get() = host.productionDriver()

    /** Dedicated STAGING (pre-soak) driver instance — its own BLE session and its own store. */
    private val stagingDriver: G7CgmDriver
        get() = host.stagingDriver()

    @Volatile
    private var warmupPhase: G7WarmupState.Phase = G7WarmupState.Phase.IDLE

    /** What the driver said, for the alerts of the sensor. Guarded by [sensorAlertsLock], as [alertRaiser]. */
    private val sensorAlerts = DexcomG7SensorAlerts()
    private val sensorAlertsLock = AapsLock()

    /** The plugin runs (between [onStart] and [onStop]); a stopped plugin raises no alert. Set under [sensorAlertsLock]. */
    @Volatile
    private var sensorAlertsRunning = false

    /** Session start of the sensor [sensorAlerts] is about, to see a new sensor. */
    @Volatile
    private var sensorAlertsSessionStart = 0L

    /**
     * The sensor in use has failed or ended (its alert says "Sensor failed" or "Sensor ended"). It gives the loop no
     * reading any more, so a switch to the pre-soak sensor loses nothing: see [promoteLocked]. Set by [refreshAlerts].
     */
    @Volatile
    private var productionOut = false

    /** The step on the "Sensor failed" and "Sensor ended" alerts while there is a pre-soak sensor to switch to. */
    private val switchToPreSoakAction = AlertAction(DexcomG7Strings.dexcom_g7_alert_action_switch_to_presoak) {
        promoteStagingToProduction(allowEarly = true) !is PromotionResult.Rejected
    }

    private val _sensorProblem = MutableStateFlow<CgmSensorProblem?>(null)

    /**
     * The sensor in use sends no usable value: from its first report, long before the "Sensor issue" alert, which waits
     * [DexcomG7AlertRaiser.ISSUE_DELAY_MS]. With the same start as that alert. Set by [refreshAlerts].
     */
    override val sensorProblem: StateFlow<CgmSensorProblem?> = _sensorProblem.asStateFlow()

    /** The newest reading of the production sensor, for the calibration checks and the status screen. */
    @Volatile
    private var lastProductionReading: G7GlucoseSample? = null

    private val _warmup = MutableStateFlow(G7WarmupState(phase = G7WarmupState.Phase.IDLE))

    /** The last session status of the driver. Only for tests: the screens read [warmupStatus]. */
    internal val warmup: StateFlow<G7WarmupState> = _warmup.asStateFlow()

    /**
     * Generic [CgmWarmupProvider] view derived from the single source of truth [_warmup].
     * null while nothing is warming up / (re)connecting (READY / IDLE / FAILED).
     */
    private val _warmupStatus = MutableStateFlow(DexcomG7WarmupMapper.toCgmWarmupStatus(_warmup.value))
    override val warmupStatus: StateFlow<CgmWarmupStatus?> = _warmupStatus.asStateFlow()

    /** Private key-value sensor store — used here only to persist/read the ingest
     *  high-water mark so restarts/updates don't re-insert duplicate readings. */
    private val sensorStore by lazy { host.slotStore(null) }

    /** Namespaced store for the STAGING sensor (identity / markers / session start kept separate). */
    private val stagingStore by lazy { host.slotStore(host.stagingNamespace) }

    /**
     * Direct-to-watch, phone side. Follows the PRODUCTION store only, read live on every call, so a
     * promotion (which adopts the pre-soak sensor into that store) is seen at once. On a host with
     * no watch link it has no transport and does nothing.
     */
    val watchHandover: DexcomG7WatchHandover by lazy {
        DexcomG7WatchHandover(
            preferences = preferences,
            rxBus = rxBus,
            aapsLogger = aapsLogger,
            transport = host.watchTransport(rxBus),
            productionSession = { sensorStore.load() },
            productionRefusals = { sensorStore.load()?.lastMac?.let { host.refusalStore().load(it) } ?: G7AuthRefusals() },
            pairingCerts = { host.pairingCertsStore().load() },
            wearPluginEnabled = ::wearPluginEnabled,
            onWatchReadings = ::onWatchReadings,
        )
    }

    private val _feed = MutableStateFlow(DexcomG7FeedState(DexcomG7Feed.NONE))

    /** Where the loop's glucose comes from now, for the Status screen. See [DexcomG7Feed]. */
    internal val feed: StateFlow<DexcomG7FeedState> = _feed.asStateFlow()

    /** Checks [feed] every minute, so the watch-only alert comes on time and goes when nothing arrives. */
    private var feedJob: Job? = null

    /**
     * Updates [feed] and the alerts. The watch-only card goes when the phone hears the sensor again, or when the watch
     * stops too (then the missed-readings alarm of AAPS takes over).
     */
    private fun refreshFeed() {
        val now = nowMs()
        val state = sensorAlertsLock.withLock { sensorAlerts.feed(now) }
        val previous = _feed.value
        _feed.value = state
        if (state.feed != previous.feed) aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_FEED: ${previous.feed} -> ${state.feed} since=${state.watchOnlySinceMs}")
        refreshAlerts()
    }

    private val _attention = MutableStateFlow<CgmAttention?>(null)

    /** Only a missing sensor: everything else the driver does by itself, or an alert says it. */
    override val attention: StateFlow<CgmAttention?> = _attention.asStateFlow()

    /**
     * Raises and ends the alerts of the sensor, see [DexcomG7AlertRaiser]. It only reads what the
     * driver said; it changes nothing in the driver and nothing in the readings the loop receives.
     */
    private fun refreshAlerts() {
        sensorAlertsLock.withLock {
            if (!sensorAlertsRunning) return
            val now = nowMs()
            val sessionStart = runCatching { sensorStore.loadSessionStart() }.getOrDefault(0L)
            if (sessionStart != sensorAlertsSessionStart) {
                if (sensorAlertsSessionStart != 0L) {
                    sensorAlerts.onNewSensor()
                    alertRaiser.newSensor()
                }
                sensorAlertsSessionStart = sessionStart
            }
            val sensorStored = runCatching { sensorStore.load() != null }.getOrDefault(false)
            _attention.value = if (sensorStored) null else CgmAttention.NOT_PAIRED
            sensorAlerts.onStaging(_stagingState.value, now)
            val state = sensorAlerts.state(
                running = true,
                sensorStored = sensorStored,
                expiresAtMs = DexcomG7Staging.expiresAtMs(sessionStart, sensorSessionLengthMs(sensorStore)),
                nowMs = now,
                expiringLeadMs = DexcomG7AlertRaiser.ENDING_SOON_LEAD_MS,
            )
            productionOut = state is CgmSensorAlertState.Failed || state is CgmSensorAlertState.Expired
            // The automatic switch comes first: with it the user is told of the switch, not woken by an
            // alarm that ends a moment later. When it does not happen, the alarm comes, see maybeAutoPromote.
            if (!(productionOut && autoSwitchFirst(now))) alertRaiser.update(
                state = state,
                sensorAnswered = sensorAlerts.sensorAnswered || !sensorStored,
                preSoakReadyAtMs = sensorAlerts.secondSensorReadyAtMs,
                preSoakStartedAtMs = if (stagingPresent) stagingStore.loadSessionStart() else 0L,
                switchToPreSoak = switchToPreSoakAction.takeIf { stagingPresent && !stagingFailed() },
                nowMs = now,
            )
            alertRaiser.phoneLink(if (sensorStored) _bondRepair.value else G7BondRepairState.NONE, _feed.value, now)
            // After the raiser: it keeps the start of the problem, also over an app restart
            _sensorProblem.value = (state as? CgmSensorAlertState.SensorIssue)?.let {
                CgmSensorProblem(preferences.get(DexcomG7LongKey.SensorIssueSince).takeIf { kept -> kept > 0L } ?: it.sinceEpochMs)
            }
        }
        // Outside the lock: it reads the pre-soak buffer under its own lock.
        if (productionOut) maybeAutoPromote()
    }

    /**
     * The automatic switch runs, or will run now, for a sensor in use that has failed or ended. Its alarm waits for it.
     * Not after a try in the last [StagingAutoPromotion.RETRY_INTERVAL_MS]: a switch that did not happen must never keep
     * the alarm away.
     */
    private fun autoSwitchFirst(nowMs: Long): Boolean =
        stagingPresent && !stagingFailed() && preferences.get(DexcomG7BooleanKey.AutoPromote) &&
            (autoPromoteLock.withLock { autoPromoteInFlight } || nowMs - lastAutoPromoteTryMs >= StagingAutoPromotion.RETRY_INTERVAL_MS)

    /** The pre-soak sensor says that it has failed or that its session is over: it can never replace the sensor in use. */
    private fun stagingFailed(): Boolean = stagingLastWarmup?.let { G7CalibrationState.of(it) }?.failed() == true

    /** The sensor in use has failed or ended, so the switch to the pre-soak sensor needs fewer checks. For the screen. */
    fun sensorInUseOut(): Boolean = productionOut

    /** Session start already checked by [healMissingSensorChange], so a deletion is not undone twice. */
    @Volatile
    private var healedSensorChangeStartMs: Long = 0L

    /**
     * Start of a sensor just started in the app whose `SENSOR_CHANGE` is not written yet, 0 when
     * none waits. The event waits for the start the sensor reports: written at once with the time
     * of the tap, it was sent to Nightscout and to xDrip+ and then removed again seconds later, and
     * the removal did not always reach them.
     */
    @Volatile
    private var sensorChangeWaitsForStartMs: Long = 0L

    /** The sensor in use reports its own start (the G7 / ONE+ glucose message). False until it does. */
    @Volatile
    private var sensorReportsStart: Boolean = false

    /** Last time a Bluetooth session of the sensor in use opened, in this app run. Shown on the status screen. */
    @Volatile
    private var lastSessionUpAtMs: Long = 0L

    // ---- Dual-sensor (staging / pre-soak) state ----

    private val _lifecycle = MutableStateFlow<CgmSensorLifecycle?>(null)
    override val lifecycle: StateFlow<CgmSensorLifecycle?> = _lifecycle.asStateFlow()

    private val _stagingLifecycle = MutableStateFlow<CgmSensorLifecycle?>(null)
    override val stagingLifecycle: StateFlow<CgmSensorLifecycle?> = _stagingLifecycle.asStateFlow()

    private val _stagingState = MutableStateFlow(StagingState.ABSENT)
    override val stagingState: StateFlow<StagingState> = _stagingState.asStateFlow()

    private val _stagingEvidence = MutableStateFlow<CgmStagingEvidence?>(null)
    override val stagingEvidence: StateFlow<CgmStagingEvidence?> = _stagingEvidence.asStateFlow()

    /**
     * Time left before the staging sensor has soaked [DexcomG7Staging.STAGING_MIN_SETTLE_MS].
     * Updated together with [stagingState], so the overview can count down without its own copy of
     * the settle rule.
     */
    private val _stagingSettleRemainingMs = MutableStateFlow<Long?>(null)
    override val stagingSettleRemainingMs: StateFlow<Long?> = _stagingSettleRemainingMs.asStateFlow()

    /** A staging sensor session exists (warming/settling), collect-only until promoted. */
    @Volatile private var stagingPresent = false

    /** Staging sensor is still warming up / (re)connecting (no glucose yet). */
    @Volatile private var stagingWarming = false

    /** Latched once the staging sensor has left warm-up; survives restarts through the slot store. */
    @Volatile private var stagingWarmupDone = false

    /**
     * The pre-soak sensor has answered since its session was started: a warm-up message or a reading.
     * In memory only, so after an app restart it is false until the sensor answers again.
     */
    @Volatile private var stagingAnswered = false

    /**
     * The last line of the pre-soak driver, or null before the first one. It carries the state the
     * sensor reports, see [stagingSensor].
     */
    @Volatile private var stagingLastWarmup: G7WarmupState? = null

    /** Count of valid staging EGVs collected (promotion gate). Distinct moments, not backfill replays. */
    @Volatile private var stagingValidEgvCount = 0

    /** Timestamp of the newest staging reading already included in [stagingValidEgvCount]. 0 = none. */
    @Volatile private var stagingNewestCountedMs = 0L

    /** Last reading collected from the staging sensor (mg/dL), for the evidence surface. */
    @Volatile private var stagingLastValueMgdl: Double? = null

    /** Timestamp of [stagingLastValueMgdl]. */
    @Volatile private var stagingLastValueAtMs: Long? = null

    /** Recent staging readings (ts→mgdl), read by the automatic switch. Never published. */
    private val stagingBuffer = ArrayDeque<Pair<Long, Double>>()

    /**
     * Guards [stagingBuffer]. Was `stagingBufferLock.withLock`, which is JVM only; [AapsLock] is
     * reentrant and blocking, the same bargain the monitor made.
     */
    private val stagingBufferLock = AapsLock()

    /**
     * Only one promotion at a time. Without it the button and the automatic switch could both pass
     * the [stagingPresent] check and swap the driver instances twice.
     */
    private val promoteMutex = Mutex()

    /**
     * An automatic promotion is already on its way, so the next reading does not start another.
     *
     * Guarded by [autoPromoteLock] rather than by an `AtomicBoolean`, which is JVM only. The claim
     * and the test of the flag happen in one guarded step, so two readings arriving together still
     * start exactly one promotion.
     */
    private val autoPromoteLock = AapsLock()

    @Volatile
    private var autoPromoteInFlight = false

    /**
     * Time of the last automatic try that was refused, see [StagingAutoPromotion.RETRY_INTERVAL_MS]. For a sensor in use
     * that has failed or ended, the time of every try: see [autoSwitchFirst].
     */
    @Volatile
    private var lastAutoPromoteTryMs = 0L

    /** Watches the STAGING driver; routes glucose to a local buffer (never the loop) until promoted. */
    private val stagingWatcher = object : G7GlucoseWatcher {
        override fun onWarmup(state: G7WarmupState) = handleStagingWarmup(state)
        override fun onGlucose(sample: G7GlucoseSample) = handleStagingGlucose(sample)
        override fun onSession(up: Boolean, reason: String?) {
            aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_STAGING: session up=$up reason=$reason")
            if (DexcomG7Staging.slotShouldBeAskedAgain(up, reason)) armStagingReconnectWatchdog()
            else cancelStagingReconnectWatchdog()
        }

        override fun onError(message: String, fatal: Boolean) {
            aapsLogger.error(LTag.BGSOURCE, "DEXCOM_G7_STAGING: error fatal=$fatal $message")
        }
    }

    /** A finger prick value goes to the sensor, which corrects its own readings with it, as with the Dexcom app. */
    override val calibrationMode = CalibrationMode.SOURCE

    /** The plugin talks to the sensor itself. */
    override val sourceGroup = BgSourceGroup.DIRECT

    override val calibrationRangeMgdl: ClosedFloatingPointRange<Double> =
        G7CalibrateTx.MIN_GLUCOSE_MGDL.toDouble()..G7CalibrateTx.MAX_GLUCOSE_MGDL.toDouble()

    override suspend fun calibrationRefusal(): String? =
        refusalText(G7CalibrationGate.checkSensor(nowMs(), warmupPhase, lastProductionReading))

    /** A calibration the sensor took stays in it for the rest of its life, so the confirmation says so. */
    override fun calibrationNote(): String = resources.gs(DexcomG7Strings.dexcom_g7_calibration_note)

    /**
     * Gives the value to the driver, which sends it the next time the sensor is heard. What the sensor
     * answers is on the status screen. Only to the sensor in use: a pre-soak sensor does not feed the
     * loop, and a calibration it accepted would stay in it for the whole of its own life.
     */
    override suspend fun calibrate(bgMgdl: Double): String? {
        val now = nowMs()
        // Rounded, not cut: 2.2 mmol/L is 39.6 mg/dL and must not become 39
        val value = bgMgdl.roundToInt()
        // Checked again: time has passed since the user saw the confirmation
        refusalText(G7CalibrationGate.check(value, now, now, warmupPhase, lastProductionReading))?.let { return it }
        if (!driver.offerCalibration(value, now)) return resources.gs(DexcomG7Strings.dexcom_g7_calibration_not_sent)
        // A BG check, as every source that takes calibrations stores one: it shows on the graph and in the treatments
        persistenceLayer.insertCgmSourceData(
            Sources.DexcomG7, emptyList(), listOf(PersistenceLayer.Calibration(now, value.toDouble(), GlucoseUnit.MGDL)), null
        )
        return null
    }

    private fun refusalText(refusal: G7CalibrationGate.Refusal?): String? {
        if (refusal == null) return null
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_CALIBRATION: refused $refusal")
        return resources.gs(DexcomG7CalibrationText.refusal(refusal))
    }

    /** The whole session in hours, grace period included, or 0 while the sensor has not said it. */
    override val sensorLifetimeHours: Int
        get() = ((sensorSessionLengthMs(sensorStore) ?: 0L) / HOUR_MS).toInt()

    /** The Wear plugin is on. Without it nothing reaches a watch, so direct-to-watch is not offered. */
    private fun wearPluginEnabled(): Boolean =
        activePlugin.getSpecificPluginsList(PluginType.SYNC)
            .any { it.pluginDescription.pluginName == CoreUiStrings.wear && it.isEnabled() }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "dexcom_g7_settings",
        title = DexcomG7Strings.dexcom_g7_native,
        summary = DexcomG7Strings.dexcom_g7_plugin_summary,
        // Settings only. Start, warm-up and status are buttons of the plugin's Status tab.
        items = listOf(
            DexcomG7BooleanKey.AutoPromote,
            DexcomG7IntKey.AutoPromoteHours,
            // No sensor change settings: the driver knows the real start, so there is nothing to
            // choose. The plugin always writes the SENSOR_CHANGE the overview sensor age reads (see
            // logSensorChange).
        ) + listOfNotNull(
            // Only where a watch link exists and the Wear plugin is on.
            DexcomG7BooleanKey.WatchDirect.takeIf { watchHandover.isOffered },
            DexcomG7BooleanKey.WatchReadingsToLoop.takeIf { watchHandover.isOffered },
        ),
        icon = pluginDescription.icon,
    )

    override suspend fun onStart() {
        super.onStart()
        sensorAlertsLock.withLock {
            sensorAlertsRunning = true
            sensorAlerts.onStart(nowMs())
        }
        workScopeLock.withLock { stopped = false }
        ioScope()
        syncDriverFromPrefs()
        // Rehydrate the ingest dedup BEFORE any reconnect can deliver glucose, so an app update /
        // restart cannot re-insert already-stored readings (duplicates halt the loop). Sequence floor
        // from the sensor store + the times of all recent readings in the DB, whichever sensor or source they are from:
        // the sensor sends its last 3 hours again, and only the holes in them are to be filled.
        val recentTs = try {
            persistenceLayer.getBgReadingsDataFromTime(nowMs() - INGEST_SEED_WINDOW_MS, ascending = true)
                .map { it.timestamp }
        } catch (t: Throwable) {
            aapsLogger.error(LTag.BGSOURCE, "DEXCOM_G7_BG: ingest seed query failed: ${t.message}", t)
            emptyList()
        }
        DexcomG7Ingest.seed(sensorStore.loadLastIngestSequence(), recentTs)
        refreshProductionLifecycle()
        // Before either slot resumes: an install that hit the cross-slot collision was left with the
        // same MAC in both stores, and the two resumes below would recreate it on every start.
        reconcileSlotsOnSameSensor()
        val autoResumeQueued = driver.resumeStoredSession()
        val stagingResumeQueued = resumeStagingSessionIfStored()
        warmupPhase = driver.warmupState().phase
        // The privilege the OEM profiles have been asking for since they were written. Only when a
        // sensor is actually stored: no session wanted, no service.
        refreshSessionService()
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_G7_SESSION: plugin start " +
                "autoResumeQueued=$autoResumeQueued " +
                "stagingResumeQueued=$stagingResumeQueued",
        )
        feedJob?.cancel()
        feedJob = ioScope()?.launch {
            while (true) {
                refreshFeed()
                delay(FEED_CHECK_MS)
            }
        }
        watchStagingClock()
        ioScope()?.let { watchHandover.start(it) }
    }

    override suspend fun onStop() {
        sensorAlertsLock.withLock {
            sensorAlertsRunning = false
            _sensorProblem.value = null
            stopStep("alerts") { alertRaiser.stop() }
        }
        // First: from here on no new work may start, also not from a callback that arrives while
        // the drivers below are shutting down.
        workScopeLock.withLock { stopped = true }
        // Each step on its own: a driver that throws must not skip the steps after it. The work
        // cancel and the session service stop must always run.
        // Before the drivers go: the watch lets the sensor go too.
        stopStep("watch handover stop") { watchHandover.stop() }
        stopStep("watchdog cancel") { cancelReconnectWatchdog() }
        stopStep("staging watchdog cancel") { cancelStagingReconnectWatchdog() }
        stopStep("staging clock cancel") { stagingClock?.cancel(); stagingClock = null }
        stopStep("feed check cancel") { feedJob?.cancel() }
        feedJob = null
        // Only the instances that exist. Asking the registry for "the driver" would build a new
        // one just to shut it down.
        host.existingProductionDriver()?.let { production ->
            stopStep("production removeWatcher") { production.removeWatcher(this) }
            stopStep("production shutdown") { production.shutdown() }
        }
        // Tear down any staging session too (independent of production).
        host.existingStagingDriver()?.let { staging ->
            stopStep("staging removeWatcher") { staging.removeWatcher(stagingWatcher) }
            stopStep("staging shutdown") { staging.shutdown() }
        }
        _bondRepair.value = G7BondRepairState.NONE
        stopStep("session service stop") { host.setSessionServiceWanted(false) }
        // Last, after the drivers are stopped. [stopped] already keeps late callbacks from making
        // a new scope.
        cancelWork()
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_SESSION: plugin stop")
        super.onStop()
    }

    /** One step of [onStop]. A throw is logged and does not stop the next steps. */
    private inline fun stopStep(name: String, step: () -> Unit) {
        try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            aapsLogger.error(LTag.BGSOURCE, "DEXCOM_G7_SESSION: plugin stop, $name failed: ${t.message}", t)
        }
    }

    /**
     * Make sure this plugin watches the production driver and that the driver has its platform.
     * Safe to call from the start wizard before connect.
     */
    fun syncDriverFromPrefs() {
        host.attachPlatform(host.attachProductionDriver(watcher = this))
    }

    override fun onWarmup(state: G7WarmupState) {
        warmupPhase = state.phase
        _warmup.value = state
        sensorAlertsLock.withLock { sensorAlerts.onWarmup(state, nowMs()) }
        // Set here, together with _warmup, instead of a collector: no coroutine runs while the
        // plugin is off, and the value can never lag behind _warmup.
        _warmupStatus.value = DexcomG7WarmupMapper.toCgmWarmupStatus(state)
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_G7_WARMUP: phase=${state.phase} remainingMs=${state.remainingMs} msg=${state.message}",
        )
        state.sensorStartEpochMs?.let {
            sensorReportsStart = true
            adoptSensorReportedStart(it)
        }
        refreshAlerts()
    }

    /** One writer of the sensor change at a time: each looks first whether there is one, so two at once wrote two. */
    private val reportedStartGate = Mutex()

    /**
     * Take the insertion time the sensor reports, once per sensor.
     *
     * A sensor that was already running when AAPS connected to it (started in xDrip+, in the Dexcom
     * app, or before AAPS was installed again) got the time of that connection as its start, so its
     * age and its end alarms were wrong until the user corrected it by hand. Every G7 / ONE+ glucose
     * message carries the time since activation, so the real start is known.
     *
     * Only the `SENSOR_CHANGE` at the old start goes (the one this plugin wrote for it). An event of
     * an earlier sensor stays, and a start the user corrected by hand is kept.
     */
    private fun adoptSensorReportedStart(reportedStartMs: Long) {
        ioScope()?.launch {
            reportedStartGate.withLock {
                val currentStartMs = sensorStore.loadSessionStart()
                when (reportedStartDecision(sensorStore, reportedStartMs)) {
                    // A start that cannot be right: the start from the app is the best one known.
                    DexcomG7SensorReportedStart.Decision.IGNORE -> writeWaitingSensorChange(currentStartMs)

                    // A sensor just started in the app has no event yet, so nothing is moved for a few
                    // minutes of difference: it takes the start of the sensor like any other. The
                    // sensor counts from the moment it was applied, which is before the tap.
                    DexcomG7SensorReportedStart.Decision.SAME   ->
                        if (sensorChangeWaitsForStartMs != 0L) {
                            sensorChangeWaitsForStartMs = 0L
                            moveToReportedStart(currentStartMs, reportedStartMs)
                        } else {
                            sensorStore.markSessionStartSettled()
                        }

                    DexcomG7SensorReportedStart.Decision.MOVE   -> {
                        // Written by the move, at the start of the sensor.
                        sensorChangeWaitsForStartMs = 0L
                        moveToReportedStart(currentStartMs, reportedStartMs)
                    }
                }
            }
        }
    }

    /** Whether the start the sensor of [store] reports replaces the one stored for it. The same rule for both slots. */
    private fun reportedStartDecision(store: G7SensorStore, reportedStartMs: Long): DexcomG7SensorReportedStart.Decision =
        DexcomG7SensorReportedStart.decide(
            settled = store.isSessionStartSettled(),
            currentStartMs = store.loadSessionStart(),
            reportedStartMs = reportedStartMs,
            nowMs = nowMs(),
            maxAgeMs = DexcomG7Staging.sessionLengthMs(sensorSessionLengthMs(store)),
        )

    /**
     * Take the insertion time the pre-soak sensor reports, once per sensor, as [adoptSensorReportedStart] does for the
     * sensor in use. A sensor settles on the body, so its settling time counts from the moment it was applied. Counted
     * from the tap, a sensor worn for days had to wait 12 hours more before the loop could use it.
     *
     * No `SENSOR_CHANGE` is written here: the pre-soak is not the loop's sensor yet. The switch writes it, at this start.
     */
    private fun adoptStagingReportedStart(reportedStartMs: Long) {
        if (reportedStartDecision(stagingStore, reportedStartMs) == DexcomG7SensorReportedStart.Decision.IGNORE) return
        val tapMs = stagingStore.loadSessionStart()
        stagingStore.overwriteSessionStart(reportedStartMs)
        stagingStore.markSessionStartSettled()
        refreshStagingLifecycle()
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_STAGING: start taken from the sensor from=$tapMs to=$reportedStartMs")
    }

    /**
     * Write the `SENSOR_CHANGE` that [onSensorSessionStarted] left waiting, at [startMs]. Does nothing
     * when none waits. Call it under [reportedStartGate].
     */
    private suspend fun writeWaitingSensorChange(startMs: Long) {
        if (sensorChangeWaitsForStartMs == 0L) return
        sensorChangeWaitsForStartMs = 0L
        if (startMs <= 0L) return
        if (writeSensorChangeIfNoneNear(startMs)) rxBus.send(EventRefreshOverview(from = "DexcomG7 sensor start"))
    }

    /** Internal for the tests only: they check which sensor change it removes. */
    internal suspend fun moveToReportedStart(currentStartMs: Long, reportedStartMs: Long) {
        // Only the event this plugin wrote for the old start: one logged by hand or synced from
        // Nightscout is never removed.
        val ownAt = preferences.get(DexcomG7LongKey.OwnSensorChangeAt)
        val removed = if (currentStartMs > 0L && ownAt > 0L) {
            persistenceLayer.getTherapyEventDataFromToTime(
                currentStartMs - SENSOR_CHANGE_MATCH_TOLERANCE_MS,
                currentStartMs + SENSOR_CHANGE_MATCH_TOLERANCE_MS,
            ).filter { it.type == TE.Type.SENSOR_CHANGE && it.timestamp == ownAt }
        } else {
            emptyList()
        }
        removed.forEach { event ->
            persistenceLayer.invalidateTherapyEvent(
                id = event.id,
                action = Action.CAREPORTAL_REMOVED,
                source = Sources.DexcomG7,
                note = event.note,
                listValues = listOf(
                    ValueWithUnit.Timestamp(event.timestamp),
                    ValueWithUnit.TEType(event.type),
                ),
            )
        }
        val taken = persistenceLayer.getTherapyEventDataIncludingInvalidFromTime(reportedStartMs, true)
            .filter { it.type == TE.Type.SENSOR_CHANGE }
            .map { it.timestamp }
            .toSet()
        val stampMs = DexcomG7SensorStartCorrection.freeTimestamp(reportedStartMs, taken)
        sensorStore.overwriteSessionStart(stampMs)
        sensorStore.markSessionStartSettled()
        val written = writeSensorChangeIfNoneNear(stampMs)
        healedSensorChangeStartMs = stampMs
        refreshProductionLifecycle()
        rxBus.send(EventRefreshOverview(from = "DexcomG7 sensor start"))
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_G7_SESSION: start taken from the sensor from=$currentStartMs to=$stampMs " +
                "removedSensorChanges=${removed.size} written=$written",
        )
    }

    /**
     * Watcher callback thread is not guaranteed (the real driver may call from its BLE executor).
     *
     * ⚠️ ASYNC IMPACT: GV mapping on the callback thread; [PersistenceLayer.insertCgmSourceData]
     * runs on [ioScope] (IO). Do not block the BLE executor from this callback.
     */
    override fun onGlucose(sample: G7GlucoseSample) {
        if (!DexcomG7Ingest.mayFeedLoop(sample)) {
            aapsLogger.warn(LTag.BGSOURCE, "DEXCOM_G7_BG: refused a ${sample.displaySlot} slot reading, it never feeds the loop")
            return
        }
        if (DexcomG7Ingest.isWarmupBlockingIngest(warmupPhase)) {
            aapsLogger.debug(
                LTag.BGSOURCE,
                "DEXCOM_G7_BG: ignored during WARMING ${sample.mgdl.toInt()} @${sample.timestampMs}",
            )
            return
        }
        // A real glucose reading means warm-up / (re)connection is over. Force READY, so no screen goes on showing
        // it when the driver never emits an explicit READY event. Idempotent: only fires while a non-terminal
        // warm-up phase is still showing.
        if (warmupPhase != G7WarmupState.Phase.READY && warmupPhase != G7WarmupState.Phase.IDLE) {
            onWarmup(G7WarmupState(phase = G7WarmupState.Phase.READY))
        }
        if (sample.timestampMs > (lastProductionReading?.timestampMs ?: Long.MIN_VALUE)) lastProductionReading = sample
        sensorAlertsLock.withLock { sensorAlerts.onReading(sample.timestampMs) }
        refreshFeed()
        ingestToLoop(sample, sensorStore)
    }

    /**
     * Readings the watch took itself, already checked by [DexcomG7WatchHandover] (setting on, same
     * sensor, value in range, not in the future). They go to the loop the same way as the phone's
     * own, minus the ones the phone already has.
     *
     * The phone's link state, its sensor alarms, its last reading and its sequence floor are left
     * alone: they tell about the phone's own link to the sensor, which is still missing.
     */
    private fun onWatchReadings(samples: List<G7GlucoseSample>) {
        if (DexcomG7Ingest.isWarmupBlockingIngest(warmupPhase)) {
            aapsLogger.debug(LTag.BGSOURCE, "DEXCOM_G7_BG: ${samples.size} watch readings ignored during WARMING")
            return
        }
        // Also the readings the phone has already: they show the watch still hears the sensor.
        sensorAlertsLock.withLock { samples.forEach { sensorAlerts.onWatchReading(it.timestampMs) } }
        refreshFeed()
        val fresh = samples.filter { DexcomG7Ingest.shouldAcceptFromWatch(it) }
        if (fresh.isEmpty()) return
        val glucoseValues = fresh.map { DexcomG7Ingest.mapToGv(it) }
        ioScope()?.launch {
            val result = persistenceLayer.insertCgmSourceData(
                Sources.DexcomG7,
                glucoseValues,
                emptyList(),
                sensorInsertionTime = null,
            )
            aapsLogger.info(
                LTag.BGSOURCE,
                "DEXCOM_G7_BG: watch readings inserted: ${result.inserted.size}, updated: ${result.updated.size}, " +
                    "newest ts=${fresh.maxOf { it.timestampMs }}",
            )
        }
    }

    /**
     * Dedup + publish a reading to the loop (`insertCgmSourceData`) and persist its ingest high-water
     * mark to [store].
     */
    private fun ingestToLoop(sample: G7GlucoseSample, store: G7SensorStore) {
        if (!DexcomG7Ingest.shouldAccept(sample)) {
            aapsLogger.debug(
                LTag.BGSOURCE,
                "DEXCOM_G7_BG: dedup drop ${sample.mgdl.toInt()} @${sample.timestampMs} seq=${sample.sequence}",
            )
            return
        }
        val glucoseValues = listOf(DexcomG7Ingest.mapToGv(sample))
        ioScope()?.launch {
            val result = persistenceLayer.insertCgmSourceData(
                Sources.DexcomG7,
                glucoseValues,
                emptyList(),
                sensorInsertionTime = null,
            )
            aapsLogger.info(
                LTag.BGSOURCE,
                "DEXCOM_G7_BG: insert complete — inserted: ${result.inserted.size}, updated: ${result.updated.size}",
            )
            // Persist the ingest high-water mark so a restart/update can't re-insert this reading,
            // and anchor the production sensor's lifecycle (session start) on first reading.
            store.saveLastIngest(sample.sequence, sample.timestampMs)
            // Until the sensor reports its own start, the first reading stands in for it.
            store.saveSessionStartIfAbsent(sample.timestampMs)
            // A sensor that does not report its start (the older glucose message) never answers:
            // its first reading ends the wait, and the start from the app is used.
            if (!sensorReportsStart) reportedStartGate.withLock { writeWaitingSensorChange(store.loadSessionStart()) }
            refreshProductionLifecycle()
        }
    }

    /**
     * The user explicitly started [deviceAddress] from the start wizard: anchor the sensor age on
     * that moment. The `SENSOR_CHANGE` therapy event is not written here: it waits for the first
     * glucose message, which says when the sensor really started (see [sensorChangeWaitsForStartMs]).
     * That message comes during the warm-up too, so the wait is short.
     *
     * Without the event the overview sensor age stayed empty for this source (nothing ever wrote it)
     * and had to be entered by hand in Care. Anchoring on the user action rather than on the first
     * reading keeps the age honest — the first reading only arrives after the ~30 min warm-up.
     *
     * No-op when the same sensor is simply re-connected, so re-pairing a running sensor does not
     * rejuvenate its age.
     *
     * @param previousMac MAC stored for the running session before this start, so a sensor anchored
     *   by an older build (session start without its owner MAC) is still seen as the same sensor.
     */
    fun onSensorSessionStarted(
        deviceAddress: String,
        previousMac: String?,
        startMs: Long = nowMs(),
    ) {
        // A first pairing happens after onStart, when nothing was stored yet and so no service was
        // asked for. Before the early return: adopting the same sensor again is still a session.
        if (profileWantsForegroundService()) {
            host.setSessionServiceWanted(true)
        }
        // The caller's timestamp: the start time in AAPS, or the pre-soak start of a promoted sensor.
        // It is replaced by the start the sensor reports as soon as that arrives. There is no anchor
        // on an earlier SENSOR_CHANGE any more: it picked up the previous sensor's event when a sensor
        // was replaced within a day, and moving it later removed that event.
        if (!sensorStore.startSessionForSensor(deviceAddress, startMs, previousMac)) return
        // Another sensor, known by its address: a typed code has no serial to tell it by.
        DexcomG7Ingest.onSensorChanged()
        // The sensor change waits for the sensor, so the repair that the lifecycle refresh starts
        // must not write it now either.
        healedSensorChangeStartMs = startMs
        sensorReportsStart = false
        sensorChangeWaitsForStartMs = startMs
        refreshProductionLifecycle()
    }

    /**
     * Creates the `SENSOR_CHANGE` therapy event the overview sensor age reads, unless one is already
     * there (see [writeSensorChangeIfNoneNear]). Always on for this source: the shared "create sensor
     * change" setting is for sources where another app may log the event too, which cannot happen
     * here, so this plugin does not read it.
     */
    private fun logSensorChange(startMs: Long) {
        ioScope()?.launch { reportedStartGate.withLock { writeSensorChangeIfNoneNear(startMs) } }
    }

    /**
     * Writes a `SENSOR_CHANGE` at [startMs] unless a valid one exists within
     * [SENSOR_CHANGE_MATCH_TOLERANCE_MS] (logged by hand, synced from Nightscout, or written before):
     * that one is kept and no second one is added.
     *
     * @return true when a sensor change was really written
     */
    private suspend fun writeSensorChangeIfNoneNear(startMs: Long): Boolean {
        val near = persistenceLayer.getTherapyEventDataFromToTime(
            startMs - SENSOR_CHANGE_MATCH_TOLERANCE_MS,
            startMs + SENSOR_CHANGE_MATCH_TOLERANCE_MS,
        ).firstOrNull { it.type == TE.Type.SENSOR_CHANGE }
        if (near != null) {
            aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_SESSION: sensor change kept at ${near.timestamp}, none written for $startMs")
            return false
        }
        return writeSensorChange(startMs)
    }

    /**
     * @return true when a sensor change was really written (the DB refuses a duplicate timestamp).
     *   A written event is remembered as this plugin's own ([DexcomG7LongKey.OwnSensorChangeAt]).
     */
    private suspend fun writeSensorChange(startMs: Long): Boolean {
        val result = persistenceLayer.insertCgmSourceData(
            Sources.DexcomG7,
            emptyList(),
            emptyList(),
            sensorInsertionTime = startMs,
        )
        val inserted = result.sensorInsertionsInserted.isNotEmpty()
        if (inserted) preferences.put(DexcomG7LongKey.OwnSensorChangeAt, startMs)
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_G7_SESSION: sensor change logged startMs=$startMs " +
                "inserted=${result.sensorInsertionsInserted.size}",
        )
        return inserted
    }

    override fun onSession(up: Boolean, reason: String?) {
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_SESSION: up=$up reason=$reason")
        if (up) lastSessionUpAtMs = nowMs()
        // A session that ended because someone asked for it must stay ended. Everything else — a
        // lost link, an error, the EGV loop falling out — is a candidate for the watchdog.
        when {
            DexcomG7Staging.slotShouldBeAskedAgain(up, reason) -> armReconnectWatchdog()
            else                                               -> cancelReconnectWatchdog()
        }
        // A new sensor, or a new key after a re-pairing: the watch must follow. Sends only on a change.
        ioScope()?.launch { watchHandover.refresh(if (up) "session up" else "session down") }
    }

    private val _bondRepair = MutableStateFlow(G7BondRepairState.NONE)

    /** Where a stale Android bond of the production sensor and its repair stand, see `G7BondRepair`. */
    internal val bondRepair: StateFlow<G7BondRepairState> = _bondRepair.asStateFlow()

    override fun onBondRepair(state: G7BondRepairState) {
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_BOND: repair state=$state")
        _bondRepair.value = state
        refreshAlerts()
    }

    /**
     * The user asks to repair a stale bond. The production session removes the bond after its
     * current link. Android then shows a pairing request at the next pairing, which the user must
     * accept.
     *
     * For the user the repair starts with the tap, so the screen says REPAIRING and the alert ends at
     * once, even if the bond goes only up to one sensor cycle later. If the session does not remove
     * the bond after all, it reports its state again and the button comes back.
     */
    fun requestBondRepair() {
        val driver = host.existingProductionDriver()
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_BOND: repair asked driver=${driver != null} state=${_bondRepair.value}")
        if (driver == null || _bondRepair.value != G7BondRepairState.BROKEN) return
        driver.requestBondRepair()
        onBondRepair(G7BondRepairState.REPAIRING)
    }

    /**
     * Asks for a connection again, and again, while the session stays down.
     *
     * One watch at a time: a new one replaces the old, so a session that flaps does not leave a
     * queue behind. It does nothing when the driver has already brought the session back by itself,
     * which is the normal case, and nothing when no sensor is stored.
     *
     * It keeps asking until the session is up. A new session that ends before its link is up
     * reports an error and no "session down", so nothing would arm a second watch: after one
     * question the phone waited for ever (field log 26/11/2026).
     */
    private fun armReconnectWatchdog() {
        reconnectWatchdog?.cancel()
        reconnectWatchdog = ioScope()?.launch {
            while (true) {
                delay(reconnectWatchdogMs)
                if (driver.isSessionUp()) return@launch
                val real = driver
                aapsLogger.info(
                    LTag.BGSOURCE,
                    "DEXCOM_G7_SESSION: session still down after ${reconnectWatchdogMs / 60_000} min, asking again",
                )
                host.attachPlatform(real)
                real.resumeStoredSession()
            }
        }
    }

    private fun cancelReconnectWatchdog() {
        reconnectWatchdog?.cancel()
        reconnectWatchdog = null
    }

    /**
     * Asks for the pre-soak link again when that slot's own session has been down for a while.
     *
     * The production watchdog only calls [DexcomG7Host.productionDriver]. A pre-soak whose
     * session thread had exited stayed down until the next time the plugin started. This is the
     * same net, aimed at the other driver, and it never touches the sensor that feeds the loop.
     */
    private fun armStagingReconnectWatchdog() {
        val next = ioScope()?.launch {
            // Keeps asking, see armReconnectWatchdog.
            while (true) {
                delay(reconnectWatchdogMs)
                if (stagingDriver.isSessionUp()) return@launch
                if (!stagingStore.loadSlotPresent()) return@launch
                aapsLogger.info(
                    LTag.BGSOURCE,
                    "DEXCOM_G7_STAGING: session still down after ${reconnectWatchdogMs / 60_000} min, asking again",
                )
                val real = stagingDriver
                host.attachPlatform(real)
                real.addWatcher(stagingWatcher)
                real.resumeStoredSession()
            }
        } ?: return
        val previous = stagingWatchdogLock.withLock {
            val old = stagingReconnectWatchdog
            stagingReconnectWatchdog = next
            old
        }
        previous?.cancel()
    }

    private fun cancelStagingReconnectWatchdog() {
        val previous = stagingWatchdogLock.withLock {
            val old = stagingReconnectWatchdog
            stagingReconnectWatchdog = null
            old
        }
        previous?.cancel()
    }

    /** Re-reads the soak clock while a pre-soak sensor is present. See [stagingClock]. */
    private fun watchStagingClock() {
        stagingClock?.cancel()
        stagingClock = ioScope()?.launch {
            while (true) {
                delay(STAGING_CLOCK_MS)
                if (!stagingPresent) continue
                refreshStagingLifecycle()
                refreshStagingState()
            }
        }
    }

    /**
     * Loads the pre-soak total and its high-water mark, repairing a total that backfill replays
     * inflated before the mark existed.
     */
    private fun restoreStagingProgress() {
        val storedCount = stagingStore.loadSlotValidEgvCount()
        val storedNewest = stagingStore.loadSlotNewestEgvMs()
        val repaired = DexcomG7Staging.repairCollectedCount(
            storedCount = storedCount,
            newestCountedMs = storedNewest,
            sessionStartMs = stagingStore.loadSessionStart(),
            nowMs = nowMs(),
        )
        stagingValidEgvCount = repaired.count
        stagingNewestCountedMs = repaired.newestCountedMs
        if (repaired.count != storedCount || repaired.newestCountedMs != storedNewest) {
            stagingStore.saveSlotProgress(
                present = true,
                validEgvCount = repaired.count,
                newestEgvMs = repaired.newestCountedMs,
            )
            aapsLogger.info(
                LTag.BGSOURCE,
                "DEXCOM_G7_STAGING: reading count repaired from $storedCount to ${repaired.count}",
            )
        }
    }

    /**
     * Whether this phone's OEM profile asks for a foreground service.
     *
     * Every profile says true today, which is why the flag looked dead. It is read rather than
     * assumed so a future profile can opt out on a stack where the service costs more than it buys.
     */
    private fun profileWantsForegroundService(): Boolean =
        DeviceProfileRegistry.resolve().useForegroundService

    /**
     * Keep the `connectedDevice` service alive while EITHER slot has a sensor stored, and give the
     * privilege back when neither does.
     *
     * A pre-soak is a Bluetooth session like any other, so a phone whose only stored sensor is a
     * pre-soak needs the service just as much. It never throws: it is called from production paths
     * as well as from pre-soak ones.
     *
     * The `runCatching` is on purpose: a failure is logged and does not break a promotion.
     */
    private fun refreshSessionService() {
        runCatching {
            val wanted = profileWantsForegroundService() &&
                (sensorStore.load() != null || stagingStore.load() != null)
            host.setSessionServiceWanted(wanted)
        }.onFailure { t ->
            aapsLogger.error(LTag.BGSOURCE, "DEXCOM_G7_SESSION: session service refresh failed, ${t.message}", t)
        }
    }

    override fun onError(message: String, fatal: Boolean) {
        aapsLogger.error(LTag.BGSOURCE, "DEXCOM_G7_ERROR: fatal=$fatal $message")
    }

    // ---------------- Dual-sensor (staging / pre-soak) ----------------

    /**
     * Undoes a poisoned pair of stores: the same transmitter recorded in both slots.
     *
     * The arbiter stops a second session being opened, but it cannot decide *which* slot was the
     * mistake, and it would leave the loser of the race silently unable to connect for the rest of
     * the run. So the ambiguity is resolved here, once, before anything connects.
     *
     * Production wins on purpose. It is the sensor the loop is dosing on, its store carries the
     * session start the overview sensor age reads, and a pre-soak is by definition the disposable
     * one. The staging slot is cleared the same way an explicit cancel clears it, so a later pre-soak
     * starts from a genuine fresh soak clock rather than inheriting a start time it did not earn.
     */
    private fun reconcileSlotsOnSameSensor() {
        val productionMac = sensorStore.load()?.lastMac ?: return
        if (!DexcomG7Staging.isSameTransmitter(stagingStore.load()?.lastMac, productionMac)) return
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_G7_STAGING: both slots hold the same sensor — clearing the pre-soak slot, " +
                "production keeps it (cross-slot collision recovery)",
        )
        val _ = runCatching { stagingDriver.removeWatcher(stagingWatcher) }
        val _ = runCatching { stagingDriver.disconnect() }
        val _ = runCatching { stagingDriver.shutdown() }
        val _ = runCatching { stagingStore.clearAll() }
        stagingPresent = false
        stagingWarmupDone = false
        stagingAnswered = false
        stagingLastWarmup = null
        stagingValidEgvCount = 0
        stagingNewestCountedMs = 0L
        stagingLastValueMgdl = null
        stagingLastValueAtMs = null
        stagingBufferLock.withLock { stagingBuffer.clear() }
        _stagingLifecycle.value = null
        refreshStagingState()
        refreshStagingEvidence()
    }

    /**
     * Whether [deviceAddress] is the sensor the pre-soak slot holds.
     *
     * The one thing the dual-slot design cannot separate is the sensor itself. Two slots on one MAC
     * means two KEKS handshakes over a single ACL link: both GATT clients subscribe to the same Auth
     * and ExtraData characteristics, so each receives the other's notifications and the transmitter
     * sees one interleaved write stream. A field log showed both sides dying inside libkeks within
     * 1.6 s of the second connect, on a handshake that had just reported `authenticated=1`. It is
     * not a race that sometimes bites — it is certain.
     */
    fun isStagingSensor(deviceAddress: String): Boolean =
        DexcomG7Staging.isSameTransmitter(stagingStore.load()?.lastMac, deviceAddress)

    /** Whether [deviceAddress] is the sensor currently feeding the loop — see [isStagingSensor]. */
    fun isProductionSensor(deviceAddress: String): Boolean =
        DexcomG7Staging.isSameTransmitter(sensorStore.load()?.lastMac, deviceAddress)

    /**
     * Starts a pre-soak on [deviceAddress].
     *
     * @return false when the request was refused because that sensor already feeds the loop. The
     *   caller must not connect the staging driver in that case. Refusing here rather than only in
     *   the UI keeps the invariant for every future call site.
     */
    fun beginStaging(deviceAddress: String): Boolean {
        if (stopped) {
            aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_STAGING: refused, the plugin is stopped")
            return false
        }
        // Like onSensorSessionStarted, and before the early return: a pre-soak started while
        // production is stopped is still a Bluetooth session, and without this it would run its GATT
        // link with no foreground service at all.
        if (profileWantsForegroundService()) {
            host.setSessionServiceWanted(true)
        }
        if (isProductionSensor(deviceAddress)) {
            aapsLogger.info(
                LTag.BGSOURCE,
                "DEXCOM_G7_STAGING: refused — this sensor already feeds the loop, a pre-soak on it " +
                    "would run a second KEKS handshake on the same link",
            )
            return false
        }
        host.attachPlatform(stagingDriver)
        stagingDriver.addWatcher(stagingWatcher)
        stagingPresent = true
        // The soak clock starts here, and moves to the moment the sensor was applied as soon as the
        // sensor reports it (see [adoptStagingReportedStart]). It never waits for the first reading.
        // MAC-owned, so re-running the start on the same sensor keeps its clock while a different
        // sensor restarts it — a PIN-only entry can no longer inherit a previous sensor's soak.
        // Read before the driver overwrites the slot's MAC in saveIdentity / connect.
        val previousStagingMac = stagingStore.load()?.lastMac
        val newSensor = stagingStore.startSessionForSensor(deviceAddress, nowMs(), previousStagingMac)
        if (newSensor) {
            // Another sensor: everything the previous soak collected is void.
            stagingWarmupDone = false
            stagingAnswered = false
            stagingLastWarmup = null
            stagingValidEgvCount = 0
            stagingNewestCountedMs = 0L
            stagingLastValueMgdl = null
            stagingLastValueAtMs = null
            stagingBufferLock.withLock { stagingBuffer.clear() }
            // Durability: a restart must be able to tell "a staging sensor is warming" from "no
            // staging sensor" — see resumeStagingSessionIfStored.
            stagingStore.saveSlotProgress(present = true, validEgvCount = 0, newestEgvMs = 0L)
            stagingStore.saveSlotWarmupDone(false)
        } else {
            // Same sensor started again (one extra tap on the start wizard is enough). The store keeps
            // its soak clock, so its progress must be kept too: resetting it sent a settled slot back
            // to warm-up and hid the promote button for another ~30 min for nothing.
            stagingWarmupDone = stagingStore.loadSlotWarmupDone()
            restoreStagingProgress()
        }
        stagingWarming = !stagingWarmupDone
        refreshStagingLifecycle()
        refreshStagingState()
        refreshStagingEvidence()
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_STAGING: begin")
        return true
    }

    /**
     * Restore a STAGING sensor after a process / plugin restart.
     *
     * Without this the dual-instance split silently lost the pre-soak sensor: [onStart] only resumed
     * the production driver, so a staged sensor that was already authenticated (identity + MAC +
     * KEKS key persisted in its own store) had **no** session recreated — it could never reconnect,
     * never leave warm-up and never reach the promotion gate, while its in-memory state reset to
     * ABSENT. Never publishes to the loop: promotion stays an explicit user action.
     */
    private fun resumeStagingSessionIfStored(): Boolean {
        if (!stagingStore.loadSlotPresent()) return false
        host.attachPlatform(stagingDriver)
        stagingDriver.addWatcher(stagingWatcher)
        // The driver itself vetoes an incomplete stored session (no MAC / PIN / KEKS key).
        // It also returns false when a session is ALREADY running (nothing to queue) — tearing the
        // slot down there would drop a live pre-soak on a plugin disable/enable cycle.
        val alreadyRunning = stagingDriver.isSessionUp()
        val queued = stagingDriver.resumeStoredSession()
        if (!queued && !alreadyRunning) {
            // Nothing is running for this slot, so it must not be shown as a warming sensor — that
            // was the "stuck in warm-up forever" state. The store is kept intact (clearing it would
            // reset session_start and let a re-start skip the soak), so the user can simply re-run
            // the staging start from the start wizard.
            val _ = runCatching { stagingDriver.removeWatcher(stagingWatcher) }
            stagingPresent = false
            stagingLastWarmup = null
            stagingWarming = false
            _stagingLifecycle.value = null
            _stagingState.value = StagingState.ABSENT
            _stagingSettleRemainingMs.value = null
            aapsLogger.warn(
                LTag.BGSOURCE,
                "DEXCOM_G7_STAGING: auto-resume skipped — stored staging session incomplete, re-run the sensor start",
            )
            return false
        }
        stagingPresent = true
        restoreStagingProgress()
        // A settled sensor must not be shown as warming again after a restart — the latch is durable.
        stagingWarmupDone = stagingStore.loadSlotWarmupDone()
        stagingWarming = !stagingWarmupDone
        refreshStagingLifecycle()
        refreshStagingState()
        refreshStagingEvidence()
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_G7_STAGING: auto-resume queued=$queued alreadyRunning=$alreadyRunning " +
                "egvCount=$stagingValidEgvCount warmupDone=$stagingWarmupDone",
        )
        return true
    }

    /**
     * Stop and discard the staging sensor (no effect on production).
     *
     * Safe to call right after a promotion too: [stagingDriver] then resolves a brand new instance
     * (the promoted one was handed to [DexcomG7Host.promoteStagingInstance] and is production
     * now), so there is nothing here to tear down.
     */
    fun cancelStaging() {
        cancelStagingReconnectWatchdog()
        val _ = runCatching { stagingDriver.removeWatcher(stagingWatcher) }
        val _ = runCatching { stagingDriver.disconnect() }
        val _ = runCatching { stagingDriver.shutdown() }
        // Clear the staging store so a re-started staging session gets a FRESH session start. Without
        // this, a stale session_start_ms would let a new sensor reach READY without a real 12 h soak
        // (safety-critical settle-guard bypass).
        val _ = runCatching { stagingStore.clearAll() }
        stagingPresent = false
        stagingWarming = false
        stagingWarmupDone = false
        stagingAnswered = false
        stagingLastWarmup = null
        stagingValidEgvCount = 0
        stagingNewestCountedMs = 0L
        stagingLastValueMgdl = null
        stagingLastValueAtMs = null
        stagingBufferLock.withLock { stagingBuffer.clear() }
        _stagingLifecycle.value = null
        _stagingEvidence.value = null
        _stagingState.value = StagingState.ABSENT
        _stagingSettleRemainingMs.value = null
        // Cancelling the only pre-soak on a phone with no production sensor must give the privilege
        // back, otherwise the foreground service would run for ever.
        refreshSessionService()
        refreshAlerts()
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_STAGING: cancelled")
    }

    /**
     * SAFETY-CRITICAL: promote the staging
     * sensor to production — the ONLY action that changes the loop's glucose source. Guarded on
     * [StagingState.READY], or with [allowEarly] on recent readings. When the sensor in use has failed
     * or ended, only a pre-soak sensor that has failed itself is refused: see [promoteLocked].
     * On success: stops the old production sensor, resets the ingest dedup floor
     * (new EGV sequence space), migrates the staging identity into the production store (so a restart
     * durably resumes the promoted sensor), and hands the staging driver INSTANCE the production role
     * via [DexcomG7Host.promoteStagingInstance] — its live BLE link keeps feeding the loop
     * with no gap, and every other reader of [DexcomG7Host.productionDriver] (the
     * status screen, the reconnect watchdog) now sees it too.
     */
    override suspend fun promoteStagingToProduction(allowEarly: Boolean): PromotionResult {
        // The screen asks isStopped first and says why. This is the check for every other caller:
        // the pre-soak driver was shut down by onStop, so there is no running pre-soak to switch to.
        if (stopped) {
            aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_PROMOTE: refused, the plugin is stopped")
            return PromotionResult.Rejected(PromotionRejectReason.STAGING_ABSENT)
        }
        return promoteMutex.withLock { promoteLocked(allowEarly, byAuto = false) }
    }

    /** The promotion itself. Call it only while holding [promoteMutex]. */
    private suspend fun promoteLocked(allowEarly: Boolean, byAuto: Boolean): PromotionResult {
        cancelStagingReconnectWatchdog()
        if (!stagingPresent) return rejectPromotion(PromotionRejectReason.STAGING_ABSENT, allowEarly)
        // A sensor that says it has failed, or that its session is over, must never replace the one
        // that feeds the loop: for up to thirty minutes after the failure its last reading is still
        // fresh enough for the checks below. A problem the sensor can come back from (noise, a
        // temporary problem) is not refused here; the reading checks below decide for it.
        if (stagingFailed())
            return rejectPromotion(PromotionRejectReason.STAGING_SENSOR_FAILED, allowEarly)
        // The sensor in use has failed or ended: it gives the loop no reading any more. The checks below
        // protect a working sensor from a worse one, so here they only keep the loop without glucose.
        // The pre-soak sensor may still warm up or have few readings: its readings then go to the loop
        // when they come, as those of a new sensor started without a pre-soak do.
        val sensorInUseOut = productionOut
        // An early switch by the user needs only the end of the warm-up: one reading, see canPromoteEarly.
        // The automatic switch keeps the full count: nobody looks at the sensor when it happens.
        val minReadings = if (allowEarly && !byAuto) DexcomG7Staging.EARLY_MIN_VALID_EGV else DexcomG7Staging.STAGING_MIN_VALID_EGV
        if (!sensorInUseOut && stagingValidEgvCount < minReadings)
            return rejectPromotion(PromotionRejectReason.STAGING_NO_VALID_GLUCOSE, allowEarly)
        // Defense-in-depth: re-verify the REAL soak time from the trusted persisted start rather than
        // trusting the cached _stagingState — a stale start (e.g. cancel/restage) must never authorise
        // an under-soaked promotion onto the loop.
        val startMs = stagingStore.loadSessionStart()
        if (startMs <= 0L) return rejectPromotion(PromotionRejectReason.STAGING_NOT_SETTLED, allowEarly)
        if (!sensorInUseOut) {
            if (allowEarly) {
                // The user knowingly gives up the soak. The evidence gates stay: the warm-up is over,
                // and the last reading is recent — never a silent sensor.
                if (!DexcomG7Staging.canPromoteEarly(stagingValidEgvCount, stagingLastValueAtMs, nowMs()))
                    return rejectPromotion(PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE, allowEarly)
            } else {
                if (nowMs() - startMs < DexcomG7Staging.STAGING_MIN_SETTLE_MS)
                    return rejectPromotion(PromotionRejectReason.STAGING_NOT_SETTLED, allowEarly)
                if (_stagingState.value != StagingState.READY)
                    return rejectPromotion(PromotionRejectReason.STAGING_NOT_SETTLED, allowEarly)
            }
            // A silent pre-soak must not replace the sensor that feeds the loop. The card is recomputed
            // from the clock, so READY can be true with no recent reading. Thirty minutes is the gate
            // for every promotion, the button and the automatic switch alike.
            if (!DexcomG7Staging.readingFreshForPromotion(stagingLastValueAtMs, nowMs()))
                return rejectPromotion(PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE, allowEarly)
        }

        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_G7_PROMOTE: staging → production (by ${if (byAuto) "auto" else "user"}) early=$allowEarly " +
                "sensorInUseOut=$sensorInUseOut soakMs=${nowMs() - startMs} egvCount=$stagingValidEgvCount",
        )
        // The net must not ask for a link while the two instances are being swapped: it would ask the
        // instance that is about to be retired.
        cancelReconnectWatchdog()
        // Taken before the swap below: after it, `stagingDriver` would build a brand new instance,
        // and `driver` would already be the promoted one.
        val promoted = stagingDriver
        val outgoing = driver
        // 1) Retire the old production sensor — stop its callbacks (no more loop feed from it).
        val _ = runCatching { outgoing.removeWatcher(this) }
        val _ = runCatching { outgoing.disconnect() }
        // The live link is kept, so there is no gap in the glucose. Adding first and removing second
        // on purpose: a moment where both watchers fire costs one buffered reading (harmless, still
        // gated by [stagingPresent] below), while removing first would lose one.
        promoted.addWatcher(this)
        val _ = runCatching { promoted.removeWatcher(stagingWatcher) }
        // 2) New sensor = different EGV sequence space → reset the persistent dedup floor. The
        //    timestamps stay, so its backfill is not stored beside the readings of the old sensor.
        DexcomG7Ingest.onSensorChanged()
        // 3) Durability: migrate the staging identity into the production store so a later restart
        //    resumes the promoted sensor on the production driver.
        stagingStore.load()?.let { sensorStore.adopt(it, startMs, runCatching { stagingStore.loadSensorInfo() }.getOrNull()) }
        // 4) Close the pre-soak slot BEFORE its file is wiped: the staging
        // callbacks are guarded on [stagingPresent], so a reading still in flight can no longer
        // write `slot_warmup_done` / `slot_present` back into the file that is about to be cleared.
        stagingPresent = false
        // The sensor that was out is retired. The next refreshAlerts reads the state of the new one.
        productionOut = false
        stagingWarming = false
        stagingWarmupDone = false
        stagingAnswered = false
        stagingLastWarmup = null
        stagingValidEgvCount = 0
        stagingNewestCountedMs = 0L
        stagingLastValueMgdl = null
        stagingLastValueAtMs = null
        stagingBufferLock.withLock { stagingBuffer.clear() }
        _stagingLifecycle.value = null
        _stagingEvidence.value = null
        _stagingState.value = StagingState.ABSENT
        _stagingSettleRemainingMs.value = null
        // 5) Swap the registry: the host's production driver is now the promoted instance
        // everywhere — the status screen and the reconnect watchdog read it directly, and
        // before this swap they kept reading the retired instance for the rest of the session (the
        // "Status stuck at IDLE" and "no reconnect after a dropped link" bugs).
        // It also rebinds the promoted instance onto the production file, so it must happen BEFORE
        // the staging file is cleared: its live link reads that file on every reconnect.
        val retired = host.promoteStagingInstance()
        // A stale bond of the old sensor says nothing about the new one. The alerts follow in onWarmup below.
        _bondRepair.value = G7BondRepairState.NONE
        val _ = runCatching { retired?.shutdown() }
        val _ = runCatching { if (outgoing !== promoted && outgoing !== retired) outgoing.shutdown() }
        // 6) Only now retire the staging store — nothing points at it any more.
        stagingStore.clearAll()
        // The last reading belongs to the sensor just retired: a calibration must wait for the new one.
        lastProductionReading = null
        // The promoted sensor becomes the loop's sensor: its age must show on the overview from the
        // moment it was applied (its staging start, verified above), not from the promotion.
        // Marked as handled first, so the lifecycle refresh below does not write it a second time.
        healedSensorChangeStartMs = startMs
        logSensorChange(startMs)
        // The promoted instance is now `default()`. Make sure this plugin watches it.
        val _ = runCatching { host.attachProductionDriver(watcher = this) }
        // The production status (_warmup) was last set by the OLD production driver and nothing else
        // pushes to it here: a steady-state promoted driver emits no new phase-change event, so
        // without this the Status screen keeps showing whatever phase production had before the
        // promotion (e.g. stuck at IDLE) until the app restarts and onStart() re-polls the driver.
        onWarmup(promoted.warmupState())
        refreshProductionLifecycle()
        // The watch follows the production sensor only, so it gets the promoted one now.
        watchHandover.resend("pre-soak promoted")
        // One sensor moved from the pre-soak slot into production, so the service is still wanted,
        // but the reason for it has changed. Asked again so the two slots are counted as they are.
        refreshSessionService()
        // A pre-soak whose link happened to be down at this exact moment must not leave the loop
        // without a sensor until the watchdog wakes up 5 min later.
        val followUpFailure: Throwable? = try {
            if (!promoted.isSessionUp()) promoted.resumeStoredSession()
            null
        } catch (thrown: Throwable) {
            thrown
        }
        if (followUpFailure != null) {
            // Same protection as refreshSessionService: a throw while reading the
            // store must not escape. The flag is whatever load() actually returned.
            val identityPresent = runCatching { sensorStore.load() != null }.getOrElse { thrown ->
                aapsLogger.error(
                    LTag.BGSOURCE,
                    "DEXCOM_G7_PROMOTE: production identity unreadable, ${thrown.message}",
                    thrown,
                )
                false
            }
            val text = if (identityPresent) {
                DexcomG7Strings.dexcom_g7_staging_promote_follow_up_failed
            } else {
                DexcomG7Strings.dexcom_g7_staging_promote_follow_up_failed_no_identity
            }
            notifyPromotionProblem(text, followUpFailure)
            return PromotionResult.OkFollowUpFailed(productionIdentityPresent = identityPresent)
        }
        return PromotionResult.Ok
    }

    /** Error log plus the alert. Does not roll the exchange back. */
    private fun notifyPromotionProblem(text: TextRef, error: Throwable) {
        aapsLogger.error(LTag.BGSOURCE, "DEXCOM_G7_PROMOTE: a step after the switch failed: ${error.message}", error)
        if (!stopped) sensorAlertsLock.withLock { alertRaiser.switchNotComplete(text, nowMs()) }
    }

    /**
     * A refused promotion used to be visible only as a toast, so a support package could not say why
     * the user's "Promote" did nothing. Every refusal now leaves one line, with the state it saw.
     */
    private fun rejectPromotion(reason: PromotionRejectReason, allowEarly: Boolean): PromotionResult {
        val startMs = stagingStore.loadSessionStart()
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_G7_PROMOTE: refused reason=$reason early=$allowEarly present=$stagingPresent " +
                "state=${_stagingState.value} egvCount=$stagingValidEgvCount " +
                "soakMs=${if (startMs > 0L) nowMs() - startMs else -1L} " +
                "lastValueAgeMs=${stagingLastValueAtMs?.let { nowMs() - it } ?: -1L}",
        )
        return PromotionResult.Rejected(reason)
    }

    private fun handleStagingWarmup(state: G7WarmupState) {
        // A slot that is no longer there must not write its progress back into a file that was just
        // wiped — a promotion detaches this watcher from the promoted instance (see
        // promoteStagingToProduction), so from that moment this is only ever called for a genuinely
        // new pre-soak.
        if (!stagingPresent) return
        stagingLastWarmup = state
        // Only these two phases come from the sensor itself. The others are steps of the phone.
        if (state.phase == G7WarmupState.Phase.WARMING || state.phase == G7WarmupState.Phase.READY) {
            stagingAnswered = true
        }
        state.sensorStartEpochMs?.let { adoptStagingReportedStart(it) }
        // Leaving warm-up is a latched EVENT, never re-derived from the live phase — see
        // [DexcomG7Staging.applyWarmupPhase] for why.
        val decision = DexcomG7Staging.applyWarmupPhase(
            warmupDoneBefore = stagingWarmupDone,
            readyPhase = state.phase == G7WarmupState.Phase.READY,
        )
        if (decision.warmupDone) markStagingWarmupDone() else stagingWarming = decision.warming
        refreshStagingState()
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_G7_STAGING: warmup phase=${state.phase} warmupDone=$stagingWarmupDone " +
                "msg=${state.message} sensorState=${state.sensorStateCode}",
        )
    }

    /**
     * When the warm-up of the pre-soak sensor ends, or null: no pre-soak sensor, warm-up over, or the
     * sensor has not said yet. Read from the pre-soak driver, which keeps it between two connections.
     */
    fun stagingWarmupEndsAtMs(): Long? =
        if (stagingPresent && !stagingWarmupDone) stagingDriver.warmupState().endsAtEpochMs else null

    /**
     * True while the phone still tries to reach the pre-soak sensor: the sensor has not answered yet
     * and its driver has not given up. The warm-up is not known before the first answer.
     */
    fun stagingConnecting(): Boolean =
        stagingPresent && !stagingAnswered &&
            stagingDriver.warmupState().phase != G7WarmupState.Phase.FAILED

    /**
     * The last line of the pre-soak driver, or null: no pre-soak sensor, or it has said nothing yet.
     * The Pre-soak tab reads the state of the sensor from it, as the Status tab does for the
     * sensor in use.
     */
    fun stagingSensor(): G7WarmupState? = stagingLastWarmup.takeIf { stagingPresent }

    /** Latch (and persist) "this staging sensor has left warm-up" — see [handleStagingWarmup]. */
    private fun markStagingWarmupDone() {
        if (stagingWarmupDone) return
        stagingWarmupDone = true
        stagingWarming = false
        stagingStore.saveSlotWarmupDone(true)
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_G7_STAGING: warm-up done — slot is settling")
    }

    private fun handleStagingGlucose(sample: G7GlucoseSample) {
        // A slot that is no longer there must not buffer a reading into state that was just reset —
        // a promotion detaches this watcher from the promoted instance (see
        // promoteStagingToProduction), so from that moment this is only ever called for a genuinely
        // new pre-soak.
        if (!stagingPresent) return
        stagingAnswered = true
        val decision = DexcomG7Staging.acceptCollectedReading(stagingNewestCountedMs, sample.timestampMs)
        if (!decision.accepted) {
            aapsLogger.debug(
                LTag.BGSOURCE,
                "DEXCOM_G7_STAGING: duplicate ${sample.mgdl.toInt()} @${sample.timestampMs} ignored " +
                    "(count=$stagingValidEgvCount stays, not published)",
            )
            return
        }
        // Collect-only: kept in the local buffer, NEVER passed to insertCgmSourceData.
        stagingBufferLock.withLock {
            stagingBuffer.addLast(sample.timestampMs to sample.mgdl)
            while (stagingBuffer.size > STAGING_BUFFER_CAP) stagingBuffer.removeFirst()
        }
        // A collected reading is proof warm-up is over, even if no READY phase was ever emitted.
        markStagingWarmupDone()
        stagingNewestCountedMs = decision.newestCountedMs
        stagingValidEgvCount++
        stagingLastValueMgdl = sample.mgdl
        stagingLastValueAtMs = sample.timestampMs
        // Survive a restart with the promotion gate intact (the count is the gate).
        stagingStore.saveSlotProgress(
            present = true,
            validEgvCount = stagingValidEgvCount,
            newestEgvMs = stagingNewestCountedMs,
        )
        refreshStagingLifecycle()
        refreshStagingState()
        refreshStagingEvidence()
        aapsLogger.debug(
            LTag.BGSOURCE,
            "DEXCOM_G7_STAGING: buffered ${sample.mgdl.toInt()} count=$stagingValidEgvCount (not published)",
        )
        maybeAutoPromote()
    }

    /**
     * Switches the pre-soak sensor to production by itself when [DexcomG7BooleanKey.AutoPromote]
     * is on and [StagingAutoPromotion] agrees.
     *
     * Called on every staging reading, so it needs no timer and survives a restart. The switch runs
     * on [ioScope], never on the BLE thread that delivered the reading, and goes through the same
     * [promoteLocked] as the button, with all of its checks. Before the 12 hour settling time it uses
     * the button's "not settled" path.
     *
     * Also called by [refreshAlerts] while the sensor in use has failed or ended. Then it does not wait
     * for the set hours or for good readings: the sensor in use gives the loop nothing any more. Its
     * "Sensor failed" or "Sensor ended" alarm waits for this try ([autoSwitchFirst]), and comes when the
     * switch does not happen.
     */
    private fun maybeAutoPromote() {
        // Named `askedAtMs`, not `nowMs`, so it cannot be mistaken for the `nowMs()` clock helper
        // that the rest of this file calls. One reading of the clock for the whole decision.
        val askedAtMs = nowMs()
        if (!stagingPresent) return
        if (askedAtMs - lastAutoPromoteTryMs < StagingAutoPromotion.RETRY_INTERVAL_MS) return
        if (!preferences.get(DexcomG7BooleanKey.AutoPromote)) return
        val delayHours = preferences.get(DexcomG7IntKey.AutoPromoteHours)
        val startMs = stagingStore.loadSessionStart()
        val sensorInUseOut = productionOut
        val decision = StagingAutoPromotion.decide(
            enabled = true,
            delayHours = delayHours,
            startMs = startMs,
            readings = stagingBufferLock.withLock { stagingBuffer.toList() },
            minRecentReadings = AUTO_PROMOTE_MIN_RECENT_READINGS,
            nowMs = askedAtMs,
        )
        if (!sensorInUseOut && decision != StagingAutoPromotion.Decision.PROMOTE) return
        // Before the claim: a stopped plugin switches nothing, and must not keep the claim.
        val scope = ioScope() ?: return
        val claimed = autoPromoteLock.withLock {
            if (autoPromoteInFlight) false else { autoPromoteInFlight = true; true }
        }
        if (!claimed) return
        // Set before the try: if it does not switch, the next refresh raises the alarm that waited for it.
        if (sensorInUseOut) lastAutoPromoteTryMs = askedAtMs
        scope.launch {
            var switched = false
            try {
                val allowEarly = sensorInUseOut || askedAtMs - startMs < DexcomG7Staging.STAGING_MIN_SETTLE_MS
                aapsLogger.info(
                    LTag.BGSOURCE,
                    "DEXCOM_G7_PROMOTE: auto switch asked delayHours=$delayHours soakMs=${askedAtMs - startMs} early=$allowEarly " +
                        "sensorInUseOut=$sensorInUseOut",
                )
                // Not cancellable: a stop must not cut the exchange in half. It is a bounded piece
                // of work that schedules nothing new.
                val result = withContext(NonCancellable) {
                    promoteMutex.withLock { promoteLocked(allowEarly, byAuto = true) }
                }
                switched = result !is PromotionResult.Rejected
                if (result is PromotionResult.Rejected) {
                    // Refused: the reason is already in the log, see rejectPromotion. Try again later.
                    lastAutoPromoteTryMs = nowMs()
                } else if (result == PromotionResult.Ok) {
                    // After a follow-up step that failed the swap stays too, but that has an alert of its own.
                    sensorAlertsLock.withLock {
                        if (sensorAlertsRunning) alertRaiser.switchedByItself(delayHours, sensorInUseOut, nowMs())
                    }
                }
            } finally {
                autoPromoteLock.withLock { autoPromoteInFlight = false }
                // The alarm of the sensor in use waited for this switch. Without the switch it comes now.
                if (sensorInUseOut && !switched) refreshAlerts()
            }
        }
    }

    /**
     * The newest reading the phone got from the sensor in use in this app run, or null. Also one that the loop did not
     * get, because another source stored a value less than four minutes before it: the sensor works all the same.
     */
    internal fun lastSensorReading(): GV? = lastProductionReading?.let { DexcomG7Ingest.mapToGv(it) }

    /** What the status screen shows about the sensor in use. Only reads. */
    fun sensorFacts(): DexcomG7SensorFacts = factsOf(sensorStore, lastConnectAtMs = lastSessionUpAtMs.takeIf { it > 0L })

    /** What the Pre-soak tab shows about the pre-soak sensor. Only reads. */
    fun stagingFacts(): DexcomG7SensorFacts = factsOf(stagingStore, lastConnectAtMs = null)

    private fun factsOf(store: G7SensorStore, lastConnectAtMs: Long?): DexcomG7SensorFacts {
        val stored = runCatching { store.load() }.getOrNull()
        return DexcomG7SensorFacts(
            deviceName = stored?.lastDeviceName,
            serial = stored?.identity?.serial,
            pairingCode = stored?.identity?.pin,
            startedAtMs = runCatching { store.loadSessionStart() }.getOrDefault(0L).takeIf { it > 0L },
            sessionLengthMs = sensorSessionLengthMs(store),
            lastConnectAtMs = lastConnectAtMs,
        )
    }

    /** Session length the sensor of [store] reported (0x52, grace included), or null while unknown. */
    private fun sensorSessionLengthMs(store: G7SensorStore): Long? =
        runCatching { store.loadSensorInfo()?.sessionLengthMs }.getOrNull()

    private fun refreshProductionLifecycle() {
        val startMs = sensorStore.loadSessionStart()
        _lifecycle.value =
            DexcomG7Staging.computeLifecycle(startMs, nowMs(), sensorSessionLengthMs(sensorStore))
        // The sensor age limits follow it on every phone. Written only when it changes: it syncs out.
        val lifetimeHours = sensorLifetimeHours
        if (lifetimeHours > 0 && preferences.get(IntNonKey.SensorLifetimeHours) != lifetimeHours) preferences.put(IntNonKey.SensorLifetimeHours, lifetimeHours)
        if (startMs > 0L) ioScope()?.launch { reportedStartGate.withLock { healMissingSensorChange() } }
    }

    /**
     * Put back the `SENSOR_CHANGE` of the running sensor when the database has none.
     *
     * The driver knows when its sensor started; the overview, the status line and the calibration
     * plugin all read a therapy event instead. When that event is missing, every one of them falls
     * back to the previous sensor.
     *
     * Healed once per session start: if the user deliberately deletes the event again, it is not
     * resurrected on the next reading.
     *
     * A fix-up, not a choice, so there is no setting for it. An occupied timestamp is stepped by
     * [DexcomG7SensorStartCorrection.freeTimestamp].
     *
     * Call it under [reportedStartGate], and the start is read here: while it waited for the gate, the sensor can have
     * reported its own start, and the event for it was written then.
     */
    private suspend fun healMissingSensorChange() {
        val startMs = sensorStore.loadSessionStart()
        if (startMs <= 0L || healedSensorChangeStartMs == startMs) return
        val last = persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SENSOR_CHANGE)?.timestamp
        // A valid event at or after this session's start means the age is already right.
        if (last != null && last >= startMs - SENSOR_CHANGE_MATCH_TOLERANCE_MS) {
            healedSensorChangeStartMs = startMs
            return
        }
        healedSensorChangeStartMs = startMs
        val taken = persistenceLayer.getTherapyEventDataIncludingInvalidFromTime(
            startMs - SENSOR_CHANGE_MATCH_TOLERANCE_MS,
            true,
        )
            .filter { it.type == TE.Type.SENSOR_CHANGE }
            .map { it.timestamp }
            .toSet()
        val stampMs = DexcomG7SensorStartCorrection.freeTimestamp(startMs, taken)
        val written = writeSensorChange(stampMs)
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_G7_SESSION: sensor age had no therapy event — rewritten at $stampMs " +
                "(driver start $startMs, previous last=$last, written=$written)",
        )
        if (written) rxBus.send(EventRefreshOverview(from = "DexcomG7 sensor age repair"))
    }

    private fun refreshStagingLifecycle() {
        _stagingLifecycle.value =
            if (stagingPresent) DexcomG7Staging.computeLifecycle(stagingStore.loadSessionStart(), nowMs(), sensorSessionLengthMs(stagingStore))
            else null
    }

    /**
     * Publish what the collect-only slot has actually gathered. Without it the user is asked to wait
     * ~12 h on a sensor that shows no reading anywhere, so a dead staging sensor is indistinguishable
     * from a healthy one.
     */
    private fun refreshStagingEvidence() {
        _stagingEvidence.value =
            if (!stagingPresent) null
            else CgmStagingEvidence(
                validCount = stagingValidEgvCount,
                lastValueMgdl = stagingLastValueMgdl,
                lastValueAtEpochMs = stagingLastValueAtMs,
            )
    }

    private fun refreshStagingState() {
        val sessionStartMs = stagingStore.loadSessionStart()
        val now = nowMs()
        _stagingState.value = DexcomG7Staging.computeStagingState(
            present = stagingPresent,
            warming = stagingWarming,
            sessionStartMs = sessionStartMs,
            validEgvCount = stagingValidEgvCount,
            nowMs = now,
        )
        _stagingSettleRemainingMs.value = DexcomG7Staging.settleRemainingMs(
            present = stagingPresent,
            sessionStartMs = sessionStartMs,
            nowMs = now,
        )
    }

    /**
     * Wall clock, in milliseconds since the epoch.
     *
     * One place, so every soak, promotion and lifecycle sum in this file reads the same clock.
     */
    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    companion object {

        private const val HOUR_MS = 60L * 60L * 1000L

        /** How often [feed] is checked while the plugin runs, and the alerts with it. */
        private const val FEED_CHECK_MS = 60_000L

        /**
         * How far before the driver's own session start a therapy event may sit and still count as
         * this sensor's. Covers a manual entry made a few minutes before the sensor was paired.
         * A date correction may shift the stamp by a few seconds, see
         * [DexcomG7SensorStartCorrection.freeTimestamp].
         */
        private const val SENSOR_CHANGE_MATCH_TOLERANCE_MS = 15L * 60L * 1000L

        /** How far back to seed the ingest dedup from the DB on start — wide enough to cover any
         *  plausible on-reconnect backfill, capped downstream by [DexcomG7Ingest] RECENT_CAP. */
        private const val INGEST_SEED_WINDOW_MS = 6L * 60L * 60L * 1000L

        /** Automatic switch: readings needed in the last 30 min (6 expected at a 5 min cadence). */
        private const val AUTO_PROMOTE_MIN_RECENT_READINGS = 4

        /** Staging QA buffer cap (~24 h at 5-min cadence). */
        private const val STAGING_BUFFER_CAP = 288

        /** How long the session may stay down before the plugin asks for a connection again. */
        private const val RECONNECT_WATCHDOG_MS = 5L * 60L * 1000L

        /** How often the state of the pre-soak is recomputed from the clock while a sensor is soaking. */
        private const val STAGING_CLOCK_MS = 60L * 1000L
    }
}
