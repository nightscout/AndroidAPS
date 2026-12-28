package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.source.CgmWarmup
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationMapper
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.driver.warmup.G7WarmupClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DexcomG7WarmupMapperTest {

    @Test
    fun `WARMING is a warm-up the sensor told of - with its end`() {
        val out = DexcomG7WarmupMapper.toCgmWarmup(
            G7WarmupState(
                phase = G7WarmupState.Phase.WARMING,
                remainingMs = 1_684_000L,
                endsAtEpochMs = 42L,
                message = "warming",
            ),
        )
        assertEquals(CgmWarmup(endsAtMs = 42L, totalMs = G7WarmupClock.DEFAULT_WARMUP_MS, saidBySensor = true), out)
        // The end has passed and the sensor has not said that it is ready: it still warms up.
        assertFalse(out!!.isOver(nowMs = 43L))
    }

    private val phonePhases = listOf(G7WarmupState.Phase.CONNECTING, G7WarmupState.Phase.RECONNECTING, G7WarmupState.Phase.PAIRING)

    @Test
    fun `a connection step of the phone without a warm-up end is no warm-up`() {
        phonePhases.forEach { assertNull(DexcomG7WarmupMapper.toCgmWarmup(G7WarmupState(phase = it)), "$it") }
    }

    /** The sensor talks every few minutes. Between two messages the row must stay, but only until the end it told. */
    @Test
    fun `a connection step that still carries the warm-up end is a warm-up until then`() {
        val end = 1_700_000_000_000L
        phonePhases.forEach { phase ->
            val out = DexcomG7WarmupMapper.toCgmWarmup(G7WarmupState(phase = phase, endsAtEpochMs = end, message = "waiting_for_adv"))
            assertEquals(CgmWarmup(endsAtMs = end, totalMs = G7WarmupClock.DEFAULT_WARMUP_MS, saidBySensor = false), out, "$phase")
            assertFalse(out!!.isOver(nowMs = end - 1L), "$phase")
            assertTrue(out.isOver(nowMs = end), "$phase")
        }
    }

    @Test
    fun `terminal and idle phases map to null`() {
        listOf(
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.FAILED,
        ).forEach { phase ->
            assertNull(DexcomG7WarmupMapper.toCgmWarmup(G7WarmupState(phase = phase)))
        }
    }

    @Test
    fun `WARMING without an end is a warm-up with an unknown end`() {
        val out = DexcomG7WarmupMapper.toCgmWarmup(G7WarmupState(phase = G7WarmupState.Phase.WARMING))
        assertNotNull(out)
        assertNull(out.endsAtMs)
        assertFalse(out.isOver(nowMs = 1_700_000_000_000L))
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
            val out = DexcomG7WarmupMapper.toCgmWarmup(G7CalibrationMapper.toWarmupState(calibration, nowMs = 1_000L))
            assertNull(out)
        }
    }

    @Test
    fun `WARMING of a sensor in its warm-up stays a warm-up`() {
        listOf(G7CalibrationState.WarmingUp, G7CalibrationState.SensorStarted).forEach { calibration ->
            val out = DexcomG7WarmupMapper.toCgmWarmup(
                G7CalibrationMapper.toWarmupState(calibration, nowMs = 1_000L, sessionAgeSeconds = 600)
            )
            assertNotNull(out)
            assertTrue(out.saidBySensor)
            assertEquals(1_000L + G7WarmupClock.DEFAULT_WARMUP_MS - 600_000L, out.endsAtMs)
        }
    }
}
