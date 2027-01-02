package app.aaps.pump.tandem.common.database.data.dto

import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

class TandemHistoryRecordDtoTest {

    private val historyLog: HistoryLog = mock()

    @Test
    fun `optional fields are empty when they are not given`() {
        val dto = TandemHistoryRecordDto(
            sequenceId = 10L, pumpTime = 1000L, name = "Bolus", group = PumpHistoryEntryGroup.Bolus, historyLog = historyLog
        )

        assertThat(dto.sequenceId).isEqualTo(10L)
        assertThat(dto.pumpTime).isEqualTo(1000L)
        assertThat(dto.entitySubId).isNull()
        assertThat(dto.name).isEqualTo("Bolus")
        assertThat(dto.description).isNull()
        assertThat(dto.descriptionLines).isEmpty()
        assertThat(dto.group).isEqualTo(PumpHistoryEntryGroup.Bolus)
        assertThat(dto.historyLog).isSameInstanceAs(historyLog)
    }

    @Test
    fun `optional fields are kept when they are given`() {
        val dto = TandemHistoryRecordDto(
            sequenceId = 11L, pumpTime = 2000L, entitySubId = 7, name = "TBR", description = "120 %",
            descriptionLines = "line 1\nline 2", group = PumpHistoryEntryGroup.Basal, historyLog = historyLog
        )

        assertThat(dto.entitySubId).isEqualTo(7)
        assertThat(dto.description).isEqualTo("120 %")
        assertThat(dto.descriptionLines).isEqualTo("line 1\nline 2")
    }
}
