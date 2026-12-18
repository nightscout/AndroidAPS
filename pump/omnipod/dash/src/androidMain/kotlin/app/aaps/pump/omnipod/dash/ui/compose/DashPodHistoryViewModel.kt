package app.aaps.pump.omnipod.dash.ui.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.omnipod.dash.history.DashHistory
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlin.time.Clock

@Stable
// Registered by `DashRegistration`, and deliberately unscoped so each screen gets its own.
@Inject
class DashPodHistoryViewModel(
    private val dashHistory: DashHistory,
    val rh: ResourceHelper,
    val profileUtil: ProfileUtil
) : ViewModel() {

    private val _records = MutableStateFlow<List<HistoryRecord>>(emptyList())
    val records: StateFlow<List<HistoryRecord>> = _records

    init {
        loadHistory()
    }

    private fun loadHistory() {
        // The same time of day DAYS_TO_DISPLAY calendar days ago, as GregorianCalendar gave it
        val since = Clock.System.now().minus(DAYS_TO_DISPLAY, DateTimeUnit.DAY, SystemTimeZone.current()).toEpochMilliseconds()
        val records = runBlocking { dashHistory.getRecordsAfter(since) }
        _records.value = records
    }

    companion object {

        private const val DAYS_TO_DISPLAY = 5
    }
}
