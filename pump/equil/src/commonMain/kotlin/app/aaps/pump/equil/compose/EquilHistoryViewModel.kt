package app.aaps.pump.equil.compose

import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.equil.EquilPumpPlugin
import app.aaps.pump.equil.EquilStrings
import app.aaps.pump.equil.database.EquilHistoryPump
import app.aaps.pump.equil.database.EquilHistoryPumpDao
import app.aaps.pump.equil.database.EquilHistoryRecord
import app.aaps.pump.equil.database.EquilHistoryRecordDao
import app.aaps.pump.equil.database.ResolvedResult
import app.aaps.pump.equil.driver.definition.EquilHistoryEntryGroup
import app.aaps.pump.equil.events.EventEquilDataChanged
import app.aaps.pump.equil.manager.Utils
import app.aaps.pump.equil.manager.command.PumpEvent
import dev.zacsweers.metro.Inject
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToLong
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

// Registered in EquilRegistration. Unscoped, so each screen gets its own.
@Stable
@Inject
class EquilHistoryViewModel(
    private val equilHistoryRecordDao: EquilHistoryRecordDao,
    private val equilHistoryPumpDao: EquilHistoryPumpDao,
    private val equilPumpPlugin: EquilPumpPlugin,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger,
    private val rxBus: RxBus,
    val profileUtil: ProfileUtil,
) : ViewModel() {

    private val _selectedGroup = MutableStateFlow(EquilHistoryEntryGroup.All)
    val selectedGroup: StateFlow<EquilHistoryEntryGroup> = _selectedGroup

    private val _commandHistory = MutableStateFlow<List<EquilHistoryRecord>>(emptyList())

    val filteredCommandHistory: StateFlow<List<EquilHistoryRecord>> = combine(
        _commandHistory, _selectedGroup
    ) { records, group ->
        if (group == EquilHistoryEntryGroup.All) records
        else records.filter { it.type?.let(::groupForType) == group }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _pumpEvents = MutableStateFlow<List<PumpEventItem>>(emptyList())
    val pumpEvents: StateFlow<List<PumpEventItem>> = _pumpEvents

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading

    init {
        loadData()
        rxBus.toFlow(EventEquilDataChanged::class)
            .onEach { loadData() }
            .launchIn(viewModelScope)
    }

    fun setFilter(group: EquilHistoryEntryGroup) {
        _selectedGroup.value = group
    }

    private fun loadData() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val startTime = fiveDaysAgoMidnight()
                val endTime = dateUtil.now()
                val serialNumber = equilPumpPlugin.serialNumber()

                val records = async { equilHistoryRecordDao.allSince(startTime, endTime) }
                val pump = async { equilHistoryPumpDao.allFromByType(startTime, endTime, serialNumber) }

                _commandHistory.value = records.await()
                _pumpEvents.value = transformPumpEvents(pump.await())
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMPCOMM, "Failed to load equil history", e)
            } finally {
                _isLoading.value = false
            }
        }
    }

    private fun fiveDaysAgoMidnight(): Long {
        val zone = SystemTimeZone.current()
        return Clock.System.now().toLocalDateTime(zone).date.minus(5, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
    }

    // region Tab 2: pump event transformation

    @VisibleForTesting
    internal fun transformPumpEvents(rawList: List<EquilHistoryPump>): List<PumpEventItem> {
        // The same pump event can be stored twice: the insert never replaces a row, because the row id
        // is generated. A copy has the same history index and the same time (the time already holds the
        // index as milliseconds), and it must not show the event twice.
        val sorted = rawList
            .distinctBy { it.eventIndex to it.eventTimestamp }
            .sortedWith(compareBy(EquilHistoryPump::eventTimestamp, EquilHistoryPump::eventIndex))
        val result = mutableListOf<PumpEventItem>()

        var lastBasalRate: Int? = null
        var bolusStart: EquilHistoryPump? = null
        var previousEntry: EquilHistoryPump? = null

        for (entry in sorted) {
            // Basal rate change
            if (lastBasalRate == null || lastBasalRate != entry.rate) {
                val isTemp = previousEntry?.type == PUMP_EVENT_TYPE_TEMP_BASAL
                result += PumpEventItem.BasalChange(
                    timestamp = entry.eventTimestamp,
                    rowId = entry.id,
                    rateUH = Utils.decodeSpeedToUH(entry.rate),
                    isTemporary = isTemp
                )
                lastBasalRate = entry.rate
            }

            // Bolus: detect end (largeRate changed from >0 to different value)
            if (bolusStart != null && entry.largeRate != bolusStart.largeRate) {
                val durationSec = abs(entry.eventTimestamp - bolusStart.eventTimestamp) / 1000.0
                val delivered = bolusUnits(bolusStart.largeRate, durationSec)
                result += PumpEventItem.Bolus(
                    timestamp = bolusStart.eventTimestamp,
                    rowId = bolusStart.id,
                    amountU = EquilHistoryText.threeDecimals(delivered)
                )
                bolusStart = null
            }

            previousEntry = entry
            if (entry.largeRate > 0) bolusStart = entry

            // Hardware/alarm events
            val eventText = PumpEvent.eventText(entry.port, entry.type, entry.level)
            if (eventText != null) {
                result += PumpEventItem.Event(
                    timestamp = entry.eventTimestamp,
                    rowId = entry.id,
                    description = eventText
                )
            }
        }
        return result.sortedByDescending { it.timestamp }
    }

    // endregion

    companion object {

        private const val PUMP_EVENT_TYPE_TEMP_BASAL = 10

        /** 3 U/min in steps of 0.00625 U/h: the fastest the pump gives, see EquilIntPreferenceKey.EquilBolusSpeed. */
        private const val MAX_BOLUS_SPEED = 28_800

        /**
         * The units of a bolus in the pump log: its time times its speed. The log has the speed that was asked for, not the
         * speed the pump gave. Older versions could ask for 6 and 12 U/min (57600 and, cut to 16 bits, 49664), and the pump
         * gave such a bolus at 3 U/min (#5869).
         */
        @VisibleForTesting
        internal fun bolusUnits(largeRate: Int, durationSec: Double): Double =
            // The stored times hold the log index as milliseconds, see EquilManager.decodeHistory.
            durationSec.roundToLong() * Utils.decodeSpeedToUS(min(largeRate, MAX_BOLUS_SPEED))

        fun groupForType(type: EquilHistoryRecord.EventType): EquilHistoryEntryGroup = when (type) {
            EquilHistoryRecord.EventType.INITIALIZE_EQUIL,
            EquilHistoryRecord.EventType.INSERT_CANNULA,
            EquilHistoryRecord.EventType.UNPAIR_EQUIL            -> EquilHistoryEntryGroup.Pair

            EquilHistoryRecord.EventType.SET_TEMPORARY_BASAL,
            EquilHistoryRecord.EventType.CANCEL_TEMPORARY_BASAL,
            EquilHistoryRecord.EventType.SET_EXTENDED_BOLUS,
            EquilHistoryRecord.EventType.CANCEL_EXTENDED_BOLUS,
            EquilHistoryRecord.EventType.SET_BASAL_PROFILE,
            EquilHistoryRecord.EventType.RESUME_DELIVERY,
            EquilHistoryRecord.EventType.SUSPEND_DELIVERY        -> EquilHistoryEntryGroup.Basal

            EquilHistoryRecord.EventType.SET_BOLUS,
            EquilHistoryRecord.EventType.CANCEL_BOLUS            -> EquilHistoryEntryGroup.Bolus

            EquilHistoryRecord.EventType.SET_TIME,
            EquilHistoryRecord.EventType.SET_ALARM_MUTE,
            EquilHistoryRecord.EventType.SET_ALARM_SHAKE,
            EquilHistoryRecord.EventType.SET_ALARM_TONE,
            EquilHistoryRecord.EventType.SET_ALARM_TONE_AND_SHAK -> EquilHistoryEntryGroup.Configuration

            else                                                 -> EquilHistoryEntryGroup.All
        }

        fun failureText(status: ResolvedResult?): TextRef = when (status) {
            ResolvedResult.NOT_FOUNT     -> EquilStrings.equil_command_not_found
            ResolvedResult.CONNECT_ERROR -> EquilStrings.equil_command_connect_error
            ResolvedResult.FAILURE       -> EquilStrings.equil_command_connect_no_response
            ResolvedResult.SUCCESS       -> EquilStrings.equil_success
            ResolvedResult.NONE          -> EquilStrings.equil_none
            else                         -> EquilStrings.equil_command__unknown
        }
    }
}

@Immutable
sealed class PumpEventItem {

    abstract val timestamp: Long

    /** The id of the pump history row this item comes from. */
    abstract val rowId: Long

    /**
     * The key of this item in the list. A row gives at most one item of each kind, so kind plus row id
     * is unique. Time and content are not: the same event stored twice gave two equal items, and the
     * list crashed with "Key ... was already used".
     */
    val listKey: String get() = "${this::class.simpleName}_$rowId"

    data class BasalChange(
        override val timestamp: Long,
        override val rowId: Long,
        val rateUH: Float,
        val isTemporary: Boolean,
    ) : PumpEventItem()

    data class Bolus(
        override val timestamp: Long,
        override val rowId: Long,
        val amountU: String,
    ) : PumpEventItem()

    data class Event(
        override val timestamp: Long,
        override val rowId: Long,
        val description: TextRef,
    ) : PumpEventItem()
}
