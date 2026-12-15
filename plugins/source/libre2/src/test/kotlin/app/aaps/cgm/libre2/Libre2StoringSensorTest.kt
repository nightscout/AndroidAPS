package app.aaps.cgm.libre2

import app.aaps.cgm.libre2.Libre2StoringSensor.Companion.SWITCH_AFTER_MS
import app.aaps.cgm.libre2.Libre2StoringSensor.Decision
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2StoringSensorTest {

    private val now = Libre2Readings.startMillis(500_000_000L) + 3 * 24 * 60 * 60_000L

    private fun sensor(serial: String, uid: Byte, state: Int = 3, pairingLostAt: Long = 0, startDaysAgo: Int = 3) = Libre2Sensor(
        uid = byteArrayOf(uid), info = byteArrayOf(0), generation = 1, serial = serial,
        start = (now / 1000 - Libre2Readings.BASE_SECS) - startDaysAgo * 24 * 60 * 60L,
        address = "00:11:22:33:44:5$uid", sensorState = state, pairingLostAt = pairingLostAt
    )

    private val old = sensor("OLD", 1, startDaysAgo = 13)
    private val new = sensor("NEW", 2, startDaysAgo = 0)

    @Test
    fun theFirstSensorTakesOver() {
        val choice = Libre2StoringSensor(null, emptyMap(), now)
        assertThat(choice.decide(old, listOf(old), now)).isEqualTo(Decision.Switch(null))
        assertThat(choice.decide(old, listOf(old), now + 60_000)).isEqualTo(Decision.Store)
    }

    @Test
    fun aSecondSensorDoesNotStoreWhileTheFirstSends() {
        val choice = Libre2StoringSensor("OLD", emptyMap(), now)
        repeat(30) { minute ->
            val t = now + minute * 60_000L
            choice.onGoodValue("OLD", t)
            choice.onGoodValue("NEW", t)
            assertThat(choice.decide(new, listOf(old, new), t)).isEqualTo(Decision.NotStoring("OLD"))
            assertThat(choice.decide(old, listOf(old, new), t)).isEqualTo(Decision.Store)
        }
    }

    @Test
    fun theNewSensorTakesOverWhenTheOldOneStopsSending() {
        val choice = Libre2StoringSensor("OLD", emptyMap(), now)
        choice.onGoodValue("OLD", now)
        assertThat(choice.decide(new, listOf(old, new), now + SWITCH_AFTER_MS)).isEqualTo(Decision.NotStoring("OLD"))
        assertThat(choice.decide(new, listOf(old, new), now + SWITCH_AFTER_MS + 1)).isEqualTo(Decision.Switch("OLD"))
        // And the old one does not take it back when it sends again.
        choice.onGoodValue("OLD", now + SWITCH_AFTER_MS + 2)
        assertThat(choice.decide(old, listOf(old, new), now + SWITCH_AFTER_MS + 2)).isEqualTo(Decision.NotStoring("NEW"))
    }

    @Test
    fun theNewSensorTakesOverAtOnceWhenTheOldOneEndsFailsOrIsRemoved() {
        for (sensors in listOf(listOf(old.copy(sensorState = 5), new), listOf(old.copy(sensorState = 6), new), listOf(new))) {
            val choice = Libre2StoringSensor("OLD", mapOf("OLD" to now), now)
            assertThat(choice.decide(new, sensors, now)).isEqualTo(Decision.Switch("OLD"))
        }
    }

    @Test
    fun theNewSensorTakesOverWhenTheOldOneLostItsPairing() {
        val choice = Libre2StoringSensor("OLD", mapOf("OLD" to now), now)
        assertThat(choice.decide(new, listOf(old.copy(pairingLostAt = now), new), now)).isEqualTo(Decision.Switch("OLD"))
    }

    @Test
    fun theNewSensorTakesOverWhenTheWearTimeOfTheOldOneIsOver() {
        val worn = old.copy(start = old.start - 3 * 24 * 60 * 60L)
        val choice = Libre2StoringSensor("OLD", mapOf("OLD" to now), now)
        assertThat(choice.decide(new, listOf(worn, new), now)).isEqualTo(Decision.Switch("OLD"))
    }

    @Test
    fun afterARestartTheOldSensorHasTimeToSendAgain() {
        // The last good value of the old sensor is an hour old, because the app was off.
        val startedAt = now
        val choice = Libre2StoringSensor("OLD", mapOf("OLD" to now - 60 * 60_000L), startedAt)
        assertThat(choice.decide(new, listOf(old, new), now + 60_000)).isEqualTo(Decision.NotStoring("OLD"))
        assertThat(choice.decide(new, listOf(old, new), startedAt + SWITCH_AFTER_MS + 1)).isEqualTo(Decision.Switch("OLD"))
    }
}
