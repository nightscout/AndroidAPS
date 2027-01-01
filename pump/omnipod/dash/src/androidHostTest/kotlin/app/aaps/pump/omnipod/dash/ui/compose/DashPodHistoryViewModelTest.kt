package app.aaps.pump.omnipod.dash.ui.compose

import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.omnipod.dash.history.DashHistory
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub

internal class DashPodHistoryViewModelTest {

    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var profileUtil: ProfileUtil

    private val dashHistory: DashHistory = mock()

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
    }

    @Test
    fun `the page shows the recent records`() = runTest {
        val record = mock<HistoryRecord>()
        dashHistory.stub { onBlocking { getRecordsAfter(anyLong()) } doReturn listOf(record) }
        val sut = DashPodHistoryViewModel(dashHistory, rh, profileUtil)

        sut.loadHistory()

        assertThat(sut.records.value).containsExactly(record)
    }

    /** The view model lives as long as the pump page, so a list read only once missed the newer records. */
    @Test
    fun `the page opened again shows the records made since the first time`() = runTest {
        val first = mock<HistoryRecord>()
        val second = mock<HistoryRecord>()
        dashHistory.stub { onBlocking { getRecordsAfter(anyLong()) }.doReturn(listOf(first), listOf(second, first)) }
        val sut = DashPodHistoryViewModel(dashHistory, rh, profileUtil)
        sut.loadHistory()

        sut.loadHistory()

        assertThat(sut.records.value).containsExactly(second, first).inOrder()
    }

    @Test
    fun `records is empty when history has no recent records`() = runTest {
        dashHistory.stub { onBlocking { getRecordsAfter(anyLong()) } doReturn emptyList() }
        val sut = DashPodHistoryViewModel(dashHistory, rh, profileUtil)

        sut.loadHistory()

        assertThat(sut.records.value).isEmpty()
    }
}
