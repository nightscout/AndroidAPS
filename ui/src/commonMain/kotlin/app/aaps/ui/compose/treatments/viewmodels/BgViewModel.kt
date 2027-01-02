package app.aaps.ui.compose.treatments.viewmodels

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.GV
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.observeChanges
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.ui.compose.treatments.viewmodels.TreatmentConstants.BG_HISTORY_DAYS
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** ViewModel for the read-only BG tab of the treatments history. */
@Stable
@Inject
class BgViewModel(
    private val persistenceLayer: PersistenceLayer,
    val profileUtil: ProfileUtil,
    val rh: TextResolver,
    val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger
) : ViewModel() {

    private val _uiState = MutableStateFlow(BgUiState())
    val uiState: StateFlow<BgUiState> = _uiState.asStateFlow()

    init {
        loadData()
        observeChanges()
    }

    fun loadData() {
        viewModelScope.launch {
            try {
                val from = dateUtil.now() - T.days(BG_HISTORY_DAYS).msecs()
                val values = persistenceLayer.getBgReadingsDataFromTime(from, false)
                _uiState.update { it.copy(values = values, isLoading = false) }
            } catch (e: Exception) {
                aapsLogger.error(LTag.UI, "Failed to load BG values", e)
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    @OptIn(FlowPreview::class)
    private fun observeChanges() {
        persistenceLayer
            .observeChanges<GV>()
            .debounce(1000L)
            .onEach { loadData() }
            .launchIn(viewModelScope)
    }
}

@Immutable
data class BgUiState(
    val values: List<GV> = emptyList(),
    val isLoading: Boolean = true
)
