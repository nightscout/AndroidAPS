package app.aaps.plugins.source.libre2

import app.aaps.plugins.source.libre2.Libre2StoringSensor.Companion.SWITCH_AFTER_MS
import app.aaps.plugins.source.libre2.Libre2StoringSensor.Decision
import app.aaps.plugins.source.libre2.decoding.SENSOR_EPOCH_SECONDS
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2StoringSensorTest {

    private val now = Libre2Readings.startMillis(500_000_000L) + 3 * 24 * 60 * 60_000L

    private fun sensor(serial: String, uid: Byte, state: Int = 3, pairingLostAt: Long = 0, startDaysAgo: Int = 3) = Libre2Sensor(
        uid = byteArrayOf(uid), info = byteArrayOf(0), generation = 1, serial = serial,
        start = (now / 1000 - SENSOR_EPOCH_SECONDS) - startDaysAgo * 24 * 60 * 60L,
        address = "00:11:22:33:44:5$uid", sensorState = state, pairingLostAt = pairingLostAt
    )

    private val old = sensor("OLD", 1, startDaysAgo = 13)
    private val new = sensor("NEW", 2, startDaysAgo = 0)

    /** Decides for a sensor with a good value, and switches as the manager does after the write. */
    private fun Libre2StoringSensor.take(candidate: Libre2Sensor, sensors: List<Libre2Sensor>, at: Long, from: Long = 0L): Decision =
        decide(candidate, sensors, at, hasGoodValue = true).also { if (it is Decision.Switch) switchTo(candidate.serial, from, at) }

    @Test
    fun theFirstSensorTakesOver() {
        val choice = Libre2StoringSensor(null, emptyMap(), 0L, now)
        assertThat(choice.take(old, listOf(old), now)).isEqualTo(Decision.Switch(null))
        assertThat(choice.take(old, listOf(old), now + 60_000)).isEqualTo(Decision.Store)
    }

    @Test
    fun aSecondSensorDoesNotStoreWhileTheFirstSends() {
        val choice = Libre2StoringSensor("OLD", emptyMap(), 0L, now)
        repeat(30) { minute ->
            val t = now + minute * 60_000L
            choice.onGoodValue("OLD", t)
            choice.onGoodValue("NEW", t)
            assertThat(choice.take(new, listOf(old, new), t)).isEqualTo(Decision.NotStoring("OLD"))
            assertThat(choice.take(old, listOf(old, new), t)).isEqualTo(Decision.Store)
        }
    }

    @Test
    fun theNewSensorTakesOverWhenTheOldOneStopsSending() {
        val choice = Libre2StoringSensor("OLD", emptyMap(), 0L, now)
        choice.onGoodValue("OLD", now)
        assertThat(choice.take(new, listOf(old, new), now + SWITCH_AFTER_MS)).isEqualTo(Decision.NotStoring("OLD"))
        assertThat(choice.take(new, listOf(old, new), now + SWITCH_AFTER_MS + 1)).isEqualTo(Decision.Switch("OLD"))
        // And the old one does not take it back when it sends again.
        choice.onGoodValue("OLD", now + SWITCH_AFTER_MS + 2)
        assertThat(choice.take(old, listOf(old, new), now + SWITCH_AFTER_MS + 2)).isEqualTo(Decision.NotStoring("NEW"))
    }

    @Test
    fun theNewSensorTakesOverAtOnceWhenTheOldOneEndsFailsOrIsRemoved() {
        for (sensors in listOf(listOf(old.copy(sensorState = 5), new), listOf(old.copy(sensorState = 6), new), listOf(new))) {
            val choice = Libre2StoringSensor("OLD", mapOf("OLD" to now), 0L, now)
            assertThat(choice.take(new, sensors, now)).isEqualTo(Decision.Switch("OLD"))
        }
    }

    @Test
    fun theNewSensorTakesOverWhenTheOldOneLostItsPairing() {
        val choice = Libre2StoringSensor("OLD", mapOf("OLD" to now), 0L, now)
        assertThat(choice.take(new, listOf(old.copy(pairingLostAt = now), new), now)).isEqualTo(Decision.Switch("OLD"))
    }

    @Test
    fun theNewSensorTakesOverWhenTheWearTimeOfTheOldOneIsOver() {
        val worn = old.copy(start = old.start - 3 * 24 * 60 * 60L)
        val choice = Libre2StoringSensor("OLD", mapOf("OLD" to now), 0L, now)
        assertThat(choice.take(new, listOf(worn, new), now)).isEqualTo(Decision.Switch("OLD"))
    }

    @Test
    fun afterARestartTheOldSensorHasTimeToSendAgain() {
        // The last good value of the old sensor is an hour old, because the app was off.
        val startedAt = now
        val choice = Libre2StoringSensor("OLD", mapOf("OLD" to now - 60 * 60_000L), 0L, startedAt)
        assertThat(choice.take(new, listOf(old, new), now + 60_000)).isEqualTo(Decision.NotStoring("OLD"))
        assertThat(choice.take(new, listOf(old, new), startedAt + SWITCH_AFTER_MS + 1)).isEqualTo(Decision.Switch("OLD"))
    }

    @Test
    fun afterAGapOfBothSensorsTheStoringSensorHasTimeToSendAgain() {
        val choice = Libre2StoringSensor("OLD", emptyMap(), 0L, now)
        choice.onGoodValue("OLD", now)
        choice.onGoodValue("NEW", now)
        // The phone loses both sensors for 30 minutes. The frame of the new sensor comes first.
        val back = now + 30 * 60_000L
        choice.onGoodValue("NEW", back)
        assertThat(choice.take(new, listOf(old, new), back)).isEqualTo(Decision.NotStoring("OLD"))
        // The old sensor comes back a minute later and keeps storing.
        choice.onGoodValue("OLD", back + 60_000)
        assertThat(choice.take(old, listOf(old, new), back + 60_000)).isEqualTo(Decision.Store)
        assertThat(choice.take(new, listOf(old, new), back + 60_000)).isEqualTo(Decision.NotStoring("OLD"))
    }

    @Test
    fun afterAGapOfBothSensorsTheOtherTakesOverWhenTheStoringOneDoesNotComeBack() {
        val choice = Libre2StoringSensor("OLD", emptyMap(), 0L, now)
        choice.onGoodValue("OLD", now)
        val back = now + 30 * 60_000L
        choice.onGoodValue("NEW", back)
        assertThat(choice.take(new, listOf(old, new), back + SWITCH_AFTER_MS)).isEqualTo(Decision.NotStoring("OLD"))
        assertThat(choice.take(new, listOf(old, new), back + SWITCH_AFTER_MS + 1)).isEqualTo(Decision.Switch("OLD"))
    }

    @Test
    fun theSensorsDoNotChangeBackAndForthOverManyGaps() {
        val choice = Libre2StoringSensor("OLD", emptyMap(), 0L, now)
        var t = now
        repeat(5) {
            choice.onGoodValue("OLD", t)
            choice.onGoodValue("NEW", t)
            assertThat(choice.take(old, listOf(old, new), t)).isEqualTo(Decision.Store)
            // A gap of both. The other sensor sends first each time.
            t += 20 * 60_000L
            val first = if (it % 2 == 0) "NEW" else "OLD"
            choice.onGoodValue(first, t)
            if (first == "NEW") assertThat(choice.take(new, listOf(old, new), t)).isEqualTo(Decision.NotStoring("OLD"))
            t += 60_000L
        }
        assertThat(choice.serial).isEqualTo("OLD")
    }

    /** A failed database write: the manager does not call switchTo, and the next value decides the same again. */
    @Test
    fun aDecisionAloneChangesNothing() {
        val choice = Libre2StoringSensor("OLD", mapOf("OLD" to now), 7L, now)
        repeat(2) { assertThat(choice.decide(new, listOf(new), now, hasGoodValue = true)).isEqualTo(Decision.Switch("OLD")) }
        assertThat(choice.serial).isEqualTo("OLD")
        assertThat(choice.storingFrom).isEqualTo(7L)
        assertThat(choice.lastGoodValues).doesNotContainKey("NEW")
    }

    @Test
    fun aSensorWithoutAGoodValueDoesNotTakeOver() {
        val choice = Libre2StoringSensor("OLD", mapOf("OLD" to now), 0L, now)
        assertThat(choice.decide(new, listOf(new), now, hasGoodValue = false)).isEqualTo(Decision.NotStoring("OLD"))
        // The very first sensor does: its start is recorded at the first scan.
        assertThat(Libre2StoringSensor(null, emptyMap(), 0L, now).decide(new, listOf(new), now, hasGoodValue = false)).isEqualTo(Decision.Switch(null))
    }

    @Test
    fun theCutIsKeptUntilTheNextSwitch() {
        val choice = Libre2StoringSensor("OLD", mapOf("OLD" to now), 0L, now)
        assertThat(choice.take(new, listOf(new), now, from = now - 5_000)).isEqualTo(Decision.Switch("OLD"))
        assertThat(choice.storingFrom).isEqualTo(now - 5_000)
        assertThat(choice.take(new, listOf(new), now + 60_000)).isEqualTo(Decision.Store)
        assertThat(choice.storingFrom).isEqualTo(now - 5_000)
    }
}
