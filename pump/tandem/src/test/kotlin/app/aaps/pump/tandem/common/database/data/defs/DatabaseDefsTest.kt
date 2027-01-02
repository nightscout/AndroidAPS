package app.aaps.pump.tandem.common.database.data.defs

import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import app.aaps.pump.common.driver.history.PumpHistoryPeriod
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class DatabaseDefsTest {

    @Test
    fun `there is one target for each table that the screens read`() {
        assertThat(DatabaseTarget.entries).containsExactly(DatabaseTarget.QUALIFYING_EVENTS, DatabaseTarget.PUMP_HISTORY).inOrder()
        assertThat(DatabaseTarget.valueOf("PUMP_HISTORY")).isEqualTo(DatabaseTarget.PUMP_HISTORY)
    }

    @Test
    fun `query parameters are empty when they are not given`() {
        val parameters = DatabaseQueryParameters()

        assertThat(parameters.historyTime).isNull()
        assertThat(parameters.groupType).isNull()
    }

    @Test
    fun `query parameters are kept when they are given`() {
        val parameters = DatabaseQueryParameters(PumpHistoryPeriod.LAST_24_HOURS, PumpHistoryEntryGroup.Bolus)

        assertThat(parameters.historyTime).isEqualTo(PumpHistoryPeriod.LAST_24_HOURS)
        assertThat(parameters.groupType).isEqualTo(PumpHistoryEntryGroup.Bolus)
    }
}
