package app.aaps.plugins.source.libre2.alerts

import app.aaps.plugins.source.libre2.Libre2Expiry
import app.aaps.plugins.source.libre2.Libre2Sensor
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2AlertRulesTest {

    private val minute = 60_000L
    private val hour = 60 * minute

    private fun sensor(serial: String, start: Long = 1_000L, errorSince: Long = 0, pairingLostAt: Long = 0, state: Int = 3) =
        Libre2Sensor(
            uid = byteArrayOf(serial.hashCode().toByte()), info = ByteArray(6), generation = 1, serial = serial, start = start,
            wearMinutes = 14 * 24 * 60, sensorState = state, errorSince = errorSince, pairingLostAt = pairingLostAt
        )

    private val running = sensor("A")
    private val end = Libre2Expiry.endMillis(running)!!
    private val now = end - 2 * 24 * hour

    private fun kinds(sensors: List<Libre2Sensor>, lastGood: Map<String, Long> = emptyMap(), at: Long = now) =
        Libre2AlertRules.wanted(sensors, lastGood, at).map { it.kind to it.serial }

    @Test
    fun aGoodSensorHasNoAlert() {
        assertThat(kinds(listOf(running))).isEmpty()
    }

    @Test
    fun badValuesGiveASensorErrorFromTheFirstBadTime() {
        val wanted = Libre2AlertRules.wanted(listOf(sensor("A", errorSince = now - 3 * minute)), emptyMap(), now)
        assertThat(wanted.map { it.kind }).containsExactly(Libre2AlertKind.SENSOR_ERROR)
        assertThat(wanted.single().raisedAt).isEqualTo(now - 3 * minute)
        assertThat(wanted.single().key).isEqualTo("libre2.libre2_alert_sensor_error:A")
    }

    @Test
    fun aFailedSensorGivesASensorError() {
        // The manager gives a failed sensor its error start (Libre2Sensor.withErrorStart), so the start is kept.
        val failed = sensor("A", state = Libre2AlertRules.SENSOR_FAILURE).withErrorStart(now - hour)
        assertThat(kinds(listOf(failed))).containsExactly(Libre2AlertKind.SENSOR_ERROR to "A")
        assertThat(Libre2AlertRules.wanted(listOf(failed), emptyMap(), now + hour).single().raisedAt).isEqualTo(now - hour)
        // A start that is there already is kept.
        assertThat(failed.withErrorStart(now).errorSince).isEqualTo(now - hour)
    }

    @Test
    fun aRefusedLinkGivesPairingLost() {
        assertThat(kinds(listOf(sensor("A", pairingLostAt = now - minute)))).containsExactly(Libre2AlertKind.PAIRING_LOST to "A")
    }

    @Test
    fun noErrorWhileAnotherSensorSends() {
        val broken = sensor("A", errorSince = now - hour, pairingLostAt = now - hour)
        val other = sensor("B", start = running.start + 3 * 24 * 3600)
        assertThat(kinds(listOf(broken, other), mapOf("B" to now - minute))).isEmpty()
        // A sensor that has not sent for longer does not count.
        assertThat(kinds(listOf(broken, other), mapOf("B" to now - Libre2Expiry.RECENT_VALUE_MS))).containsExactly(
            Libre2AlertKind.SENSOR_ERROR to "A", Libre2AlertKind.PAIRING_LOST to "A"
        )
    }

    /** The user has put on the next sensor, and it warms up: there is nothing more to do for the old one. */
    @Test
    fun noErrorWhenANewerSensorIsPaired() {
        val broken = sensor("A", errorSince = now - hour, pairingLostAt = now - hour)
        val next = sensor("B", start = running.start + 3 * 24 * 3600, state = 2).copy(address = "00:11:22:33:44:55")
        assertThat(kinds(listOf(broken, next))).isEmpty()
        // Not when the next one cannot give values, or when it is the older one.
        assertThat(kinds(listOf(broken, next.copy(address = null)))).hasSize(2)
        assertThat(kinds(listOf(broken, next.copy(sensorState = 5)))).hasSize(2)
        assertThat(kinds(listOf(broken, next.copy(start = running.start - 3600)))).hasSize(2)
    }

    @Test
    fun theLastHourGivesEndingAndTheEndGivesEnded() {
        assertThat(kinds(listOf(running), at = end - hour)).containsExactly(Libre2AlertKind.SENSOR_ENDING to "A")
        assertThat(kinds(listOf(running), at = end)).containsExactly(Libre2AlertKind.SENSOR_ENDED to "A")
    }

    /** An ended sensor gives no more values: its "ended" alert says what to do, the error would only add noise. */
    @Test
    fun anEndedSensorHasNoErrorOrPairingAlert() {
        assertThat(kinds(listOf(sensor("A", errorSince = end - minute, pairingLostAt = end - minute)), at = end))
            .containsExactly(Libre2AlertKind.SENSOR_ENDED to "A")
    }

    @Test
    fun theEndingAlertKeepsItsTimes() {
        val ending = Libre2AlertRules.wanted(listOf(running), emptyMap(), end - minute).single()
        assertThat(ending.raisedAt).isEqualTo(end - Libre2Expiry.WARN_BEFORE_MS)
        assertThat(ending.endMillis).isEqualTo(end)
    }
}
