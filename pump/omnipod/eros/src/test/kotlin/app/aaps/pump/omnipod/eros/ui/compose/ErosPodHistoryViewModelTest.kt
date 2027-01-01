package app.aaps.pump.omnipod.eros.ui.compose

import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.omnipod.eros.history.ErosHistory
import app.aaps.pump.omnipod.eros.util.AapsOmnipodUtil
import app.aaps.pump.omnipod.eros.history.database.ErosHistoryRecordEntity
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

internal class ErosPodHistoryViewModelTest {

    @Mock private lateinit var aapsOmnipodUtil: AapsOmnipodUtil
    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var profileUtil: ProfileUtil

    private val erosHistory: ErosHistory = mock()

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
    }

    @Test
    fun `records is empty when history has no recent records`() {
        whenever(erosHistory.getAllErosHistoryRecordsFromTimestamp(anyLong())).thenReturn(emptyList())
        val sut = ErosPodHistoryViewModel(erosHistory, aapsOmnipodUtil, rh, profileUtil)

        sut.loadHistory()

        assertThat(sut.records.value).isEmpty()
    }

    /** The view model lives as long as the pump page, so a list read only once missed the newer records. */
    @Test
    fun `the page opened again shows the records made since the first time`() {
        val first = ErosHistoryRecordEntity(1_000L, 1L)
        val second = ErosHistoryRecordEntity(2_000L, 1L)
        whenever(erosHistory.getAllErosHistoryRecordsFromTimestamp(anyLong())).thenReturn(listOf(first), listOf(first, second))
        val sut = ErosPodHistoryViewModel(erosHistory, aapsOmnipodUtil, rh, profileUtil)
        sut.loadHistory()

        sut.loadHistory()

        assertThat(sut.records.value).containsExactly(first, second)
    }
}
