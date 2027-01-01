package app.aaps.pump.omnipod.omnipod5.ui.compose

import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import app.aaps.pump.omnipod.omnipod5.history.O5History
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.stub

internal class O5PodHistoryViewModelTest {

    private val o5History: O5History = mock()
    private val rh: TextResolver = mock()
    private val profileUtil: ProfileUtil = mock()

    private val sut = O5PodHistoryViewModel(o5History, rh, profileUtil)

    /** The view model lives as long as the pump page, so a list read only once missed the newer records. */
    @Test
    fun `the page opened again shows the records made since the first time`() = runTest {
        val first = mock<HistoryRecord>()
        val second = mock<HistoryRecord>()
        o5History.stub { onBlocking { getRecordsAfter(anyLong()) }.doReturn(listOf(first), listOf(second, first)) }

        sut.loadHistory()
        assertThat(sut.records.value).containsExactly(first)

        sut.loadHistory()
        assertThat(sut.records.value).containsExactly(second, first).inOrder()
    }
}
