package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.source.CgmWarmupStatus
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationMapper
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.driver.warmup.G7WarmupClock
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class DexcomG7WarmupMapperTest {

    @Test
    fun `WARMING maps to active WARMING with fields passed through`() {
        val out = DexcomG7WarmupMapper.toCgmWarmupStatus(
            G7WarmupState(
                phase = G7WarmupState.Phase.WARMING,
                remainingMs = 1_684_000L,
                endsAtEpochMs = 42L,
                message = "warming",
            ),
        )
        assertThat(out).isNotNull()
        assertThat(out!!.active).isTrue()
        assertThat(out.phase).isEqualTo(CgmWarmupStatus.Phase.WARMING)
        assertThat(out.remainingMs).isEqualTo(1_684_000L)
        assertThat(out.endsAtEpochMs).isEqualTo(42L)
        // Nominal total supplied only for WARMING → determinate warm-up ring.
        assertThat(out.totalMs).isEqualTo(G7WarmupClock.DEFAULT_WARMUP_MS)
    }

    @Test
    fun `CONNECTING RECONNECTING PAIRING map to active with same phase`() {
        val cases = mapOf(
            G7WarmupState.Phase.CONNECTING to CgmWarmupStatus.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING to CgmWarmupStatus.Phase.RECONNECTING,
            G7WarmupState.Phase.PAIRING to CgmWarmupStatus.Phase.PAIRING,
        )
        cases.forEach { (inPhase, outPhase) ->
            val out = DexcomG7WarmupMapper.toCgmWarmupStatus(G7WarmupState(phase = inPhase))
            assertThat(out).isNotNull()
            assertThat(out!!.active).isTrue()
            assertThat(out.phase).isEqualTo(outPhase)
            // Pre-warm-up phases have no countdown total → indeterminate ring.
            assertThat(out.totalMs).isNull()
        }
    }

    @Test
    fun `a reconnect that still carries the warm-up deadline keeps a determinate ring`() {
        val out = DexcomG7WarmupMapper.toCgmWarmupStatus(
            G7WarmupState(
                phase = G7WarmupState.Phase.RECONNECTING,
                endsAtEpochMs = 1_700_000_000_000L,
                message = "waiting_for_adv",
            ),
        )
        assertThat(out).isNotNull()
        assertThat(out!!.phase).isEqualTo(CgmWarmupStatus.Phase.RECONNECTING)
        assertThat(out.endsAtEpochMs).isEqualTo(1_700_000_000_000L)
        // Duty-cycle reconnect during warm-up must not blank the warm-up ring.
        assertThat(out.totalMs).isEqualTo(G7WarmupClock.DEFAULT_WARMUP_MS)
    }

    @Test
    fun `terminal and idle phases map to null`() {
        listOf(
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.FAILED,
        ).forEach { phase ->
            assertThat(DexcomG7WarmupMapper.toCgmWarmupStatus(G7WarmupState(phase = phase)))
                .isNull()
        }
    }

    @Test
    fun `null countdown fields are preserved on active status`() {
        val out = DexcomG7WarmupMapper.toCgmWarmupStatus(
            G7WarmupState(phase = G7WarmupState.Phase.WARMING),
        )
        assertThat(out).isNotNull()
        assertThat(out!!.remainingMs).isNull()
        assertThat(out.endsAtEpochMs).isNull()
    }

    @Test
    fun `WARMING for a sensor problem is no warm-up and maps to null`() {
        // The driver line of a temporary sensor issue: the overview showed "Warm-up: Waiting" for it
        listOf(
            G7CalibrationState.Errors,
            G7CalibrationState.ExcessNoise,
            G7CalibrationState.NeedsFirstCalibration,
            G7CalibrationState.Unknown,
            G7CalibrationState.Other
        ).forEach { calibration ->
            val out = DexcomG7WarmupMapper.toCgmWarmupStatus(G7CalibrationMapper.toWarmupState(calibration, nowMs = 1_000L))
            assertThat(out).isNull()
        }
    }

    @Test
    fun `WARMING of a sensor in its warm-up stays a warm-up`() {
        listOf(G7CalibrationState.WarmingUp, G7CalibrationState.SensorStarted).forEach { calibration ->
            val out = DexcomG7WarmupMapper.toCgmWarmupStatus(
                G7CalibrationMapper.toWarmupState(calibration, nowMs = 1_000L, sessionAgeSeconds = 600)
            )
            assertThat(out).isNotNull()
            assertThat(out!!.phase).isEqualTo(CgmWarmupStatus.Phase.WARMING)
            assertThat(out.endsAtEpochMs).isEqualTo(1_000L + G7WarmupClock.DEFAULT_WARMUP_MS - 600_000L)
        }
    }
}
