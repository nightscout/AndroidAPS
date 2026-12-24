package app.aaps.pump.common.defs

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

internal class PumpDefsTest {

    // ---- TempBasalPair ----------------------------------------------------------------------

    @Test fun `a percent rate prints with a percent sign`() {
        val pair = TempBasalPair(insulinRate = 150.0, isPercent = true, durationMinutes = 30)

        assertThat(pair.toString()).contains("150.0 %")
        assertThat(pair.toString()).contains("duration=30")
    }

    @Test fun `an absolute rate prints with units`() {
        val pair = TempBasalPair(insulinRate = 0.75, isPercent = false, durationMinutes = 60)

        assertThat(pair.toString()).contains("0.75 U")
    }

    @Test fun `the short constructor leaves the start unset`() {
        val pair = TempBasalPair(1.0, false, 30)

        assertThat(pair.start).isNull()
        assertThat(pair.isActive).isFalse()
        assertThat(pair.id).isNull()
    }

    // The init block derives the end from start + duration. `end` is private with no getter, so this
    // pins the part that is observable: supplying a start must not disturb the rest of the state.
    @Test fun `a start time is kept as given`() {
        val pair = TempBasalPair(1.0, false, 30, start = 10_000L)

        assertThat(pair.start).isEqualTo(10_000L)
        assertThat(pair.durationMinutes).isEqualTo(30)
    }

    @Test fun `the start time can be replaced afterwards`() {
        val pair = TempBasalPair(1.0, false, 30)

        pair.setStartTime(5_000L)

        assertThat(pair.start).isEqualTo(5_000L)
    }

    // ---- PumpDriverState --------------------------------------------------------------------

    // Busy and Suspended count as connected: the link is up, the pump is simply not free. A driver
    // reading this to decide whether to reconnect must not treat them as a lost connection.
    @Test fun `connected covers every state where the link is up`() {
        assertThat(PumpDriverState.entries.filter { it.isConnected() })
            .containsExactly(
                PumpDriverState.Connected,
                PumpDriverState.Initialized,
                PumpDriverState.Busy,
                PumpDriverState.Suspended
            )
    }

    // isInitialized is isConnected minus Connected: being reachable is not the same as being set up.
    @Test fun `initialized is narrower than connected and excludes a bare connection`() {
        assertThat(PumpDriverState.entries.filter { it.isInitialized() })
            .containsExactly(
                PumpDriverState.Initialized,
                PumpDriverState.Busy,
                PumpDriverState.Suspended
            )
        assertThat(PumpDriverState.Connected.isInitialized()).isFalse()
    }

    @Test fun `states before and after a session are neither connected nor initialized`() {
        listOf(
            PumpDriverState.NotInitialized,
            PumpDriverState.Connecting,
            PumpDriverState.Disconnecting,
            PumpDriverState.Disconnected
        ).forEach {
            assertThat(it.isConnected()).isFalse()
            assertThat(it.isInitialized()).isFalse()
        }
    }
}
