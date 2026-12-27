package app.aaps.plugins.source.libre2.alerts

import app.aaps.plugins.source.libre2.Libre2Expiry
import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.Libre2StoringSensor
import kotlin.test.Test
import kotlin.test.assertEquals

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
        assertEquals(emptyList(), kinds(listOf(running)))
    }

    @Test
    fun badValuesGiveASensorErrorFromTheFirstBadTime() {
        val wanted = Libre2AlertRules.wanted(listOf(sensor("0M0123ABCD", errorSince = now - 3 * minute)), emptyMap(), now)
        assertEquals(listOf(Libre2AlertKind.SENSOR_ERROR), wanted.map { it.kind })
        assertEquals(now - 3 * minute, wanted.single().raisedAt)
        assertEquals("libre2.libre2_alert_sensor_error:***BCD", wanted.single().key)
    }

    @Test
    fun aFailedSensorGivesASensorError() {
        // The manager gives a failed sensor its error start (Libre2Sensor.withErrorStart), so the start is kept.
        val failed = sensor("A", state = Libre2AlertRules.SENSOR_FAILURE).withErrorStart(now - hour)
        assertEquals(listOf(Libre2AlertKind.SENSOR_ERROR to "A"), kinds(listOf(failed)))
        assertEquals(now - hour, Libre2AlertRules.wanted(listOf(failed), emptyMap(), now + hour).single().raisedAt)
        // A start that is there already is kept.
        assertEquals(now - hour, failed.withErrorStart(now).errorSince)
    }

    @Test
    fun aRefusedLinkGivesPairingLost() {
        assertEquals(listOf(Libre2AlertKind.PAIRING_LOST to "A"), kinds(listOf(sensor("A", pairingLostAt = now - minute))))
    }

    @Test
    fun noErrorWhileAnotherSensorSends() {
        val broken = sensor("A", errorSince = now - hour, pairingLostAt = now - hour)
        val other = sensor("B", start = running.start + 3 * 24 * 3600)
        assertEquals(emptyList(), kinds(listOf(broken, other), mapOf("B" to now - minute)))
        // A sensor that has not sent for longer does not count.
        assertEquals(listOf(
            Libre2AlertKind.SENSOR_ERROR to "A", Libre2AlertKind.PAIRING_LOST to "A"
        ), kinds(listOf(broken, other), mapOf("B" to now - Libre2Expiry.RECENT_VALUE_MS)))
    }

    /** The user has put on the next sensor, and it warms up: there is nothing more to do for the old one. */
    @Test
    fun noErrorWhenANewerSensorIsPaired() {
        val broken = sensor("A", errorSince = now - hour, pairingLostAt = now - hour)
        val next = sensor("B", start = running.start + 3 * 24 * 3600, state = 2).copy(address = "00:11:22:33:44:55")
        assertEquals(emptyList(), kinds(listOf(broken, next)))
        // Not when the next one cannot give values, or when it is the older one.
        assertEquals(2, kinds(listOf(broken, next.copy(address = null))).size)
        assertEquals(2, kinds(listOf(broken, next.copy(sensorState = 5))).size)
        assertEquals(2, kinds(listOf(broken, next.copy(start = running.start - 3600))).size)
    }

    @Test
    fun theLastHourGivesEndingAndTheEndGivesEnded() {
        assertEquals(listOf(Libre2AlertKind.SENSOR_ENDING to "A"), kinds(listOf(running), at = end - hour))
        assertEquals(listOf(Libre2AlertKind.SENSOR_ENDED to "A"), kinds(listOf(running), at = end))
    }

    /** A warning while values come, and "ended" when they stop. Each keeps its start. */
    @Test
    fun pastItsWearTimeTheSensorWarnsUntilTheValuesStop() {
        val sending = running.copy(address = "00:11:22:33:44:55")
        val overtime = Libre2AlertRules.wanted(listOf(sending), mapOf("A" to end + hour), end + hour).single()
        assertEquals(Libre2AlertKind.SENSOR_OVERTIME, overtime.kind)
        assertEquals(end, overtime.raisedAt)
        assertEquals(sending.linkEndMillis(), overtime.endMillis)

        val ended = Libre2AlertRules.wanted(listOf(sending), mapOf("A" to end + hour), end + 2 * hour).single()
        assertEquals(Libre2AlertKind.SENSOR_ENDED, ended.kind)
        assertEquals(end + hour + Libre2StoringSensor.SWITCH_AFTER_MS, ended.raisedAt)
    }

    /** The user has put on the next sensor already: also a sensor past its wear time has nothing more to say. */
    @Test
    fun noOvertimeWhenANewerSensorIsKnown() {
        val sending = running.copy(address = "00:11:22:33:44:55")
        val next = sensor("B", start = running.start + 3 * 24 * 3600, state = 2).copy(address = "00:11:22:33:44:66")
        assertEquals(emptyList(), kinds(listOf(sending, next), mapOf("A" to end + hour), at = end + hour))
    }

    /** An ended sensor gives no more values: its "ended" alert says what to do, the error would only add noise. */
    @Test
    fun anEndedSensorHasNoErrorOrPairingAlert() {
        assertEquals(listOf(Libre2AlertKind.SENSOR_ENDED to "A"), kinds(listOf(sensor("A", errorSince = end - minute, pairingLostAt = end - minute)), at = end))
    }

    @Test
    fun theEndingAlertKeepsItsTimes() {
        val ending = Libre2AlertRules.wanted(listOf(running), emptyMap(), end - minute).single()
        assertEquals(end - Libre2Expiry.WARN_BEFORE_MS, ending.raisedAt)
        assertEquals(end, ending.endMillis)
    }
}
