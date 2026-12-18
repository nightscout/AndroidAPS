package app.aaps.pump.omnipod.dash.ui.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.omnipod.dash.history.DashHistory
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlin.time.Clock

@Stable
// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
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
