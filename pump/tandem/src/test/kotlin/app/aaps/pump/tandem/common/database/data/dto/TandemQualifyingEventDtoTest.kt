package app.aaps.pump.tandem.common.database.data.dto

import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class TandemQualifyingEventDtoTest {

    private val dateTime = LocalDateTime.of(2026, 12, 21, 10, 15)

    @Test
    fun `description is empty when it is not given`() {
        val dto = TandemQualifyingEventDto(dateTime, QualifyingEvent.BOLUS_CHANGE)

        assertThat(dto.dateTime).isEqualTo(dateTime)
        assertThat(dto.name).isEqualTo(QualifyingEvent.BOLUS_CHANGE)
        assertThat(dto.description).isEmpty()
    }

    @Test
    fun `description is kept when it is given`() {
        val dto = TandemQualifyingEventDto(dateTime, QualifyingEvent.BASAL_CHANGE, "basal 0.8 U/h")

        assertThat(dto.description).isEqualTo("basal 0.8 U/h")
    }
}
