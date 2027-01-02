package app.aaps.pump.tandem.common.data

import app.aaps.pump.tandem.common.util.minusSeconds
import app.aaps.pump.tandem.common.util.plusMinutes
import app.aaps.pump.tandem.common.util.plusSeconds
import com.google.common.truth.Truth.assertThat
import kotlinx.datetime.LocalDateTime
import org.junit.jupiter.api.Test

internal class PumpTimeDifferenceDtoTest {

    // The sign says which way the pump is off. secondsBetween(local, pump) is positive when the pump
    // runs AHEAD of the phone - getting this backwards would move a correction the wrong way.
    @Test fun `a pump running ahead gives a positive difference`() {
        val local = LocalDateTime(2026, 9, 14, 12, 0, 0)

        val dto = PumpTimeDifferenceDto(localDeviceTime = local, pumpTime = local.plusSeconds(90))

        assertThat(dto.timeDifference).isEqualTo(90)
    }

    @Test fun `a pump running behind gives a negative difference`() {
        val local = LocalDateTime(2026, 9, 14, 12, 0, 0)

        val dto = PumpTimeDifferenceDto(localDeviceTime = local, pumpTime = local.minusSeconds(45))

        assertThat(dto.timeDifference).isEqualTo(-45)
    }

    @Test fun `clocks in step give no difference`() {
        val local = LocalDateTime(2026, 9, 14, 12, 0, 0)

        assertThat(PumpTimeDifferenceDto(local, local).timeDifference).isEqualTo(0)
    }

    // The difference is computed in init, so it is right before anyone calls calculateDifference().
    @Test fun `the difference is available without calling calculate first`() {
        val local = LocalDateTime(2026, 9, 14, 12, 0, 0)
        val dto = PumpTimeDifferenceDto(local, local.plusMinutes(2))

        assertThat(dto.timeDifference).isEqualTo(120)

        dto.calculateDifference()

        assertThat(dto.timeDifference).isEqualTo(120)
    }
}
