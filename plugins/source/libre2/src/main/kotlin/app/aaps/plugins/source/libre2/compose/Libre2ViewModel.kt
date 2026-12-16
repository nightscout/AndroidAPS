package app.aaps.plugins.source.libre2.compose

import android.nfc.Tag
import app.aaps.plugins.source.libre2.ports.AndroidLibre2Tag
import app.aaps.plugins.source.libre2.ports.Libre2Tag
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.plugins.source.libre2.Libre2Consent
import app.aaps.plugins.source.libre2.Libre2Manager
import app.aaps.plugins.source.libre2.Libre2Readings
import app.aaps.plugins.source.libre2.Libre2ScanOutcome
import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.pump.tickerFlow
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Sensor life phase shown in the UI. */
enum class Libre2Phase { NONE, NOT_STARTED, WARMING_UP, ACTIVE, SIGNAL_ERROR, ENDED, FAILED }

/** Glucose compared to the user's low and high marks. */
enum class Libre2BgLevel { NONE, LOW, IN_RANGE, HIGH }

data class Libre2UiState(
    val hasSensor: Boolean = false,
    val serial: String = "",
    /** Full wear time read from the sensor. Libre 2 Plus lasts 15 days, Libre 2 lasts 14. */
    val wearMinutes: Int = 0,
    val phase: Libre2Phase = Libre2Phase.NONE,
    val streamingEnabled: Boolean = false,
    /** Formatted value with units, null when there is no recent value. */
    val glucose: String? = null,
    val bgLevel: Libre2BgLevel = Libre2BgLevel.NONE,
    val trend: TrendArrow = TrendArrow.NONE,
    val minutesAgo: Long? = null,
    val sensorStart: Long? = null,
    val ageMinutes: Long? = null,
    val remainingMinutes: Long? = null,
    val warmupRemainingMinutes: Long? = null,
    val connection: Libre2ConnectionState = Libre2ConnectionState.IDLE,
    val lastPacketMinutesAgo: Long? = null
)

/** One stored value for the list. */
data class Libre2ListItem(val time: Long, val glucose: String, val trend: TrendArrow)

sealed class Libre2Event {
    data class ScanDone(val outcome: Libre2ScanOutcome) : Libre2Event()
}

@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class Libre2ViewModel(
    private val manager: Libre2Manager,
    private val profileUtil: ProfileUtil,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val persistenceLayer: PersistenceLayer
) : ViewModel() {

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private val _selectedSerial = MutableStateFlow<String?>(null)
    val selectedSerial: StateFlow<String?> = _selectedSerial.asStateFlow()
    private val _events = MutableSharedFlow<Libre2Event>(extraBufferCapacity = 4)
    val events: SharedFlow<Libre2Event> = _events.asSharedFlow()

    val sensorStates: StateFlow<List<Libre2UiState>> = combine(
        manager.sensors,
        manager.statuses,
        tickerFlow(15_000L)
    ) { sensors, statuses, _ ->
        val now = dateUtil.now()
        sensors.map { sensor ->
            val status = statuses[sensor.serial]
            val reading = status?.reading
            val recent = reading?.takeIf { now - it.timestamp < STALE_MS }
            build(sensor, status?.readingError == true, now).copy(
                connection = status?.connection ?: Libre2ConnectionState.IDLE,
                glucose = recent?.let { profileUtil.fromMgdlToStringWithUnits(it.mgdl.toDouble()) },
                bgLevel = recent?.let { level(it.mgdl) } ?: Libre2BgLevel.NONE,
                trend = recent?.trend ?: TrendArrow.NONE,
                minutesAgo = reading?.let { (now - it.timestamp).coerceAtLeast(0) / 60_000 },
                lastPacketMinutesAgo = status?.lastFrameTime?.takeIf { it > 0 }?.let { (now - it).coerceAtLeast(0) / 60_000 }
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The last day of values from Libre sensors, newest first. */
    val readings: StateFlow<List<Libre2ListItem>> = combine(manager.statuses, tickerFlow(60_000L)) { _, _ ->
        persistenceLayer.getBgReadingsDataFromTime(dateUtil.now() - DAY_MS, false)
            .filter { it.sourceSensor == SourceSensor.LIBRE_2 }
            .take(MAX_LIST)
            .map { Libre2ListItem(it.timestamp, profileUtil.fromMgdlToStringWithUnits(it.value), it.trendArrow) }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun build(sensor: Libre2Sensor, readingError: Boolean, now: Long): Libre2UiState {
        val start = sensor.start.takeIf { it > 0 }?.let { Libre2Readings.startMillis(it) }
        val age = start?.let { (now - it).coerceAtLeast(0) / 60_000 }
        val phase = when (sensor.sensorState) {
            1    -> Libre2Phase.NOT_STARTED
            2    -> Libre2Phase.WARMING_UP
            3    -> if (age != null && age < sensor.warmupMinutes) Libre2Phase.WARMING_UP else Libre2Phase.ACTIVE
            4, 5 -> Libre2Phase.ENDED
            6    -> Libre2Phase.FAILED
            else -> Libre2Phase.NONE
        }.let { if (it == Libre2Phase.ACTIVE && age != null && age >= sensor.wearMinutes) Libre2Phase.ENDED else it }
            .let { if (it == Libre2Phase.ACTIVE && readingError) Libre2Phase.SIGNAL_ERROR else it }
        return Libre2UiState(
            hasSensor = true,
            serial = sensor.serial,
            wearMinutes = sensor.wearMinutes,
            phase = phase,
            streamingEnabled = sensor.streamingEnabled,
            sensorStart = start,
            ageMinutes = age,
            remainingMinutes = age?.let { (sensor.wearMinutes - it).coerceAtLeast(0) },
            warmupRemainingMinutes = if (phase == Libre2Phase.WARMING_UP) age?.let { (sensor.warmupMinutes - it).coerceAtLeast(0) } else null
        )
    }

    private fun level(mgdl: Int): Libre2BgLevel {
        val value = profileUtil.fromMgdlToUnits(mgdl.toDouble())
        return when {
            value < preferences.get(UnitDoubleKey.OverviewLowMark)  -> Libre2BgLevel.LOW
            value > preferences.get(UnitDoubleKey.OverviewHighMark) -> Libre2BgLevel.HIGH
            else                                                    -> Libre2BgLevel.IN_RANGE
        }
    }

    fun dateAndTime(millis: Long): String = dateUtil.dateAndTimeString(millis)

    init {
        viewModelScope.launch {
            manager.pendingTag.collect { tag ->
                if (tag != null) {
                    manager.clearPendingTag()
                    // The system gave the tag when the phone touched the sensor: only read it, ask before any write.
                    onTag(tag, consent = null)
                }
            }
        }
    }

    fun onTag(tag: Tag, consent: Libre2Consent?) = onTag(AndroidLibre2Tag(tag), consent)

    /**
     * Reads the sensor in [tag]: a real one from Android, or an emulated one. [consent] is set only after the user
     * agreed to start or pair a sensor, and it is good only for that sensor (see [Libre2Manager.scan]).
     */
    fun onTag(tag: Libre2Tag, consent: Libre2Consent?) {
        // One scan at a time. The check and the set are one step, so two tags that come at the same time do not both scan.
        if (!_scanning.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                val outcome = manager.scan(tag, consent)
                if (outcome is Libre2ScanOutcome.Success) selectSensor(outcome.serial)
                _events.emit(Libre2Event.ScanDone(outcome))
            } finally {
                _scanning.value = false
            }
        }
    }

    fun selectSensor(serial: String) {
        _selectedSerial.value = serial
    }

    fun reconnect(serial: String) = manager.reconnect(serial)

    fun removeSensor(serial: String) = manager.removeSensor(serial)

    private companion object {

        const val STALE_MS = 15 * 60_000L
        const val DAY_MS = 24 * 60 * 60_000L
        const val MAX_LIST = 300
    }
}
