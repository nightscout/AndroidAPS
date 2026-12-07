package app.aaps.pump.diaconn.compose

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.ui.compose.pump.PumpHistoryType
import app.aaps.core.ui.compose.pump.PumpHistoryUiState
import app.aaps.pump.diaconn.DiaconnStrings
import app.aaps.pump.diaconn.common.RecordTypes
import app.aaps.pump.diaconn.database.DiaconnHistoryRecord
import app.aaps.pump.diaconn.database.DiaconnHistoryRecordDao
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class DiaconnHistoryViewModel(
    private val aapsLogger: AAPSLogger,
    private val rh: TextResolver,
    private val commandQueue: CommandQueue,
    private val diaconnHistoryRecordDao: DiaconnHistoryRecordDao,
    private val dateUtil: DateUtil,
    private val decimalFormatter: DecimalFormatter,
    private val rxBus: RxBus,
    private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(PumpHistoryUiState<DiaconnHistoryRecord>())
    val uiState: StateFlow<PumpHistoryUiState<DiaconnHistoryRecord>> = _uiState

    init {
        val types = listOf(
            PumpHistoryType(RecordTypes.RECORD_TYPE_ALARM, rh.gs(DiaconnStrings.diaconn_g8_history_alarm)),
            PumpHistoryType(RecordTypes.RECORD_TYPE_BASALHOUR, rh.gs(DiaconnStrings.diaconn_g8_history_basalhours)),
            PumpHistoryType(RecordTypes.RECORD_TYPE_BOLUS, rh.gs(DiaconnStrings.diaconn_g8_history_bolus)),
            PumpHistoryType(RecordTypes.RECORD_TYPE_TB, rh.gs(DiaconnStrings.diaconn_g8_history_tempbasal)),
            PumpHistoryType(RecordTypes.RECORD_TYPE_DAILY, rh.gs(DiaconnStrings.diaconn_g8_history_dailyinsulin)),
            PumpHistoryType(RecordTypes.RECORD_TYPE_REFILL, rh.gs(DiaconnStrings.diaconn_g8_history_refill)),
            PumpHistoryType(RecordTypes.RECORD_TYPE_SUSPEND, rh.gs(DiaconnStrings.diaconn_g8_history_suspend))
        )

        _uiState.value = PumpHistoryUiState(availableTypes = types, selectedType = types.firstOrNull())

        // viewModelScope is Main, like observeOn(aapsSchedulers.main), and dies with the view model
        // like the CompositeDisposable did. UNDISPATCHED because RxBus has no replay, so a scheduled
        // collector could miss a status sent before it starts.
        rxBus.toFlow(EventPumpStatusChanged::class)
            .collectResilient(viewModelScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { event ->
                _uiState.update { it.copy(statusMessage = rh.gs(event.getStatus())) }
            }

        types.firstOrNull()?.let { type -> viewModelScope.launch { loadRecords(type.type) } }
    }

    fun selectType(type: PumpHistoryType) {
        _uiState.update { it.copy(selectedType = type) }
        viewModelScope.launch { loadRecords(type.type) }
    }

    fun reload() {
        val type = _uiState.value.selectedType ?: return
        _uiState.update { it.copy(isLoading = true, statusMessage = "") }
        viewModelScope.launch {
            commandQueue.loadHistory(type.type)
            loadRecords(type.type)
            _uiState.update { it.copy(isLoading = false, statusMessage = "") }
        }
    }

    fun formatValue(record: DiaconnHistoryRecord): String =
        decimalFormatter.to2Decimal(record.value)

    fun formatTime(record: DiaconnHistoryRecord): String {
        val type = _uiState.value.selectedType?.type ?: return ""
        return when (type) {
            RecordTypes.RECORD_TYPE_DAILY -> dateUtil.dateString(record.timestamp)
            else                          -> dateUtil.dateAndTimeString(record.timestamp)
        }
    }

    fun formatDailyTotal(record: DiaconnHistoryRecord): String =
        rh.gs(InterfacesStrings.format_insulin_units, record.dailyBolus + record.dailyBasal)

    fun formatDailyBolus(record: DiaconnHistoryRecord): String =
        rh.gs(InterfacesStrings.format_insulin_units, record.dailyBolus)

    fun formatDailyBasal(record: DiaconnHistoryRecord): String =
        rh.gs(InterfacesStrings.format_insulin_units, record.dailyBasal)

    // Room runs the suspend query on its own executor, so no dispatcher switch is needed here.
    private suspend fun loadRecords(type: Byte) {
        try {
            val records = diaconnHistoryRecordDao.allFromByType(dateUtil.now() - T.months(1).msecs(), type)
            _uiState.update { it.copy(records = records) }
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "Error loading history", e)
        }
    }
}
