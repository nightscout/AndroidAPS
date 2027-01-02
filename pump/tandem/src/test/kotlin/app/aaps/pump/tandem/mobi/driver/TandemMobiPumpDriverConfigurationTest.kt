package app.aaps.pump.tandem.mobi.driver

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TandemMobiPumpDriverConfigurationTest {

    @Test
    fun `the Mobi driver follows the clock change and has a service`() {
        val configuration = TandemMobiPumpDriverConfiguration()

        assertThat(configuration.canHandleDST).isTrue()
        assertThat(configuration.hasService).isTrue()
    }
}
