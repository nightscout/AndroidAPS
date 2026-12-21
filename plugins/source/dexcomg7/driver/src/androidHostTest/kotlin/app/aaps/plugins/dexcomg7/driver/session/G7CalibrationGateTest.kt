package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.session.G7CalibrationGate.Refusal
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class G7CalibrationGateTest {

    private val now = 1_700_000_000_000L

    private fun reading(ageMs: Long = 60_000L, rate: Double? = 0.5) =
        G7GlucoseSample(mgdl = 120.0, timestampMs = now - ageMs, trendSlopeMgdlPerMin = rate)

    private fun check(
        glucose: Int = 120,
        bloodAgoMs: Long = 60_000L,
        phase: G7WarmupState.Phase = G7WarmupState.Phase.READY,
        last: G7GlucoseSample? = reading(),
    ) = G7CalibrationGate.check(glucose, now - bloodAgoMs, now, phase, last)

    @Test
    fun `a stable sensor with a fresh reading takes the value`() {
        assertThat(check()).isNull()
    }

    @Test
    fun `the gap between two radio windows is not a reason to refuse`() {
        assertThat(check(phase = G7WarmupState.Phase.RECONNECTING)).isNull()
        assertThat(check(phase = G7WarmupState.Phase.CONNECTING)).isNull()
    }

    @Test
    fun `values outside 40 to 400 are refused`() {
        assertThat(check(glucose = 39)).isEqualTo(Refusal.OUT_OF_RANGE)
        assertThat(check(glucose = 401)).isEqualTo(Refusal.OUT_OF_RANGE)
        assertThat(check(glucose = 40)).isNull()
        assertThat(check(glucose = 400)).isNull()
    }

    @Test
    fun `blood older than one hour or in the future is refused`() {
        assertThat(check(bloodAgoMs = 61L * 60_000L)).isEqualTo(Refusal.TOO_OLD)
        assertThat(check(bloodAgoMs = -60_000L)).isEqualTo(Refusal.TOO_OLD)
    }

    @Test
    fun `a warming or failed sensor is refused`() {
        assertThat(check(phase = G7WarmupState.Phase.WARMING)).isEqualTo(Refusal.NOT_READY)
        assertThat(check(phase = G7WarmupState.Phase.FAILED)).isEqualTo(Refusal.NOT_READY)
    }

    @Test
    fun `no recent reading is refused`() {
        assertThat(check(last = null)).isEqualTo(Refusal.NO_RECENT_READING)
        assertThat(check(last = reading(ageMs = G7CalibrationGate.RECENT_READING_MS + 1))).isEqualTo(Refusal.NO_RECENT_READING)
    }

    @Test
    fun `glucose changing faster than 2 per minute is refused in both directions`() {
        assertThat(check(last = reading(rate = 2.1))).isEqualTo(Refusal.CHANGING_TOO_FAST)
        assertThat(check(last = reading(rate = -2.1))).isEqualTo(Refusal.CHANGING_TOO_FAST)
        assertThat(check(last = reading(rate = 2.0))).isNull()
    }

    @Test
    fun `a reading without a trend is refused`() {
        assertThat(check(last = reading(rate = null))).isEqualTo(Refusal.RATE_UNKNOWN)
    }
}
