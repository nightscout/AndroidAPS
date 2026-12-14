package app.aaps.plugins.dexcomg7.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.GV
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.observeChanges
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.StagingState
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.dexcomg7.DexcomG7FeedState
import app.aaps.plugins.dexcomg7.DexcomG7Host
import app.aaps.plugins.dexcomg7.DexcomG7Plugin
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.DexcomG7WatchHandover
import app.aaps.plugins.dexcomg7.driver.G7CalibrationOutcome
import app.aaps.plugins.dexcomg7.driver.G7CgmDriverReal
import app.aaps.plugins.dexcomg7.driver.G7CgmDrivers
import app.aaps.plugins.dexcomg7.driver.G7SentCalibration
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.session.G7BondRepairState
import app.aaps.plugins.dexcomg7.keys.DexcomG7BooleanKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** How often the screen goes back to the driver. */
private const val DRIVER_REFRESH_MILLIS = 1_000L

/**
 * State of the ONE+ / G7 status screen, for the plugin tab and for the status Activity.
 *
 * It reads the driver every second, and the newest reading and the slot flows of the plugin as they
 * change. It only reads, except for what the person starts by hand: promote or cancel the pre-soak,
 * repair the phone link, and try a failed sensor again.
 */
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class DexcomG7StatusViewModel(
    private val plugin: DexcomG7Plugin,
    internal val host: DexcomG7Host,
    private val preferences: Preferences,
    private val persistenceLayer: PersistenceLayer,
    private val dateUtil: DateUtil,
    private val profileUtil: ProfileUtil,
    internal val rh: TextResolver,
) : ViewModel() {

    /** What the driver says right now. */
    private data class DriverReading(
        val state: G7WarmupState,
        val sessionUp: Boolean,
        val calibrationOutcome: G7CalibrationOutcome?,
        val calibrationWaiting: Boolean,
        val sentCalibration: G7SentCalibration?,
        val nowMs: Long,
        val sensor: DexcomG7SensorFacts,
        val bluetoothOff: Boolean,
        val presoak: DexcomG7PresoakInput,
    )

    init {
        // As the status Activity did when it opened: the driver in use follows the engineering
        // switch before the screen reads it.
        plugin.syncDriverFromPrefs()
    }

    private val driverTicks: Flow<DriverReading> = flow {
        while (true) {
            // Asked again every time: a promotion swaps which instance `default()` hands out, and a
            // kept reference would show the retired one for the rest of the screen's life.
            val driver = G7CgmDrivers.default()
            emit(
                DriverReading(
                    state = driver.warmupState(),
                    sessionUp = driver.isSessionUp(),
                    calibrationOutcome = driver.lastCalibrationOutcome(),
                    calibrationWaiting = driver.calibrationPending(),
                    sentCalibration = driver.lastSentCalibration(),
                    nowMs = dateUtil.now(),
                    sensor = plugin.sensorFacts(),
                    bluetoothOff = !host.bluetoothOn(),
                    presoak = DexcomG7PresoakInput(
                        state = plugin.stagingState.value,
                        warmupEndsAtMs = plugin.stagingWarmupEndsAtMs(),
                        connecting = plugin.stagingConnecting(),
                        driver = plugin.stagingSensor(),
                        sensor = plugin.stagingFacts(),
                    ),
                ),
            )
            delay(DRIVER_REFRESH_MILLIS)
        }
    }

    private val newestGlucose: Flow<GV?> =
        persistenceLayer.observeChanges<GV>()
            .map { }
            .onStart { emit(Unit) }
            .map { persistenceLayer.getLastGlucoseValue() }

    val input: StateFlow<DexcomG7StatusInput?> = combine(
        driverTicks,
        newestGlucose,
        plugin.stagingState,
        plugin.stagingEvidence,
        plugin.lifecycle,
    ) { driver, glucose, stagingState, stagingEvidence, lifecycle ->
        DexcomG7StatusInput(
            phase = driver.state.phase,
            driverMessage = driver.state.message,
            sessionUp = driver.sessionUp,
            lifecycle = lifecycle,
            newestGlucose = glucose,
            calibrationOutcome = driver.calibrationOutcome,
            calibrationWaiting = driver.calibrationWaiting,
            sentCalibration = driver.sentCalibration,
            presoak = driver.presoak.copy(state = stagingState, evidence = stagingEvidence).takeIf { stagingState != StagingState.ABSENT },
            nowMs = driver.nowMs,
            sensor = driver.sensor,
            warmupEndsAtMs = driver.state.endsAtEpochMs,
            advSilenceMinutes = driver.state.advSilenceMinutes,
            staleMacSuspected = driver.state.staleMacSuspected,
            sensorStateCode = driver.state.sensorStateCode,
            bluetoothOff = driver.bluetoothOff,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)

    /** True while there is a pre-soak sensor: then it has a tab. */
    val hasPresoak: StateFlow<Boolean> = plugin.stagingState
        .map { it != StagingState.ABSENT }
        .stateIn(viewModelScope, SharingStarted.Eagerly, plugin.stagingState.value != StagingState.ABSENT)

    private val _promoteResult = MutableStateFlow<TextRef?>(null)

    /** What the last promotion did, or null before one was asked for. */
    val promoteResult: StateFlow<TextRef?> = _promoteResult.asStateFlow()

    val format: DexcomG7StatusFormat = DexcomG7StatusFormat(
        rh = rh,
        glucose = { mgdl -> profileUtil.fromMgdlToStringWithUnits(mgdl) },
        time = { epochMs -> dateUtil.timeString(epochMs) },
        age = { millis -> formatSensorAge(millis, rh) },
        dateTime = { epochMs -> dateUtil.dateAndTimeString(epochMs) },
    )

    /**
     * Promotes the pre-soak sensor. [allowEarly] is the early way out, after its own warning.
     *
     * Refused with a message while the plugin is switched off, before anything is asked of it.
     */
    fun promote(allowEarly: Boolean) {
        if (plugin.isStopped()) {
            _promoteResult.value = DexcomG7Strings.dexcom_g7_plugin_stopped
            return
        }
        viewModelScope.launch {
            _promoteResult.value = DexcomG7StatusState.promotionMessage(plugin.promoteStagingToProduction(allowEarly))
        }
    }

    /** Starts the stored session again after the driver gave up. */
    fun retryConnect() {
        val driver = G7CgmDrivers.default()
        host.attachPlatform(driver)
        (driver as? G7CgmDriverReal)?.resumeStoredSession()
    }

    fun cancelStaging() {
        plugin.cancelStaging()
        _promoteResult.value = null
    }

    /** Direct-to-watch for the production sensor. Its card is drawn only where [DexcomG7WatchHandover.isSupported]. */
    val watchHandover: DexcomG7WatchHandover get() = plugin.watchHandover

    /** Where the loop's glucose comes from now: the phone, or the watch only. */
    internal val feed: StateFlow<DexcomG7FeedState> get() = plugin.feed

    /** The direct-to-watch switch, live. */
    val watchDirectEnabled: StateFlow<Boolean> = preferences.observe(DexcomG7BooleanKey.WatchDirect)

    /** Where a stale Android bond and its repair stand, see `G7BondRepair`. */
    val bondRepair: StateFlow<G7BondRepairState> get() = plugin.bondRepair

    /** The Repair button: the bond goes after the current link, see [DexcomG7Plugin.requestBondRepair]. */
    fun repairBond() = plugin.requestBondRepair()
}
