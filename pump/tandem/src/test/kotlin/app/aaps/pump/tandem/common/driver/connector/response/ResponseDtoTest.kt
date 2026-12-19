package app.aaps.pump.tandem.common.driver.connector.response

import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse.BasalStatusIcon
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.MalfunctionBitmaskStatusResponse
import org.junit.jupiter.api.Test
import java.math.BigInteger

/** Tests of the logic in the response objects of the connector. */
class ResponseDtoTest {

    private fun mirrorWithBasalIcon(icon: BasalStatusIcon) = HomeScreenMirrorDto().also {
        it.parse(HomeScreenMirrorResponse.buildCargo(0, 0, 0, 0, 0, icon.id(), 0, false, false))
    }

    private fun malfunction(bitmask: Long, matchesAlert: Boolean = false) = MalfunctionStatusDto(matchesAlert).also {
        it.parse(MalfunctionBitmaskStatusResponse.buildCargo(BigInteger.valueOf(bitmask)))
    }

    @Test
    fun `a temp rate icon on the home screen means a TBR runs`() {
        assertThat(mirrorWithBasalIcon(BasalStatusIcon.TEMP_RATE).isTemporaryBasalRunning()).isTrue()
        assertThat(mirrorWithBasalIcon(BasalStatusIcon.ZERO_TEMP_RATE).isTemporaryBasalRunning()).isTrue()
    }

    @Test
    fun `other basal icons mean no TBR runs`() {
        assertThat(mirrorWithBasalIcon(BasalStatusIcon.BASAL).isTemporaryBasalRunning()).isFalse()
        assertThat(mirrorWithBasalIcon(BasalStatusIcon.SUSPEND).isTemporaryBasalRunning()).isFalse()
    }

    @Test
    fun `no malfunction bits give no malfunction and no text`() {
        val status = malfunction(0L)
        assertThat(status.hasMalfunction()).isFalse()
        assertThat(status.errorString).isEmpty()
    }

    @Test
    fun `a malfunction with no parse gives no malfunction`() {
        assertThat(MalfunctionStatusDto().hasMalfunction()).isFalse()
        assertThat(MalfunctionStatusDto().malfunctionMatchesActiveAlertOrAlarm).isFalse()
    }

    @Test
    fun `malfunction bits give the codes and the names in the text`() {
        // Bit 0 is SOFTWARE and bit 3 is SENSOR.
        val status = malfunction(9L, matchesAlert = true)

        assertThat(status.hasMalfunction()).isTrue()
        assertThat(status.malfunctionMatchesActiveAlertOrAlarm).isTrue()
        assertThat(status.errorString).startsWith("9-")
        assertThat(status.errorString).endsWith("(SOFTWARE,SENSOR)")
    }
}
