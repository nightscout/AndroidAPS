package app.aaps.plugins.dexcomoneplus.parse

import app.aaps.plugins.dexcomoneplus.OnePlusWarmupState
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class OnePlusCalibrationMapperTest {

    @Test
    fun `ok maps to READY`() {
        val s = OnePlusCalibrationMapper.toWarmupState(OnePlusCalibrationState.Ok)
        assertThat(s.phase).isEqualTo(OnePlusWarmupState.Phase.READY)
    }

    @Test
    fun `warmingUp maps to WARMING`() {
        val s = OnePlusCalibrationMapper.toWarmupState(OnePlusCalibrationState.WarmingUp)
        assertThat(s.phase).isEqualTo(OnePlusWarmupState.Phase.WARMING)
    }

    @Test
    fun `failed maps to FAILED`() {
        val s = OnePlusCalibrationMapper.toWarmupState(OnePlusCalibrationState.SensorFailed)
        assertThat(s.phase).isEqualTo(OnePlusWarmupState.Phase.FAILED)
    }

    @Test
    fun `every number of the xDrip list has a name`() {
        ((0x00..0x1e) + listOf(0xC1, 0xC2, 0xC3)).forEach { raw ->
            assertThat(OnePlusCalibrationState.parse(raw)).isNotEqualTo(OnePlusCalibrationState.Other)
            assertThat(OnePlusCalibrationState.parse(raw).value).isEqualTo(raw)
        }
        assertThat(OnePlusCalibrationState.parse(0x1f)).isEqualTo(OnePlusCalibrationState.Other)
    }

    @Test
    fun `the failed states are the ones xDrip takes as failed`() {
        val failed = OnePlusCalibrationState.entries.filter { it.sensorFailed() }.map { it.value }
        assertThat(failed).containsExactly(0x0b, 0x0c, 0x10, 0x13, 0x14, 0x15, 0x16, 0x19, 0x1b, 0x1c, 0x1d)
    }

    // The two states of the field report on AAPS PR 5431: xDrip "Sensor Failed 7" and "Sensor Failed 8".
    @Test
    fun `a failed sensor is FAILED and not a warm-up`() {
        listOf(0x19, 0x1b).forEach { raw ->
            val s = OnePlusCalibrationMapper.toWarmupState(OnePlusCalibrationState.parse(raw), stateCode = raw)
            assertThat(s.phase).isEqualTo(OnePlusWarmupState.Phase.FAILED)
            assertThat(s.sensorStateCode).isEqualTo(raw)
        }
    }

    @Test
    fun `a session that is over is FAILED but not a sensor failure`() {
        listOf(0x0f, 0x18, 0x1a, 0xC2).forEach { raw ->
            val state = OnePlusCalibrationState.parse(raw)
            assertThat(state.sessionOver()).isTrue()
            assertThat(state.sensorFailed()).isFalse()
            assertThat(OnePlusCalibrationMapper.toWarmupState(state).phase).isEqualTo(OnePlusWarmupState.Phase.FAILED)
        }
    }

    // The driver keeps asking: a state wrongly taken as final would give up on a sensor that comes back.
    @Test
    fun `a problem that is not final keeps the driver asking and keeps its number`() {
        listOf(0x03, 0x08, 0x09, 0x0a, 0x0d, 0x0e, 0x11, 0x12, 0x17, 0x1e, 0x1f, 0x7f).forEach { raw ->
            val state = OnePlusCalibrationState.parse(raw)
            assertThat(state.reportsProblem()).isTrue()
            assertThat(state.failed()).isFalse()
            val s = OnePlusCalibrationMapper.toWarmupState(state, stateCode = raw)
            assertThat(s.phase).isEqualTo(OnePlusWarmupState.Phase.WARMING)
            assertThat(s.sensorStateCode).isEqualTo(raw)
        }
    }

    @Test
    fun `a warm-up and a usable state are no problem`() {
        listOf(OnePlusCalibrationState.WarmingUp, OnePlusCalibrationState.SensorStarted, OnePlusCalibrationState.Ok, OnePlusCalibrationState.NeedsCalibration)
            .forEach { state ->
                assertThat(state.reportsProblem()).isFalse()
                assertThat(state.failed()).isFalse()
            }
    }

    @Test
    fun `a driver line stands for the state it names, else for the kept state byte`() {
        val named = OnePlusWarmupState(phase = OnePlusWarmupState.Phase.FAILED, message = "SensorFailed7", sensorStateCode = 0x19)
        assertThat(OnePlusCalibrationState.of(named)).isEqualTo(OnePlusCalibrationState.SensorFailed7)

        // Between two radio windows the line is about the link, and only the byte is left.
        val kept = OnePlusWarmupState(
            phase = OnePlusWarmupState.Phase.RECONNECTING,
            message = "waiting_for_next_adv",
            sensorStateCode = 0x12,
        )
        assertThat(OnePlusCalibrationState.of(kept)).isEqualTo(OnePlusCalibrationState.Errors)

        val unknownByte = OnePlusWarmupState(phase = OnePlusWarmupState.Phase.RECONNECTING, sensorStateCode = 0x1f)
        assertThat(OnePlusCalibrationState.of(unknownByte)).isEqualTo(OnePlusCalibrationState.Other)

        val linkOnly = OnePlusWarmupState(phase = OnePlusWarmupState.Phase.CONNECTING, message = "connecting")
        assertThat(OnePlusCalibrationState.of(linkOnly)).isNull()
    }

    @Test
    fun `a 15-day sensor counts its warm-up from its own length`() {
        // 40 min into a 62 min warm-up: past the 30 min default, still 22 min to go.
        val s = OnePlusCalibrationMapper.toWarmupState(
            state = OnePlusCalibrationState.WarmingUp,
            nowMs = 1_000_000L,
            sessionAgeSeconds = 40 * 60,
            warmupMs = 62L * 60_000L,
        )
        assertThat(s.phase).isEqualTo(OnePlusWarmupState.Phase.WARMING)
        assertThat(s.remainingMs).isEqualTo(22L * 60_000L)
        assertThat(s.endsAtEpochMs).isEqualTo(1_000_000L + 22L * 60_000L)
    }
}
