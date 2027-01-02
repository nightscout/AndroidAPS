package app.aaps.pump.tandem.common.data

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PumpConfigurationDtoTest {

    private fun config(sharedConnectionData: String?) = PumpConfigurationDto(
        pumpAddress = "00:11:22:33:44:55", validSharedConfiguration = true, sharedConfigurationAlreadyApplied = false,
        pumpSerial = "1234567", pumpBondStatus = 100, useSharedConnection = true, sharedConnectionData = sharedConnectionData
    )

    @Test
    fun `the text for the log does not hold the shared connection data`() {
        val text = config("{\"pairingCode\":\"123456\"}").toString()

        assertThat(text).doesNotContain("123456\"")
        assertThat(text).doesNotContain("pairingCode")
        assertThat(text).contains("sharedConnectionData stored=true")
    }

    @Test
    fun `the text for the log says when no shared connection data are stored`() {
        assertThat(config(null).toString()).contains("sharedConnectionData stored=false")
        assertThat(config("").toString()).contains("sharedConnectionData stored=false")
    }
}
