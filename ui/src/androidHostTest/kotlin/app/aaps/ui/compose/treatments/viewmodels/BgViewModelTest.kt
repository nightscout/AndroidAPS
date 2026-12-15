package app.aaps.ui.compose.treatments.viewmodels

import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
internal class BgViewModelTest {

    private val persistenceLayer: PersistenceLayer = mock()
    private val dateUtil: DateUtil = mock()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        whenever(persistenceLayer.observeChanges(GV::class)).thenReturn(emptyFlow())
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `keeps each stored glucose reading with its original value`() = runTest {
        val readings = listOf(reading(120_000L, 123.0), reading(60_000L, 97.0))
        whenever(persistenceLayer.getBgReadingsDataFromTime(any(), eq(false))).thenReturn(readings)

        val viewModel = BgViewModel(persistenceLayer, mock(), generatedTextResolver(), dateUtil, mock())

        assertThat(viewModel.uiState.value.values).containsExactlyElementsIn(readings).inOrder()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
    }

    private fun reading(timestamp: Long, value: Double) = GV(
        timestamp = timestamp,
        raw = null,
        value = value,
        trendArrow = TrendArrow.FLAT,
        noise = null,
        sourceSensor = SourceSensor.UNKNOWN
    )
}
