package app.aaps.pump.tandem.common.driver.connector.response

import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse.BasalStatusIcon
import org.junit.jupiter.api.Test

/** Tests of the logic in the response objects of the connector. */
class ResponseDtoTest {

    private fun mirrorWithBasalIcon(icon: BasalStatusIcon) = HomeScreenMirrorDto().also {
        it.parse(HomeScreenMirrorResponse.buildCargo(0, 0, 0, 0, 0, icon.id(), 0, false, false))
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
    fun `a malfunction has a code`() {
        assertThat(MalfunctionStatusDto(null).hasMalfunction()).isFalse()
        assertThat(MalfunctionStatusDto("12-0x2071").hasMalfunction()).isTrue()
    }
}
