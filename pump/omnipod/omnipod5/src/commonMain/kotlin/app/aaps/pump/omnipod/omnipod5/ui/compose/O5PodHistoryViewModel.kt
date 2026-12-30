package app.aaps.pump.omnipod.omnipod5.ui.compose

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.pump.omnipod.omnipod5.history.O5History
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlin.time.Clock

@Stable
@Inject
class O5PodHistoryViewModel(
    private val o5History: O5History,
    val rh: TextResolver,
    val profileUtil: ProfileUtil
) : ViewModel() {

    private val _records = MutableStateFlow<List<HistoryRecord>>(emptyList())
    val records: StateFlow<List<HistoryRecord>> = _records

    init {
        // The same time of day DAYS_TO_DISPLAY calendar days ago, as GregorianCalendar gave it
        val since = Clock.System.now().minus(DAYS_TO_DISPLAY, DateTimeUnit.DAY, SystemTimeZone.current()).toEpochMilliseconds()
        // Room reads on its own thread; the screen waits for the list, as it did with the Rx read before.
        _records.value = runBlocking { o5History.getRecordsAfter(since) }
    }

    companion object {

        private const val DAYS_TO_DISPLAY = 5
    }
}
