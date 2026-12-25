package app.aaps.plugins.dexcomg7.driver.parse

import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class G7CalibrationMapperTest {

    @Test
    fun `ok maps to READY`() {
        val s = G7CalibrationMapper.toWarmupState(G7CalibrationState.Ok)
        assertEquals(G7WarmupState.Phase.READY, s.phase)
    }

    @Test
    fun `warmingUp maps to WARMING`() {
        val s = G7CalibrationMapper.toWarmupState(G7CalibrationState.WarmingUp)
        assertEquals(G7WarmupState.Phase.WARMING, s.phase)
    }

    @Test
    fun `failed maps to FAILED`() {
        val s = G7CalibrationMapper.toWarmupState(G7CalibrationState.SensorFailed)
        assertEquals(G7WarmupState.Phase.FAILED, s.phase)
    }

    @Test
    fun `every number of the xDrip list has a name`() {
        ((0x00..0x1e) + listOf(0xC1, 0xC2, 0xC3)).forEach { raw ->
            assertNotEquals(G7CalibrationState.Other, G7CalibrationState.parse(raw))
            assertEquals(raw, G7CalibrationState.parse(raw).value)
        }
        assertEquals(G7CalibrationState.Other, G7CalibrationState.parse(0x1f))
    }

    @Test
    fun `the failed states are the ones xDrip takes as failed`() {
        val failed = G7CalibrationState.entries.filter { it.sensorFailed() }.map { it.value }
        assertEquals(listOf(0x0b, 0x0c, 0x10, 0x13, 0x14, 0x15, 0x16, 0x19, 0x1b, 0x1c, 0x1d), failed.sorted())
    }

    // The two states of the field report on AAPS PR 5431: xDrip "Sensor Failed 7" and "Sensor Failed 8".
    @Test
    fun `a failed sensor is FAILED and not a warm-up`() {
        listOf(0x19, 0x1b).forEach { raw ->
            val s = G7CalibrationMapper.toWarmupState(G7CalibrationState.parse(raw), stateCode = raw)
            assertEquals(G7WarmupState.Phase.FAILED, s.phase)
            assertEquals(raw, s.sensorStateCode)
        }
    }

    @Test
    fun `a session that is over is FAILED but not a sensor failure`() {
        listOf(0x0f, 0x18, 0x1a, 0xC2).forEach { raw ->
            val state = G7CalibrationState.parse(raw)
            assertTrue(state.sessionOver())
            assertFalse(state.sensorFailed())
            assertEquals(G7WarmupState.Phase.FAILED, G7CalibrationMapper.toWarmupState(state).phase)
        }
    }

    // The driver keeps asking: a state wrongly taken as final would give up on a sensor that comes back.
    @Test
    fun `a problem that is not final keeps the driver asking and keeps its number`() {
        listOf(0x03, 0x08, 0x09, 0x0a, 0x0d, 0x0e, 0x11, 0x12, 0x17, 0x1e, 0x1f, 0x7f).forEach { raw ->
            val state = G7CalibrationState.parse(raw)
            assertTrue(state.reportsProblem())
            assertFalse(state.failed())
            val s = G7CalibrationMapper.toWarmupState(state, stateCode = raw)
            assertEquals(G7WarmupState.Phase.WARMING, s.phase)
            assertEquals(raw, s.sensorStateCode)
        }
    }

    @Test
    fun `a warm-up and a usable state are no problem`() {
        listOf(G7CalibrationState.WarmingUp, G7CalibrationState.SensorStarted, G7CalibrationState.Ok, G7CalibrationState.NeedsCalibration)
            .forEach { state ->
                assertFalse(state.reportsProblem())
                assertFalse(state.failed())
            }
    }

    @Test
    fun `a driver line stands for the state it names or else for the kept state byte`() {
        val named = G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 0x19)
        assertEquals(G7CalibrationState.SensorFailed7, G7CalibrationState.of(named))

        // Between two radio windows the line is about the link, and only the byte is left.
        val kept = G7WarmupState(
            phase = G7WarmupState.Phase.RECONNECTING,
            message = "waiting_for_next_adv",
            sensorStateCode = 0x12,
        )
        assertEquals(G7CalibrationState.Errors, G7CalibrationState.of(kept))

        val unknownByte = G7WarmupState(phase = G7WarmupState.Phase.RECONNECTING, sensorStateCode = 0x1f)
        assertEquals(G7CalibrationState.Other, G7CalibrationState.of(unknownByte))

        val linkOnly = G7WarmupState(phase = G7WarmupState.Phase.CONNECTING, message = "connecting")
        assertNull(G7CalibrationState.of(linkOnly))
    }

    @Test
    fun `a 15-day sensor counts its warm-up from its own length`() {
        // 40 min into a 62 min warm-up: past the 30 min default, still 22 min to go.
        val s = G7CalibrationMapper.toWarmupState(
            state = G7CalibrationState.WarmingUp,
            nowMs = 1_000_000L,
            sessionAgeSeconds = 40 * 60,
            warmupMs = 62L * 60_000L,
        )
        assertEquals(G7WarmupState.Phase.WARMING, s.phase)
        assertEquals(22L * 60_000L, s.remainingMs)
        assertEquals(1_000_000L + 22L * 60_000L, s.endsAtEpochMs)
    }

    @Test
    fun `a warm-up past its length has no time left and does not count down again`() {
        // The sensor gave 27 min, and it still warms up at 27 min 5 s.
        val s = G7CalibrationMapper.toWarmupState(
            state = G7CalibrationState.WarmingUp,
            nowMs = 1_000_000L,
            sessionAgeSeconds = 27 * 60 + 5,
            warmupMs = 27L * 60_000L,
        )
        assertEquals(G7WarmupState.Phase.WARMING, s.phase)
        assertEquals(0L, s.remainingMs)
        assertEquals(1_000_000L, s.endsAtEpochMs)
    }

    @Test
    fun `a warm-up without a session age counts down the full length`() {
        val s = G7CalibrationMapper.toWarmupState(
            state = G7CalibrationState.WarmingUp,
            nowMs = 1_000_000L,
            warmupMs = 27L * 60_000L,
        )
        assertEquals(G7WarmupState.Phase.WARMING, s.phase)
        assertEquals(1_000_000L + 27L * 60_000L, s.endsAtEpochMs)
    }
}
