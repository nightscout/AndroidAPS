package app.aaps.plugins.configuration.configBuilder

import app.aaps.core.interfaces.source.CgmSecondSensor
import app.aaps.core.interfaces.source.CgmSensorState
import app.aaps.core.interfaces.source.CgmWarmup
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** What the clients get of the sensor state, and when a change of it is worth a new doc. */
class SensorStateForClientsTest {

    private val soaking = CgmSecondSensor(
        phase = CgmSecondSensor.Phase.SETTLING, startedAtMs = NOW, readyAtMs = NOW + 720 * MIN, readings = 3,
        lastValueMgdl = 100.0, lastValueAtMs = NOW, switchedByUser = true
    )

    private fun warmup(endsAtMs: Long?, saidBySensor: Boolean = false) = CgmSensorState(warmup = CgmWarmup(endsAtMs, 30 * MIN, saidBySensor))

    private fun same(sent: CgmSecondSensor?, now: CgmSecondSensor?) = isSameForClients(CgmSensorState(secondSensor = sent), CgmSensorState(secondSensor = now))

    /** The master can go offline during the warm-up, so a client must be able to end the row by itself. */
    @Test
    fun aWarmUpWithAKnownEndIsOverAtThatTimeOnAClient() {
        val client = warmup(NOW + 20 * MIN, saidBySensor = true).forClients().warmup!!

        assertThat(client.isOver(NOW)).isFalse()
        assertThat(client.isOver(NOW + 20 * MIN)).isTrue()
    }

    @Test
    fun aWarmUpWithNoKnownEndStaysUntilTheMasterSaysMore() {
        assertThat(warmup(null, saidBySensor = true).forClients().warmup!!.isOver(NOW + 600 * MIN)).isFalse()
    }

    @Test
    fun theOtherPartsAreNotChanged() {
        val state = CgmSensorState(problemSinceMs = NOW, secondSensor = soaking)
        assertThat(state.forClients()).isEqualTo(state)
    }

    /** The G7 counts the end from the time left, so it moves by some seconds with each message. */
    @Test
    fun anEndThatMovesByAFewSecondsIsNoNews() {
        assertThat(isSameForClients(warmup(NOW), warmup(NOW + 40_000L))).isTrue()
        assertThat(isSameForClients(warmup(NOW), warmup(NOW - 40_000L))).isTrue()
        assertThat(isSameForClients(warmup(NOW), warmup(NOW + 5 * MIN))).isFalse()
    }

    @Test
    fun theStartAndTheEndOfEachPartAreNews() {
        val states = listOf(CgmSensorState(), warmup(NOW), warmup(null), CgmSensorState(problemSinceMs = NOW), CgmSensorState(secondSensor = soaking))
        for (sent in states) for (now in states) assertThat(isSameForClients(sent, now)).isEqualTo(sent == now)
    }

    @Test
    fun aNewValueOfTheSecondSensorIsNewsOnlyEveryFifteenMinutes() {
        fun later(minutes: Long) = soaking.copy(readings = 9, lastValueMgdl = 120.0, lastValueAtMs = NOW + minutes * MIN)

        assertThat(same(soaking, later(5))).isTrue()
        assertThat(same(soaking, later(10))).isTrue()
        assertThat(same(soaking, later(15))).isFalse()
    }

    /** It shows that the sensor works. */
    @Test
    fun theFirstValueOfTheSecondSensorIsNewsAtOnce() {
        assertThat(same(soaking.copy(readings = 0, lastValueMgdl = null, lastValueAtMs = null), soaking)).isFalse()
    }

    @Test
    fun everythingElseOfTheSecondSensorIsNewsAtOnce() {
        val value = soaking.copy(lastValueAtMs = NOW + 5 * MIN)
        assertThat(same(soaking, value.copy(phase = CgmSecondSensor.Phase.READY))).isFalse()
        assertThat(same(soaking, value.copy(startedAtMs = NOW - MIN))).isFalse()
        assertThat(same(soaking, value.copy(readyAtMs = NOW))).isFalse()
        assertThat(same(soaking, value.copy(switchedByUser = false))).isFalse()
        // The button of the client comes and goes with it
        assertThat(same(soaking, value.copy(switchOffer = CgmSecondSensor.SwitchOffer.EARLY))).isFalse()
    }

    private companion object {

        const val NOW = 1_700_000_000_000L
        const val MIN = 60_000L
    }
}
