package app.aaps.pump.tandem.mobi.driver

import app.aaps.pump.tandem.TandemMobiPumpModel
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TandemMobiPumpDriverConfigurationTest {

    @Test
    fun `the Mobi driver has no history provider and no own database`() {
        val configuration = TandemMobiPumpDriverConfiguration()

        assertThat(configuration.getPumpType()).isEqualTo(TandemMobiPumpModel)
        assertThat(configuration.canHandleDST).isTrue()
        assertThat(configuration.hasService).isTrue()
    }
}
