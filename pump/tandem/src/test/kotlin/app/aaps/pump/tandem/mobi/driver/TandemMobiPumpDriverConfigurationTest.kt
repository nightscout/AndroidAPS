package app.aaps.pump.tandem.mobi.driver

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.pump.common.driver.db.PumpDriverDummyDatabaseOperation
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TandemMobiPumpDriverConfigurationTest {

    @Test
    fun `the Mobi driver has no history provider and no own database`() {
        val configuration = TandemMobiPumpDriverConfiguration()

        assertThat(configuration.getPumpHistoryDataProvider()).isNull()
        assertThat(configuration.getPumpDriverDatabaseOperation()).isInstanceOf(PumpDriverDummyDatabaseOperation::class.java)
        assertThat(configuration.getPumpType()).isEqualTo(PumpType.TANDEM_MOBI_BT)
        assertThat(configuration.canHandleDST).isTrue()
        assertThat(configuration.hasService).isTrue()
    }
}
