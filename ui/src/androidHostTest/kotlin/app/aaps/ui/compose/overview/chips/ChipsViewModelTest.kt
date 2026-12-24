package app.aaps.ui.compose.overview.chips

import app.aaps.core.data.iob.CobInfo
import app.aaps.core.interfaces.aps.AutosensDataStore
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.SensitivityOverview
import app.aaps.core.interfaces.overview.graph.CobGraphData
import app.aaps.core.interfaces.overview.graph.IobGraphData
import app.aaps.core.interfaces.overview.graph.OverviewDataCache
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.ui.compose.overview.OverviewStates
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
internal class ChipsViewModelTest {

    @Mock private lateinit var cache: OverviewDataCache
    @Mock private lateinit var iobCobCalculator: IobCobCalculator
    @Mock private lateinit var loop: Loop
    @Mock private lateinit var config: Config
    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var sensitivityOverview: SensitivityOverview
    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var rxBus: RxBus
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var processedDeviceStatusData: ProcessedDeviceStatusData
    @Mock private lateinit var ads: AutosensDataStore

    private lateinit var sut: ChipsViewModel

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        // The stateIn/shareIn coroutines are deferred by StandardTestDispatcher, but the cold combine chains
        // are built at construction, so the cache graph flows they reference must be non-null.
        Dispatchers.setMain(StandardTestDispatcher())
        whenever(cache.iobGraphFlow).thenReturn(MutableStateFlow(IobGraphData(emptyList(), emptyList())))
        whenever(cache.cobGraphFlow).thenReturn(MutableStateFlow(CobGraphData(emptyList(), emptyList())))
        whenever(cache.predictionsFlow).thenReturn(MutableStateFlow(emptyList()))
        sut = ChipsViewModel(cache, OverviewStates(persistenceLayer, rh, dateUtil, loop, config, processedDeviceStatusData, iobCobCalculator, sensitivityOverview), iobCobCalculator, rh, rxBus)
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `default uiState exposes empty initial values`() {
        assertThat(sut.iobUiState.value.iobTotal).isEqualTo(0.0)
        assertThat(sut.iobUiState.value.text).isEmpty()
        assertThat(sut.cobUiState.value.text).isEmpty()
        assertThat(sut.cobUiState.value.carbsReq).isEqualTo(0)
        assertThat(sut.cobUiState.value.slowAbsorption).isFalse()
        assertThat(sut.sensitivityUiState.value.ratio).isEqualTo(1.0)
        assertThat(sut.sensitivityUiState.value.isEnabled).isTrue()
        assertThat(sut.sensitivityUiState.value.hasData).isFalse()
    }

    /** The COB value as the overview gets it, with [cob] g, and carbs absorbed slowly in [slowShare] of the last hour. */
    private fun TestScope.cobStateFor(cob: Double, slowShare: Double): CobUiState {
        whenever { iobCobCalculator.getCobInfo(any()) }.thenReturn(CobInfo(0L, displayCob = cob, futureCarbs = 0.0))
        whenever(iobCobCalculator.ads).thenReturn(ads)
        whenever(ads.slowAbsorptionPercentage(60)).thenReturn(slowShare)
        whenever(rh.gs(any<TextRef>(), anyVararg())).thenReturn("text")
        backgroundScope.launch { sut.cobUiState.collect {} }
        // Not advanceUntilIdle: the ticker behind the COB value runs again every 2.5 minutes and never goes idle
        runCurrent()
        return sut.cobUiState.value
    }

    /** The rule of the bolus wizard's warning: more than a quarter of the last hour. */
    @Test
    fun `cob says slow absorption when carbs absorbed slowly in more than a quarter of the last hour`() = runTest {
        assertThat(cobStateFor(cob = 20.0, slowShare = 0.5).slowAbsorption).isTrue()
    }

    @Test
    fun `cob does not say slow absorption at a quarter of the last hour`() = runTest {
        assertThat(cobStateFor(cob = 20.0, slowShare = 0.25).slowAbsorption).isFalse()
    }

    /** At 0 g there is nothing that could be too high. */
    @Test
    fun `cob does not say slow absorption at 0 g`() = runTest {
        assertThat(cobStateFor(cob = 0.0, slowShare = 1.0).slowAbsorption).isFalse()
    }
}
