package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.source.CgmWarmupStatus
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationMapper
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.driver.warmup.G7WarmupClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        assertNotNull(out)
        assertTrue(out!!.active)
        assertEquals(CgmWarmupStatus.Phase.WARMING, out.phase)
        assertEquals(1_684_000L, out.remainingMs)
        assertEquals(42L, out.endsAtEpochMs)
        // Nominal total supplied only for WARMING → determinate warm-up ring.
        assertEquals(G7WarmupClock.DEFAULT_WARMUP_MS, out.totalMs)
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
            assertNotNull(out)
            assertTrue(out!!.active)
            assertEquals(outPhase, out.phase)
            // Pre-warm-up phases have no countdown total → indeterminate ring.
            assertNull(out.totalMs)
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
        assertNotNull(out)
        assertEquals(CgmWarmupStatus.Phase.RECONNECTING, out!!.phase)
        assertEquals(1_700_000_000_000L, out.endsAtEpochMs)
        // Duty-cycle reconnect during warm-up must not blank the warm-up ring.
        assertEquals(G7WarmupClock.DEFAULT_WARMUP_MS, out.totalMs)
    }

    @Test
    fun `terminal and idle phases map to null`() {
        listOf(
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.FAILED,
        ).forEach { phase ->
            assertNull(DexcomG7WarmupMapper.toCgmWarmupStatus(G7WarmupState(phase = phase)))
        }
    }

    @Test
    fun `null countdown fields are preserved on active status`() {
        val out = DexcomG7WarmupMapper.toCgmWarmupStatus(
            G7WarmupState(phase = G7WarmupState.Phase.WARMING),
        )
        assertNotNull(out)
        assertNull(out!!.remainingMs)
        assertNull(out.endsAtEpochMs)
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
            assertNull(out)
        }
    }

    @Test
    fun `WARMING of a sensor in its warm-up stays a warm-up`() {
        listOf(G7CalibrationState.WarmingUp, G7CalibrationState.SensorStarted).forEach { calibration ->
            val out = DexcomG7WarmupMapper.toCgmWarmupStatus(
                G7CalibrationMapper.toWarmupState(calibration, nowMs = 1_000L, sessionAgeSeconds = 600)
            )
            assertNotNull(out)
            assertEquals(CgmWarmupStatus.Phase.WARMING, out!!.phase)
            assertEquals(1_000L + G7WarmupClock.DEFAULT_WARMUP_MS - 600_000L, out.endsAtEpochMs)
        }
    }
}
