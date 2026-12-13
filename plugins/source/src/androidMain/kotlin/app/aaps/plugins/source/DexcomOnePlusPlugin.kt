package app.aaps.plugins.source

import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TE
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.interfaces.source.CgmAttention
import app.aaps.core.interfaces.source.CgmDriver
import app.aaps.core.interfaces.source.CgmSensorLifecycle
import app.aaps.core.interfaces.source.CgmSensorStatusProvider
import app.aaps.core.interfaces.source.CgmStagingEvidence
import app.aaps.core.interfaces.source.CgmWarmupProvider
import app.aaps.core.interfaces.source.CgmWarmupStatus
import app.aaps.core.interfaces.source.PromotionRejectReason
import app.aaps.core.interfaces.source.PromotionResult
import app.aaps.core.interfaces.source.StagingState
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.icons.IcPluginDexcomG7
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.plugins.dexcomoneplus.OnePlusCgmDriver
import app.aaps.plugins.dexcomoneplus.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomoneplus.OnePlusGlucoseSample
import app.aaps.plugins.dexcomoneplus.OnePlusGlucoseWatcher
import app.aaps.plugins.dexcomoneplus.OnePlusWarmupState
import app.aaps.plugins.dexcomoneplus.identity.OnePlusSensorStore
import app.aaps.plugins.dexcomoneplus.parse.OnePlusCalibrateTx
import app.aaps.plugins.dexcomoneplus.parse.OnePlusCalibrationState
import app.aaps.plugins.dexcomoneplus.session.OnePlusBondRepairState
import app.aaps.plugins.dexcomoneplus.session.OnePlusCalibrationGate
import app.aaps.plugins.source.compose.DexcomOnePlusComposeContent
import app.aaps.plugins.source.compose.DexcomOnePlusSensorFacts
import app.aaps.plugins.source.keys.DexcomOnePlusBooleanKey
import app.aaps.plugins.source.keys.DexcomOnePlusIntKey
import app.aaps.plugins.source.keys.DexcomOnePlusLongKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt
import kotlin.time.Clock

/**
 * Native Dexcom ONE+ / G7 BG source: the BLE driver of `:plugins:dexcom_oneplus` runs inside AAPS,
 * no Dexcom app or xDrip is needed.
 *
 * Two sensor slots. The production slot feeds the loop. The staging slot can pre-soak the next
 * sensor while the old one still works; its readings are only collected and shown, never given to
 * the loop, until the user (or the optional automatic switch) promotes it.
 *
 * Everything that needs an Android `Context` (driver registry, setup screens, foreground service,
 * warm-up notification) is asked of [DexcomOnePlusHost], so this class can be tested without one.
 *
 * Registers itself into the plugin list. Scoped with Metro's own [SingleIn].
 */
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(446)
@SingleIn(AppScope::class)
class DexcomOnePlusPlugin @Inject constructor(
    rh: TextResolver,
    aapsLogger: AAPSLogger,
    preferences: Preferences,
    config: Config,
    // Not a `val`: PluginBase already keeps it as a protected property, so a second one here would
    // shadow it. This only carries it to the super constructor.
    notificationManager: NotificationManager,
    private val host: DexcomOnePlusHost,
    private val persistenceLayer: PersistenceLayer,
    private val warmupBasalGuard: DexcomOnePlusWarmupBasalGuard,
    private val activePlugin: ActivePlugin,
    private val rxBus: RxBus,
    private val alertRaiser: DexcomOnePlusAlertRaiser,
) : AbstractBgSourcePlugin(
    pluginDescription = PluginDescription()
        .mainType(PluginType.BGSOURCE)
        // No `showInList` call: the plugin is listed in every build, like the other BG sources.
        // Two tabs: the sensor status (shown first, it leads on to the driver log) and the readings
        // list every BG source shows.
        .composeContent { _ ->
            DexcomOnePlusComposeContent(
                title = rh.gs(SourceStrings.dexcom_oneplus_native),
            )
        }
        .icon(IcPluginDexcomG7)
        .pluginName(SourceStrings.dexcom_oneplus_native)
        .preferencesVisibleInSimpleMode(false)
        .description(SourceStrings.description_source_dexcom_oneplus_native),
    ownPreferences = DexcomOnePlusBooleanKey.entries + DexcomOnePlusIntKey.entries + DexcomOnePlusLongKey.entries,
    aapsLogger,
    rh,
    preferences,
    config,
    notificationManager,
), CgmDriver, OnePlusGlucoseWatcher, CgmSensorStatusProvider {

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
            aapsLogger.debug(LTag.BGSOURCE, "DEXCOM_ONEPLUS_SESSION: plugin is stopped, no new work started")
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
     * only way back was to open the Start screen and connect by hand.
     */
    private var reconnectWatchdog: Job? = null

    /** The same net for the pre-soak slot. The production watchdog never asks for that sensor. */
    private var stagingReconnectWatchdog: Job? = null

    /** Guards [stagingReconnectWatchdog]. The session thread and the UI both arm and cancel it. */
    private val stagingWatchdogLock = AapsLock()

    /**
     * Recomputes the pre-soak card as time passes. The state used to be written only when a reading
     * arrived, so a sensor that went quiet before the twelve hours were up stayed on "Settling"
     * with no promote button after the soak had in fact ended.
     */
    private var stagingClock: Job? = null

    private val driver: OnePlusCgmDriver
        get() = host.productionDriver()

    /** Dedicated STAGING (pre-soak) driver instance — its own BLE session and its own store. */
    private val stagingDriver: OnePlusCgmDriver
        get() = host.stagingDriver()

    @Volatile
    private var warmupPhase: OnePlusWarmupState.Phase = OnePlusWarmupState.Phase.IDLE

    /** What the driver said, for the alerts of the sensor. Guarded by [sensorAlertsLock], as [alertRaiser]. */
    private val sensorAlerts = DexcomOnePlusSensorAlerts()
    private val sensorAlertsLock = AapsLock()

    /** The plugin runs (between [onStart] and [onStop]); a stopped plugin raises no alert. Set under [sensorAlertsLock]. */
    @Volatile
    private var sensorAlertsRunning = false

    /** Session start of the sensor [sensorAlerts] is about, to see a new sensor. */
    @Volatile
    private var sensorAlertsSessionStart = 0L

    /** The newest reading of the production sensor, for the calibration checks. */
    @Volatile
    private var lastProductionReading: OnePlusGlucoseSample? = null

    private val _warmup = MutableStateFlow(OnePlusWarmupState(phase = OnePlusWarmupState.Phase.IDLE))

    /** Live warm-up / session status of the native driver — feeds the ongoing notification and the warm-up ring. */
    val warmup: StateFlow<OnePlusWarmupState> = _warmup.asStateFlow()

    /**
     * Generic [CgmWarmupProvider] view derived from the single source of truth [_warmup].
     * null while nothing is warming up / (re)connecting (READY / IDLE / FAILED).
     */
    private val _warmupStatus = MutableStateFlow(DexcomOnePlusWarmupMapper.toCgmWarmupStatus(_warmup.value))
    override val warmupStatus: StateFlow<CgmWarmupStatus?> = _warmupStatus.asStateFlow()

    /** Posts the user-visible alert. Tests replace it; production posts a status-bar notification. */
    internal var promotionAlerter: (String) -> Unit = { message -> host.alert(message) }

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
    val watchHandover: DexcomOnePlusWatchHandover by lazy {
        DexcomOnePlusWatchHandover(
            preferences = preferences,
            rxBus = rxBus,
            aapsLogger = aapsLogger,
            transport = host.watchTransport(rxBus),
            productionSession = { sensorStore.load() },
            productionRefusals = { sensorStore.loadAuthRefusals() },
            pairingCerts = { host.pairingCertsStore().load() },
            wearPluginEnabled = ::wearPluginEnabled,
            onWatchReadings = ::onWatchReadings,
        )
    }

    /** Runs [DexcomOnePlusWarmupBasalGuard] on every warm-up / connection change. Started in onStart, cancelled in onStop. */
    private var warmupGuardJob: Job? = null

    private val _feed = MutableStateFlow(DexcomOnePlusFeedState(DexcomOnePlusFeed.NONE))

    /** Where the loop's glucose comes from now, for the Status screen. See [DexcomOnePlusFeed]. */
    internal val feed: StateFlow<DexcomOnePlusFeedState> = _feed.asStateFlow()

    /** Checks [feed] every minute, so the watch-only alert comes on time and goes when nothing arrives. */
    private var feedJob: Job? = null

    /**
     * Updates [feed] and the watch-only notice: silent, shown again at screen on at most every
     * [DexcomOnePlusFeed.WATCH_ONLY_REMIND_MS], gone when the phone hears the sensor again or when the
     * watch stops too (then the missed-readings alarm of AAPS takes over).
     */
    private fun refreshFeed() {
        val now = nowMs()
        val state = sensorAlertsLock.withLock { sensorAlerts.feed(now) }
        val previous = _feed.value
        _feed.value = state
        if (state.feed != previous.feed) aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_FEED: ${previous.feed} -> ${state.feed} since=${state.watchOnlySinceMs}")
        val since = state.watchOnlySinceMs.takeIf { state.feed == DexcomOnePlusFeed.WATCH_ONLY }
        host.showWatchOnly(since)
        refreshAlerts()
    }

    private val _attention = MutableStateFlow<CgmAttention?>(null)

    /** Only a missing sensor: everything else the driver does by itself, or an alert says it. */
    override val attention: StateFlow<CgmAttention?> = _attention.asStateFlow()

    /**
     * Raises and ends the alerts of the sensor, see [DexcomOnePlusAlertRaiser]. It only reads what the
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
                expiresAtMs = DexcomOnePlusStaging.expiresAtMs(sessionStart, sensorSessionLengthMs(sensorStore)),
                nowMs = now,
                expiringLeadMs = DexcomOnePlusAlertRaiser.ENDING_SOON_LEAD_MS,
            )
            alertRaiser.update(
                state = state,
                sensorAnswered = sensorAlerts.sensorAnswered || !sensorStored,
                preSoakReadyAtMs = sensorAlerts.secondSensorReadyAtMs,
                preSoakStartedAtMs = if (stagingPresent) stagingStore.loadSessionStart() else 0L,
                nowMs = now,
            )
        }
    }

    /** True while the [DexcomOnePlusWarmupBasalGuard] collector runs. For tests. */
    internal fun isWarmupGuardRunning(): Boolean = warmupGuardJob?.isActive == true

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
     * Time left before the staging sensor has soaked [DexcomOnePlusStaging.STAGING_MIN_SETTLE_MS].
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
    @Volatile private var stagingLastWarmup: OnePlusWarmupState? = null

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

    /** Time of the last automatic try that was refused, see [StagingAutoPromotion.RETRY_INTERVAL_MS]. */
    @Volatile
    private var lastAutoPromoteTryMs = 0L

    /** Watches the STAGING driver; routes glucose to a local buffer (never the loop) until promoted. */
    private val stagingWatcher = object : OnePlusGlucoseWatcher {
        override fun onWarmup(state: OnePlusWarmupState) = handleStagingWarmup(state)
        override fun onGlucose(sample: OnePlusGlucoseSample) = handleStagingGlucose(sample)
        override fun onSession(up: Boolean, reason: String?) {
            aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_STAGING: session up=$up reason=$reason")
            if (DexcomOnePlusStaging.slotShouldBeAskedAgain(up, reason)) armStagingReconnectWatchdog()
            else cancelStagingReconnectWatchdog()
        }

        override fun onError(message: String, fatal: Boolean) {
            aapsLogger.error(LTag.BGSOURCE, "DEXCOM_ONEPLUS_STAGING: error fatal=$fatal $message")
        }
    }

    /**
     * A fingerstick goes to the sensor while [DexcomOnePlusBooleanKey.SendCalibrationToSensor] is on,
     * which is the default. AAPS's calibration plugin is then turned off: it must not fit a line on
     * readings the sensor has already corrected. With the switch off that plugin may correct them.
     */
    override val calibrationMode: CalibrationMode
        get() = if (preferences.get(DexcomOnePlusBooleanKey.SendCalibrationToSensor)) CalibrationMode.SOURCE else CalibrationMode.AAPS

    override val calibrationRangeMgdl: ClosedFloatingPointRange<Double> =
        OnePlusCalibrateTx.MIN_GLUCOSE_MGDL.toDouble()..OnePlusCalibrateTx.MAX_GLUCOSE_MGDL.toDouble()

    override suspend fun calibrationRefusal(): String? =
        refusalText(OnePlusCalibrationGate.checkSensor(nowMs(), warmupPhase, lastProductionReading))

    /** A calibration the sensor took stays in it for the rest of its life, so the confirmation says so. */
    override fun calibrationNote(): String = resources.gs(SourceStrings.dexcom_oneplus_calibration_note)

    /**
     * Gives the value to the driver, which sends it the next time the sensor is heard. What the sensor
     * answers is on the status screen. Only to the sensor in use: a pre-soak sensor does not feed the
     * loop, and a calibration it accepted would stay in it for the whole of its own life.
     */
    override suspend fun calibrate(bgMgdl: Double): String? {
        // The sensor cannot forget a value, so the switch is checked here too
        if (calibrationMode != CalibrationMode.SOURCE) return resources.gs(SourceStrings.dexcom_oneplus_calibration_not_sent)
        val now = nowMs()
        // Rounded, not cut: 2.2 mmol/L is 39.6 mg/dL and must not become 39
        val value = bgMgdl.roundToInt()
        // Checked again: time has passed since the user saw the confirmation
        refusalText(OnePlusCalibrationGate.check(value, now, now, warmupPhase, lastProductionReading))?.let { return it }
        if (!driver.offerCalibration(value, now)) return resources.gs(SourceStrings.dexcom_oneplus_calibration_not_sent)
        // A BG check, as every source that takes calibrations stores one: it shows on the graph and in the treatments
        persistenceLayer.insertCgmSourceData(
            Sources.DexcomOnePlus, emptyList(), listOf(PersistenceLayer.Calibration(now, value.toDouble(), GlucoseUnit.MGDL)), null
        )
        return null
    }

    private fun refusalText(refusal: OnePlusCalibrationGate.Refusal?): String? {
        if (refusal == null) return null
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_CALIBRATION: refused $refusal")
        return resources.gs(DexcomOnePlusCalibrationText.refusal(refusal))
    }

    /** The whole session in hours, grace period included, or 0 while the sensor has not said it. */
    override val sensorLifetimeHours: Int
        get() = ((sensorSessionLengthMs(sensorStore) ?: 0L) / HOUR_MS).toInt()

    /** The Wear plugin is on. Without it nothing reaches a watch, so direct-to-watch is not offered. */
    private fun wearPluginEnabled(): Boolean =
        activePlugin.getSpecificPluginsList(PluginType.SYNC)
            .any { it.pluginDescription.pluginName == CoreUiStrings.wear && it.isEnabled() }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "dexcom_oneplus_settings",
        title = SourceStrings.dexcom_oneplus_native,
        summary = SourceStrings.dexcom_oneplus_plugin_summary,
        // Settings only. Start, warm-up and status are buttons of the plugin's Status tab.
        items = listOf(
            DexcomOnePlusBooleanKey.SendCalibrationToSensor,
            DexcomOnePlusBooleanKey.AutoPromote,
            DexcomOnePlusIntKey.AutoPromoteHours,
            // No sensor change settings: the driver knows the real start, so there is nothing to
            // choose. The plugin always writes the SENSOR_CHANGE the overview sensor age reads (see
            // logSensorChange).
        ) + listOfNotNull(
            // Only where a watch link exists and the Wear plugin is on.
            DexcomOnePlusBooleanKey.WatchDirect.takeIf { watchHandover.isOffered },
            DexcomOnePlusBooleanKey.WatchReadingsToLoop.takeIf { watchHandover.isOffered },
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
        // from the sensor store + recent already-stored ONE+ timestamps from the DB.
        val recentTs = try {
            persistenceLayer.getBgReadingsDataFromTime(nowMs() - INGEST_SEED_WINDOW_MS, ascending = true)
                .filter { it.sourceSensor == SourceSensor.DEXCOM_ONEPLUS_NATIVE }
                .map { it.timestamp }
        } catch (t: Throwable) {
            aapsLogger.error(LTag.BGSOURCE, "DEXCOM_ONEPLUS_BG: ingest seed query failed: ${t.message}", t)
            emptyList()
        }
        DexcomOnePlusIngest.seed(sensorStore.loadLastIngestSequence(), recentTs)
        refreshProductionLifecycle()
        // Before either slot resumes: an install that hit the cross-slot collision was left with the
        // same MAC in both stores, and the two resumes below would recreate it on every start.
        reconcileSlotsOnSameSensor()
        val autoResumeQueued = driver.resumeStoredSession()
        val stagingResumeQueued = resumeStagingSessionIfStored()
        warmupPhase = driver.warmupState().phase
        // The privilege the OEM profiles have been asking for since they were written. Only when a
        // sensor is actually stored: no session wanted, no service, no notification.
        refreshSessionService()
        // Reconcile a warm-up notification that survived a process restart with the driver's current
        // state — cancels it when warm-up is already READY/IDLE (otherwise nothing clears the stale
        // status-bar notification until the next onWarmup event, which may never arrive after restart).
        host.showWarmup(driver.warmupState())
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_ONEPLUS_SESSION: plugin start " +
                "autoResumeQueued=$autoResumeQueued " +
                "stagingResumeQueued=$stagingResumeQueued",
        )
        startWarmupBasalGuard()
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

    /**
     * While the sensor warms up or the link is (re)connecting, no glucose arrives and the APS does
     * not run, so a high temp basal could keep running blind. On every change of that state the
     * guard checks its conditions and may cancel a temp basal above profile, see
     * [DexcomOnePlusWarmupBasalGuard]. It works in the background, with no screen open, and does
     * nothing once a reading ends the warm-up (the state becomes null).
     *
     * A change is a change of the generic status or of the driver's status text, so a long
     * reconnect that keeps reporting new attempts is checked again each time, also after the last
     * glucose has become older than 7 minutes.
     */
    private fun startWarmupBasalGuard() {
        warmupGuardJob?.cancel()
        warmupGuardJob = ioScope()?.launch {
            warmup
                .map { state -> DexcomOnePlusWarmupMapper.toCgmWarmupStatus(state)?.let { status -> status to state.message } }
                .distinctUntilChanged()
                .collect { active ->
                    val scope = ioScope()
                    if (active != null && scope != null) {
                        try {
                            warmupBasalGuard.ensureProfileBasalDuringWarmup(this@DexcomOnePlusPlugin, scope)
                        } catch (t: Throwable) {
                            aapsLogger.error(LTag.BGSOURCE, "ONEPLUS_WARMUP_BASAL guard error: ${t.message}", t)
                        }
                    }
                }
        }
    }

    override suspend fun onStop() {
        sensorAlertsLock.withLock {
            sensorAlertsRunning = false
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
        stopStep("warm-up guard cancel") { warmupGuardJob?.cancel() }
        warmupGuardJob = null
        stopStep("feed check cancel") { feedJob?.cancel() }
        feedJob = null
        stopStep("watch-only notice") { host.showWatchOnly(null) }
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
        stopStep("warm-up notification cancel") { host.cancelWarmupNotification() }
        stopStep("bond repair notice cancel") {
            _bondRepair.value = OnePlusBondRepairState.NONE
            host.showBondRepair(OnePlusBondRepairState.NONE)
        }
        stopStep("session service stop") { host.setSessionServiceWanted(false) }
        // Last, after the drivers are stopped. [stopped] already keeps late callbacks from making
        // a new scope.
        cancelWork()
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_SESSION: plugin stop")
        super.onStop()
    }

    /** One step of [onStop]. A throw is logged and does not stop the next steps. */
    private inline fun stopStep(name: String, step: () -> Unit) {
        try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            aapsLogger.error(LTag.BGSOURCE, "DEXCOM_ONEPLUS_SESSION: plugin stop, $name failed: ${t.message}", t)
        }
    }

    /**
     * Make sure this plugin watches the production driver and that the driver has its platform.
     * Safe to call from the Start screen before connect.
     */
    fun syncDriverFromPrefs() {
        host.attachPlatform(host.attachProductionDriver(watcher = this))
    }

    override fun onWarmup(state: OnePlusWarmupState) {
        warmupPhase = state.phase
        _warmup.value = state
        sensorAlertsLock.withLock { sensorAlerts.onWarmup(state, nowMs()) }
        // Set here, together with _warmup, instead of a collector: no coroutine runs while the
        // plugin is off, and the value can never lag behind _warmup.
        _warmupStatus.value = DexcomOnePlusWarmupMapper.toCgmWarmupStatus(state)
        host.showWarmup(state)
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_ONEPLUS_WARMUP: phase=${state.phase} remainingMs=${state.remainingMs} msg=${state.message}",
        )
        state.sensorStartEpochMs?.let {
            sensorReportsStart = true
            adoptSensorReportedStart(it)
        }
        refreshAlerts()
    }

    /** One sensor start check at a time: a reading arrives every 5 minutes, two must not both write. */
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
                val now = nowMs()
                val decision = DexcomOnePlusSensorReportedStart.decide(
                    settled = sensorStore.isSessionStartSettled(),
                    currentStartMs = currentStartMs,
                    reportedStartMs = reportedStartMs,
                    nowMs = now,
                    maxAgeMs = DexcomOnePlusStaging.sessionLengthMs(sensorSessionLengthMs(sensorStore)),
                )
                when (decision) {
                    // A start that cannot be right: the start from the app is the best one known.
                    DexcomOnePlusSensorReportedStart.Decision.IGNORE -> writeWaitingSensorChange(currentStartMs)

                    // A sensor just started in the app has no event yet, so nothing is moved for a few
                    // minutes of difference: it takes the start of the sensor like any other. The
                    // sensor counts from the moment it was applied, which is before the tap.
                    DexcomOnePlusSensorReportedStart.Decision.SAME   ->
                        if (sensorChangeWaitsForStartMs != 0L) {
                            sensorChangeWaitsForStartMs = 0L
                            moveToReportedStart(currentStartMs, reportedStartMs)
                        } else {
                            sensorStore.markSessionStartSettled()
                        }

                    DexcomOnePlusSensorReportedStart.Decision.MOVE   -> {
                        // Written by the move, at the start of the sensor.
                        sensorChangeWaitsForStartMs = 0L
                        moveToReportedStart(currentStartMs, reportedStartMs)
                    }
                }
            }
        }
    }

    /**
     * Write the `SENSOR_CHANGE` that [onSensorSessionStarted] left waiting, at [startMs]. Does nothing
     * when none waits. Call it under [reportedStartGate].
     */
    private suspend fun writeWaitingSensorChange(startMs: Long) {
        if (sensorChangeWaitsForStartMs == 0L) return
        sensorChangeWaitsForStartMs = 0L
        if (startMs <= 0L) return
        if (writeSensorChangeIfNoneNear(startMs)) rxBus.send(EventRefreshOverview(from = "DexcomOnePlus sensor start"))
    }

    /** Internal for the tests only: they check which sensor change it removes. */
    internal suspend fun moveToReportedStart(currentStartMs: Long, reportedStartMs: Long) {
        // Only the event this plugin wrote for the old start: one logged by hand or synced from
        // Nightscout is never removed.
        val ownAt = preferences.get(DexcomOnePlusLongKey.OwnSensorChangeAt)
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
                source = Sources.DexcomOnePlus,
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
        val stampMs = DexcomOnePlusSensorStartCorrection.freeTimestamp(reportedStartMs, taken)
        sensorStore.overwriteSessionStart(stampMs)
        sensorStore.markSessionStartSettled()
        val written = writeSensorChangeIfNoneNear(stampMs)
        healedSensorChangeStartMs = stampMs
        refreshProductionLifecycle()
        rxBus.send(EventRefreshOverview(from = "DexcomOnePlus sensor start"))
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_ONEPLUS_SESSION: start taken from the sensor from=$currentStartMs to=$stampMs " +
                "removedSensorChanges=${removed.size} written=$written",
        )
    }

    /**
     * Watcher callback thread is not guaranteed (the real driver may call from its BLE executor).
     *
     * ⚠️ ASYNC IMPACT: GV mapping on the callback thread; [PersistenceLayer.insertCgmSourceData]
     * runs on [ioScope] (IO). Do not block the BLE executor from this callback.
     */
    override fun onGlucose(sample: OnePlusGlucoseSample) {
        if (!DexcomOnePlusIngest.mayFeedLoop(sample)) {
            aapsLogger.warn(LTag.BGSOURCE, "DEXCOM_ONEPLUS_BG: refused a ${sample.displaySlot} slot reading, it never feeds the loop")
            return
        }
        if (DexcomOnePlusIngest.isWarmupBlockingIngest(warmupPhase)) {
            aapsLogger.debug(
                LTag.BGSOURCE,
                "DEXCOM_ONEPLUS_BG: ignored during WARMING ${sample.mgdl.toInt()} @${sample.timestampMs}",
            )
            return
        }
        // A real glucose reading means warm-up / (re)connection is over. Force READY so the lingering
        // ongoing notification is cancelled, even if the driver never emits an explicit READY event
        // (the reported "notification stuck forever" case). Idempotent: only fires while a
        // non-terminal warm-up phase is still showing.
        if (warmupPhase != OnePlusWarmupState.Phase.READY && warmupPhase != OnePlusWarmupState.Phase.IDLE) {
            onWarmup(OnePlusWarmupState(phase = OnePlusWarmupState.Phase.READY))
        }
        if (sample.timestampMs > (lastProductionReading?.timestampMs ?: Long.MIN_VALUE)) lastProductionReading = sample
        sensorAlertsLock.withLock { sensorAlerts.onReading(sample.timestampMs) }
        refreshFeed()
        ingestToLoop(sample, sensorStore)
    }

    /**
     * Readings the watch took itself, already checked by [DexcomOnePlusWatchHandover] (setting on, same
     * sensor, value in range, not in the future). They go to the loop the same way as the phone's
     * own, minus the ones the phone already has.
     *
     * The phone's link state, its sensor alarms, its last reading and its sequence floor are left
     * alone: they tell about the phone's own link to the sensor, which is still missing.
     */
    private fun onWatchReadings(samples: List<OnePlusGlucoseSample>) {
        if (DexcomOnePlusIngest.isWarmupBlockingIngest(warmupPhase)) {
            aapsLogger.debug(LTag.BGSOURCE, "DEXCOM_ONEPLUS_BG: ${samples.size} watch readings ignored during WARMING")
            return
        }
        // Also the readings the phone has already: they show the watch still hears the sensor.
        sensorAlertsLock.withLock { samples.forEach { sensorAlerts.onWatchReading(it.timestampMs) } }
        refreshFeed()
        val fresh = samples.filter { DexcomOnePlusIngest.shouldAcceptFromWatch(it) }
        if (fresh.isEmpty()) return
        val glucoseValues = fresh.map { DexcomOnePlusIngest.mapToGv(it) }
        ioScope()?.launch {
            val result = persistenceLayer.insertCgmSourceData(
                Sources.DexcomOnePlus,
                glucoseValues,
                emptyList(),
                sensorInsertionTime = null,
            )
            aapsLogger.info(
                LTag.BGSOURCE,
                "DEXCOM_ONEPLUS_BG: watch readings inserted: ${result.inserted.size}, updated: ${result.updated.size}, " +
                    "newest ts=${fresh.maxOf { it.timestampMs }}",
            )
        }
    }

    /**
     * Dedup + publish a reading to the loop (`insertCgmSourceData`) and persist its ingest high-water
     * mark to [store].
     */
    private fun ingestToLoop(sample: OnePlusGlucoseSample, store: OnePlusSensorStore) {
        if (!DexcomOnePlusIngest.shouldAccept(sample)) {
            aapsLogger.debug(
                LTag.BGSOURCE,
                "DEXCOM_ONEPLUS_BG: dedup drop ${sample.mgdl.toInt()} @${sample.timestampMs} seq=${sample.sequence}",
            )
            return
        }
        val glucoseValues = listOf(DexcomOnePlusIngest.mapToGv(sample))
        ioScope()?.launch {
            val result = persistenceLayer.insertCgmSourceData(
                Sources.DexcomOnePlus,
                glucoseValues,
                emptyList(),
                sensorInsertionTime = null,
            )
            aapsLogger.info(
                LTag.BGSOURCE,
                "DEXCOM_ONEPLUS_BG: insert complete — inserted: ${result.inserted.size}, updated: ${result.updated.size}",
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
     * The user explicitly started [deviceAddress] from the Start screen: anchor the sensor age on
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
        ioScope()?.launch { writeSensorChangeIfNoneNear(startMs) }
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
            aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_SESSION: sensor change kept at ${near.timestamp}, none written for $startMs")
            return false
        }
        return writeSensorChange(startMs)
    }

    /**
     * @return true when a sensor change was really written (the DB refuses a duplicate timestamp).
     *   A written event is remembered as this plugin's own ([DexcomOnePlusLongKey.OwnSensorChangeAt]).
     */
    private suspend fun writeSensorChange(startMs: Long): Boolean {
        val result = persistenceLayer.insertCgmSourceData(
            Sources.DexcomOnePlus,
            emptyList(),
            emptyList(),
            sensorInsertionTime = startMs,
        )
        val inserted = result.sensorInsertionsInserted.isNotEmpty()
        if (inserted) preferences.put(DexcomOnePlusLongKey.OwnSensorChangeAt, startMs)
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_ONEPLUS_SESSION: sensor change logged startMs=$startMs " +
                "inserted=${result.sensorInsertionsInserted.size}",
        )
        return inserted
    }

    override fun onSession(up: Boolean, reason: String?) {
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_SESSION: up=$up reason=$reason")
        if (up) lastSessionUpAtMs = nowMs()
        // A session that ended because someone asked for it must stay ended. Everything else — a
        // lost link, an error, the EGV loop falling out — is a candidate for the watchdog.
        when {
            DexcomOnePlusStaging.slotShouldBeAskedAgain(up, reason) -> armReconnectWatchdog()
            else                                                    -> cancelReconnectWatchdog()
        }
        // A new sensor, or a new key after a re-pairing: the watch must follow. Sends only on a change.
        ioScope()?.launch { watchHandover.refresh(if (up) "session up" else "session down") }
    }

    private val _bondRepair = MutableStateFlow(OnePlusBondRepairState.NONE)

    /** Where a stale Android bond of the production sensor and its repair stand, see `OnePlusBondRepair`. */
    internal val bondRepair: StateFlow<OnePlusBondRepairState> = _bondRepair.asStateFlow()

    override fun onBondRepair(state: OnePlusBondRepairState) {
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_BOND: repair state=$state")
        _bondRepair.value = state
        host.showBondRepair(state)
    }

    /**
     * The user asks to repair a stale bond. The production session removes the bond after its
     * current link. Android then shows a pairing request at the next pairing, which the user must
     * accept.
     *
     * For the user the repair starts with the tap, so the screen and the notice say REPAIRING at
     * once, even if the bond goes only up to one sensor cycle later. If the session does not remove
     * the bond after all, it reports its state again and the button comes back.
     */
    fun requestBondRepair() {
        val driver = host.existingProductionDriver()
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_BOND: repair asked driver=${driver != null} state=${_bondRepair.value}")
        if (driver == null || _bondRepair.value != OnePlusBondRepairState.BROKEN) return
        driver.requestBondRepair()
        onBondRepair(OnePlusBondRepairState.REPAIRING)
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
                    "DEXCOM_ONEPLUS_SESSION: session still down after ${reconnectWatchdogMs / 60_000} min, asking again",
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
     * The production watchdog only calls [DexcomOnePlusHost.productionDriver]. A pre-soak whose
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
                    "DEXCOM_ONEPLUS_STAGING: session still down after ${reconnectWatchdogMs / 60_000} min, asking again",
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
        val repaired = DexcomOnePlusStaging.repairCollectedCount(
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
                "DEXCOM_ONEPLUS_STAGING: reading count repaired from $storedCount to ${repaired.count}",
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
            aapsLogger.error(LTag.BGSOURCE, "DEXCOM_ONEPLUS_SESSION: session service refresh failed, ${t.message}", t)
        }
    }

    override fun onError(message: String, fatal: Boolean) {
        aapsLogger.error(LTag.BGSOURCE, "DEXCOM_ONEPLUS_ERROR: fatal=$fatal $message")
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
        if (!DexcomOnePlusStaging.isSameTransmitter(stagingStore.load()?.lastMac, productionMac)) return
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_ONEPLUS_STAGING: both slots hold the same sensor — clearing the pre-soak slot, " +
                "production keeps it (cross-slot collision recovery)",
        )
        runCatching { stagingDriver.removeWatcher(stagingWatcher) }
        runCatching { stagingDriver.disconnect() }
        runCatching { stagingDriver.shutdown() }
        runCatching { stagingStore.clearAll() }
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
        DexcomOnePlusStaging.isSameTransmitter(stagingStore.load()?.lastMac, deviceAddress)

    /** Whether [deviceAddress] is the sensor currently feeding the loop — see [isStagingSensor]. */
    fun isProductionSensor(deviceAddress: String): Boolean =
        DexcomOnePlusStaging.isSameTransmitter(sensorStore.load()?.lastMac, deviceAddress)

    /**
     * Starts a pre-soak on [deviceAddress].
     *
     * @return false when the request was refused because that sensor already feeds the loop. The
     *   caller must not connect the staging driver in that case. Refusing here rather than only in
     *   the UI keeps the invariant for every future call site.
     */
    fun beginStaging(deviceAddress: String): Boolean {
        if (stopped) {
            aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_STAGING: refused, the plugin is stopped")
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
                "DEXCOM_ONEPLUS_STAGING: refused — this sensor already feeds the loop, a pre-soak on it " +
                    "would run a second KEKS handshake on the same link",
            )
            return false
        }
        host.attachPlatform(stagingDriver)
        stagingDriver.addWatcher(stagingWatcher)
        stagingPresent = true
        // The soak clock starts when the sensor is applied, not at its first reading (~30 min later).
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
            // Same sensor started again (one extra tap on the Start screen is enough). The store keeps
            // its soak clock, so its progress must be kept too: resetting it sent a settled slot back
            // to warm-up and hid the promote button for another ~30 min for nothing.
            stagingWarmupDone = stagingStore.loadSlotWarmupDone()
            restoreStagingProgress()
        }
        stagingWarming = !stagingWarmupDone
        refreshStagingLifecycle()
        refreshStagingState()
        refreshStagingEvidence()
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_STAGING: begin")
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
            // the staging start from the Start screen.
            runCatching { stagingDriver.removeWatcher(stagingWatcher) }
            stagingPresent = false
            stagingLastWarmup = null
            stagingWarming = false
            _stagingLifecycle.value = null
            _stagingState.value = StagingState.ABSENT
            _stagingSettleRemainingMs.value = null
            aapsLogger.warn(
                LTag.BGSOURCE,
                "DEXCOM_ONEPLUS_STAGING: auto-resume skipped — stored staging session incomplete, re-run the sensor start",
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
            "DEXCOM_ONEPLUS_STAGING: auto-resume queued=$queued alreadyRunning=$alreadyRunning " +
                "egvCount=$stagingValidEgvCount warmupDone=$stagingWarmupDone",
        )
        return true
    }

    /**
     * Stop and discard the staging sensor (no effect on production).
     *
     * Safe to call right after a promotion too: [stagingDriver] then resolves a brand new instance
     * (the promoted one was handed to [DexcomOnePlusHost.promoteStagingInstance] and is production
     * now), so there is nothing here to tear down.
     */
    fun cancelStaging() {
        cancelStagingReconnectWatchdog()
        runCatching { stagingDriver.removeWatcher(stagingWatcher) }
        runCatching { stagingDriver.disconnect() }
        runCatching { stagingDriver.shutdown() }
        // Clear the staging store so a re-started staging session gets a FRESH session start. Without
        // this, a stale session_start_ms would let a new sensor reach READY without a real 12 h soak
        // (safety-critical settle-guard bypass).
        runCatching { stagingStore.clearAll() }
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
        // back, otherwise the notification would stay for ever.
        refreshSessionService()
        refreshAlerts()
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_STAGING: cancelled")
    }

    /**
     * SAFETY-CRITICAL: promote the staging
     * sensor to production — the ONLY action that changes the loop's glucose source. Guarded on
     * [StagingState.READY]. On success: stops the old production sensor, resets the ingest dedup floor
     * (new EGV sequence space), migrates the staging identity into the production store (so a restart
     * durably resumes the promoted sensor), and hands the staging driver INSTANCE the production role
     * via [DexcomOnePlusHost.promoteStagingInstance] — its live BLE link keeps feeding the loop
     * with no gap, and every other reader of [DexcomOnePlusHost.productionDriver] (the
     * Status/Warmup screens, the reconnect watchdog) now sees it too.
     */
    override suspend fun promoteStagingToProduction(allowEarly: Boolean): PromotionResult {
        // The screen asks isStopped first and says why. This is the check for every other caller:
        // the pre-soak driver was shut down by onStop, so there is no running pre-soak to switch to.
        if (stopped) {
            aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_PROMOTE: refused, the plugin is stopped")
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
        if (stagingLastWarmup?.let { OnePlusCalibrationState.of(it) }?.failed() == true)
            return rejectPromotion(PromotionRejectReason.STAGING_SENSOR_FAILED, allowEarly)
        if (stagingValidEgvCount < DexcomOnePlusStaging.STAGING_MIN_VALID_EGV)
            return rejectPromotion(PromotionRejectReason.STAGING_NO_VALID_GLUCOSE, allowEarly)
        // Defense-in-depth: re-verify the REAL soak time from the trusted persisted start rather than
        // trusting the cached _stagingState — a stale start (e.g. cancel/restage) must never authorise
        // an under-soaked promotion onto the loop.
        val startMs = stagingStore.loadSessionStart()
        if (startMs <= 0L) return rejectPromotion(PromotionRejectReason.STAGING_NOT_SETTLED, allowEarly)
        if (allowEarly) {
            // The user knowingly gives up the soak (production sensor stopped early). The evidence
            // gates stay: enough valid readings, and one of them recent — never a silent sensor.
            if (!DexcomOnePlusStaging.canPromoteEarly(stagingValidEgvCount, stagingLastValueAtMs, nowMs()))
                return rejectPromotion(PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE, allowEarly)
        } else {
            if (nowMs() - startMs < DexcomOnePlusStaging.STAGING_MIN_SETTLE_MS)
                return rejectPromotion(PromotionRejectReason.STAGING_NOT_SETTLED, allowEarly)
            if (_stagingState.value != StagingState.READY)
                return rejectPromotion(PromotionRejectReason.STAGING_NOT_SETTLED, allowEarly)
        }
        // A silent pre-soak must not replace the sensor that feeds the loop. The card is recomputed
        // from the clock, so READY can be true with no recent reading. Thirty minutes is the gate
        // for every promotion, the button and the automatic switch alike.
        if (!DexcomOnePlusStaging.readingFreshForPromotion(stagingLastValueAtMs, nowMs()))
            return rejectPromotion(PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE, allowEarly)

        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_ONEPLUS_PROMOTE: staging → production (by ${if (byAuto) "auto" else "user"}) early=$allowEarly " +
                "soakMs=${nowMs() - startMs} egvCount=$stagingValidEgvCount",
        )
        // The net must not ask for a link while the two instances are being swapped: it would ask the
        // instance that is about to be retired.
        cancelReconnectWatchdog()
        // Taken before the swap below: after it, `stagingDriver` would build a brand new instance,
        // and `driver` would already be the promoted one.
        val promoted = stagingDriver
        val outgoing = driver
        // 1) Retire the old production sensor — stop its callbacks (no more loop feed from it).
        runCatching { outgoing.removeWatcher(this) }
        runCatching { outgoing.disconnect() }
        // The live link is kept, so there is no gap in the glucose. Adding first and removing second
        // on purpose: a moment where both watchers fire costs one buffered reading (harmless, still
        // gated by [stagingPresent] below), while removing first would lose one.
        promoted.addWatcher(this)
        runCatching { promoted.removeWatcher(stagingWatcher) }
        // 2) New sensor = different EGV sequence space → reset the persistent dedup floor. The
        //    timestamps stay, so its backfill is not stored beside the readings of the old sensor.
        DexcomOnePlusIngest.onSensorChanged()
        // 3) Durability: migrate the staging identity into the production store so a later restart
        //    resumes the promoted sensor on the production driver.
        stagingStore.load()?.let { sensorStore.adopt(it, startMs, runCatching { stagingStore.loadSensorInfo() }.getOrNull()) }
        // 4) Close the pre-soak slot BEFORE its file is wiped: the staging
        // callbacks are guarded on [stagingPresent], so a reading still in flight can no longer
        // write `slot_warmup_done` / `slot_present` back into the file that is about to be cleared.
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
        // 5) Swap the registry: the host's production driver is now the promoted instance
        // everywhere — the Status/Warmup screens and the reconnect watchdog read it directly, and
        // before this swap they kept reading the retired instance for the rest of the session (the
        // "Status stuck at IDLE" and "no reconnect after a dropped link" bugs).
        // It also rebinds the promoted instance onto the production file, so it must happen BEFORE
        // the staging file is cleared: its live link reads that file on every reconnect.
        val retired = host.promoteStagingInstance()
        // A stale bond of the old sensor says nothing about the new one.
        onBondRepair(OnePlusBondRepairState.NONE)
        runCatching { retired?.shutdown() }
        runCatching { if (outgoing !== promoted && outgoing !== retired) outgoing.shutdown() }
        // 6) Only now retire the staging store — nothing points at it any more.
        stagingStore.clearAll()
        // The last reading belongs to the sensor just retired: a calibration must wait for the new one.
        lastProductionReading = null
        // The promoted sensor becomes the loop's sensor: its age must show on the overview from the
        // moment it was applied (its staging start, verified above), not from the promotion.
        // Marked as handled first, so the lifecycle refresh below does not write it a second time.
        healedSensorChangeStartMs = startMs
        logSensorChange(startMs)
        // That back-dated session start would otherwise pull every fingerstick taken during the
        // pre-soak into this sensor's fit — all of them paired against the sensor just retired.
        // A throw here does not roll the exchange above back: the result is OkBoundFailed and the
        // user is told. Same wall clock as the soak math in this file (`Clock.System`).
        val boundFailure: Throwable? = try {
            activePlugin.activeCalibration.ignoreEntriesBefore(nowMs())
            null
        } catch (thrown: Throwable) {
            thrown
        }
        if (boundFailure != null) {
            notifyPromotionProblem(SourceStrings.dexcom_oneplus_staging_promote_bound_failed, boundFailure)
        }
        // The promoted instance is now `default()`. Make sure this plugin watches it.
        runCatching { host.attachProductionDriver(watcher = this) }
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
                    "DEXCOM_ONEPLUS_PROMOTE: production identity unreadable, ${thrown.message}",
                    thrown,
                )
                false
            }
            val text = if (identityPresent) {
                SourceStrings.dexcom_oneplus_staging_promote_follow_up_failed
            } else {
                SourceStrings.dexcom_oneplus_staging_promote_follow_up_failed_no_identity
            }
            notifyPromotionProblem(text, followUpFailure)
            if (boundFailure != null) return PromotionResult.OkBoundFailed
            return PromotionResult.OkFollowUpFailed(productionIdentityPresent = identityPresent)
        }
        if (boundFailure != null) return PromotionResult.OkBoundFailed
        return PromotionResult.Ok
    }

    /** Error log plus the user-visible alert. Does not roll the exchange back. */
    private fun notifyPromotionProblem(text: TextRef, error: Throwable) {
        val message = resources.gs(text)
        aapsLogger.error(LTag.BGSOURCE, message, error)
        promotionAlerter(message)
    }

    /**
     * A refused promotion used to be visible only as a toast, so a support package could not say why
     * the user's "Promote" did nothing. Every refusal now leaves one line, with the state it saw.
     */
    private fun rejectPromotion(reason: PromotionRejectReason, allowEarly: Boolean): PromotionResult {
        val startMs = stagingStore.loadSessionStart()
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_ONEPLUS_PROMOTE: refused reason=$reason early=$allowEarly present=$stagingPresent " +
                "state=${_stagingState.value} egvCount=$stagingValidEgvCount " +
                "soakMs=${if (startMs > 0L) nowMs() - startMs else -1L} " +
                "lastValueAgeMs=${stagingLastValueAtMs?.let { nowMs() - it } ?: -1L}",
        )
        return PromotionResult.Rejected(reason)
    }

    private fun handleStagingWarmup(state: OnePlusWarmupState) {
        // A slot that is no longer there must not write its progress back into a file that was just
        // wiped — a promotion detaches this watcher from the promoted instance (see
        // promoteStagingToProduction), so from that moment this is only ever called for a genuinely
        // new pre-soak.
        if (!stagingPresent) return
        stagingLastWarmup = state
        // Only these two phases come from the sensor itself. The others are steps of the phone.
        if (state.phase == OnePlusWarmupState.Phase.WARMING || state.phase == OnePlusWarmupState.Phase.READY) {
            stagingAnswered = true
        }
        // Leaving warm-up is a latched EVENT, never re-derived from the live phase — see
        // [DexcomOnePlusStaging.applyWarmupPhase] for why.
        val decision = DexcomOnePlusStaging.applyWarmupPhase(
            warmupDoneBefore = stagingWarmupDone,
            readyPhase = state.phase == OnePlusWarmupState.Phase.READY,
        )
        if (decision.warmupDone) markStagingWarmupDone() else stagingWarming = decision.warming
        refreshStagingState()
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_ONEPLUS_STAGING: warmup phase=${state.phase} warmupDone=$stagingWarmupDone " +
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
            stagingDriver.warmupState().phase != OnePlusWarmupState.Phase.FAILED

    /**
     * The last line of the pre-soak driver, or null: no pre-soak sensor, or it has said nothing yet.
     * The pre-soak card reads the state of the sensor from it, as the status screen does for the
     * sensor in use.
     */
    fun stagingSensor(): OnePlusWarmupState? = stagingLastWarmup.takeIf { stagingPresent }

    /** Latch (and persist) "this staging sensor has left warm-up" — see [handleStagingWarmup]. */
    private fun markStagingWarmupDone() {
        if (stagingWarmupDone) return
        stagingWarmupDone = true
        stagingWarming = false
        stagingStore.saveSlotWarmupDone(true)
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_STAGING: warm-up done — slot is settling")
    }

    private fun handleStagingGlucose(sample: OnePlusGlucoseSample) {
        // A slot that is no longer there must not buffer a reading into state that was just reset —
        // a promotion detaches this watcher from the promoted instance (see
        // promoteStagingToProduction), so from that moment this is only ever called for a genuinely
        // new pre-soak.
        if (!stagingPresent) return
        stagingAnswered = true
        val decision = DexcomOnePlusStaging.acceptCollectedReading(stagingNewestCountedMs, sample.timestampMs)
        if (!decision.accepted) {
            aapsLogger.debug(
                LTag.BGSOURCE,
                "DEXCOM_ONEPLUS_STAGING: duplicate ${sample.mgdl.toInt()} @${sample.timestampMs} ignored " +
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
            "DEXCOM_ONEPLUS_STAGING: buffered ${sample.mgdl.toInt()} count=$stagingValidEgvCount (not published)",
        )
        maybeAutoPromote()
    }

    /**
     * Switches the pre-soak sensor to production by itself when [DexcomOnePlusBooleanKey.AutoPromote]
     * is on and [StagingAutoPromotion] agrees.
     *
     * Called on every staging reading, so it needs no timer and survives a restart. The switch runs
     * on [ioScope], never on the BLE thread that delivered the reading, and goes through the same
     * [promoteLocked] as the button, with all of its checks. Before the 12 hour settling time it uses
     * the button's "not settled" path.
     */
    private fun maybeAutoPromote() {
        // Named `askedAtMs`, not `nowMs`, so it cannot be mistaken for the `nowMs()` clock helper
        // that the rest of this file calls. One reading of the clock for the whole decision.
        val askedAtMs = nowMs()
        if (askedAtMs - lastAutoPromoteTryMs < StagingAutoPromotion.RETRY_INTERVAL_MS) return
        if (!preferences.get(DexcomOnePlusBooleanKey.AutoPromote)) return
        val delayHours = preferences.get(DexcomOnePlusIntKey.AutoPromoteHours)
        val startMs = stagingStore.loadSessionStart()
        val decision = StagingAutoPromotion.decide(
            enabled = true,
            delayHours = delayHours,
            startMs = startMs,
            readings = stagingBufferLock.withLock { stagingBuffer.toList() },
            minRecentReadings = AUTO_PROMOTE_MIN_RECENT_READINGS,
            nowMs = askedAtMs,
        )
        if (decision != StagingAutoPromotion.Decision.PROMOTE) return
        // Before the claim: a stopped plugin switches nothing, and must not keep the claim.
        val scope = ioScope() ?: return
        val claimed = autoPromoteLock.withLock {
            if (autoPromoteInFlight) false else { autoPromoteInFlight = true; true }
        }
        if (!claimed) return
        scope.launch {
            try {
                val allowEarly = askedAtMs - startMs < DexcomOnePlusStaging.STAGING_MIN_SETTLE_MS
                aapsLogger.info(
                    LTag.BGSOURCE,
                    "DEXCOM_ONEPLUS_PROMOTE: auto switch asked delayHours=$delayHours soakMs=${askedAtMs - startMs} early=$allowEarly",
                )
                // Not cancellable: a stop must not cut the exchange in half. It is a bounded piece
                // of work that schedules nothing new.
                val result = withContext(NonCancellable) {
                    promoteMutex.withLock { promoteLocked(allowEarly, byAuto = true) }
                }
                if (result is PromotionResult.Rejected) {
                    // Refused: the reason is already in the log, see rejectPromotion. Try again later.
                    lastAutoPromoteTryMs = nowMs()
                } else {
                    // Any other result means the swap happened, also when a follow-up step failed.
                    sensorAlertsLock.withLock { if (sensorAlertsRunning) alertRaiser.switchedByItself(delayHours, nowMs()) }
                }
            } finally {
                autoPromoteLock.withLock { autoPromoteInFlight = false }
            }
        }
    }

    /** What the status screen shows about the sensor in use. Only reads. */
    fun sensorFacts(): DexcomOnePlusSensorFacts {
        val stored = runCatching { sensorStore.load() }.getOrNull()
        return DexcomOnePlusSensorFacts(
            deviceName = stored?.lastDeviceName,
            serial = stored?.identity?.serial,
            pairingCode = stored?.identity?.pin,
            startedAtMs = runCatching { sensorStore.loadSessionStart() }.getOrDefault(0L).takeIf { it > 0L },
            sessionLengthMs = sensorSessionLengthMs(sensorStore),
            lastConnectAtMs = lastSessionUpAtMs.takeIf { it > 0L },
        )
    }

    /** Session length the sensor of [store] reported (0x52, grace included), or null while unknown. */
    private fun sensorSessionLengthMs(store: OnePlusSensorStore): Long? =
        runCatching { store.loadSensorInfo()?.sessionLengthMs }.getOrNull()

    private fun refreshProductionLifecycle() {
        val startMs = sensorStore.loadSessionStart()
        _lifecycle.value =
            DexcomOnePlusStaging.computeLifecycle(startMs, nowMs(), sensorSessionLengthMs(sensorStore))
        // The sensor age limits follow it on every phone. Written only when it changes: it syncs out.
        val lifetimeHours = sensorLifetimeHours
        if (lifetimeHours > 0 && preferences.get(IntNonKey.SensorLifetimeHours) != lifetimeHours) preferences.put(IntNonKey.SensorLifetimeHours, lifetimeHours)
        if (startMs > 0L) ioScope()?.launch { healMissingSensorChange(startMs) }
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
     * [DexcomOnePlusSensorStartCorrection.freeTimestamp].
     */
    private suspend fun healMissingSensorChange(startMs: Long) {
        if (healedSensorChangeStartMs == startMs) return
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
        val stampMs = DexcomOnePlusSensorStartCorrection.freeTimestamp(startMs, taken)
        val written = writeSensorChange(stampMs)
        aapsLogger.info(
            LTag.BGSOURCE,
            "DEXCOM_ONEPLUS_SESSION: sensor age had no therapy event — rewritten at $stampMs " +
                "(driver start $startMs, previous last=$last, written=$written)",
        )
        if (written) rxBus.send(EventRefreshOverview(from = "DexcomOnePlus sensor age repair"))
    }

    private fun refreshStagingLifecycle() {
        _stagingLifecycle.value =
            if (stagingPresent) DexcomOnePlusStaging.computeLifecycle(stagingStore.loadSessionStart(), nowMs(), sensorSessionLengthMs(stagingStore))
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
        _stagingState.value = DexcomOnePlusStaging.computeStagingState(
            present = stagingPresent,
            warming = stagingWarming,
            sessionStartMs = sessionStartMs,
            validEgvCount = stagingValidEgvCount,
            nowMs = now,
        )
        _stagingSettleRemainingMs.value = DexcomOnePlusStaging.settleRemainingMs(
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
         * [DexcomOnePlusSensorStartCorrection.freeTimestamp].
         */
        private const val SENSOR_CHANGE_MATCH_TOLERANCE_MS = 15L * 60L * 1000L

        /** How far back to seed the ingest dedup from the DB on start — wide enough to cover any
         *  plausible on-reconnect backfill, capped downstream by [DexcomOnePlusIngest] RECENT_CAP. */
        private const val INGEST_SEED_WINDOW_MS = 6L * 60L * 60L * 1000L

        /** Automatic switch: readings needed in the last 30 min (6 expected at a 5 min cadence). */
        private const val AUTO_PROMOTE_MIN_RECENT_READINGS = 4

        /** Staging QA buffer cap (~24 h at 5-min cadence). */
        private const val STAGING_BUFFER_CAP = 288

        /** How long the session may stay down before the plugin asks for a connection again. */
        private const val RECONNECT_WATCHDOG_MS = 5L * 60L * 1000L

        /** How often the pre-soak card is recomputed from the clock while a sensor is soaking. */
        private const val STAGING_CLOCK_MS = 60L * 1000L
    }
}
