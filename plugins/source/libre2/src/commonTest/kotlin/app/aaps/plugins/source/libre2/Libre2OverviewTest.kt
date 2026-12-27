package app.aaps.plugins.source.libre2

import app.aaps.core.interfaces.source.CgmSecondSensor.Phase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Libre2OverviewTest {

    private val now = Libre2Readings.startMillis(500_000_000L)

    private fun sensor(serial: String, ageMinutes: Long, state: Int = 3, address: String? = "MAC", errorSince: Long = 0, wearMinutes: Int = 14 * DAY) =
        Libre2Sensor(
            uid = serial.encodeToByteArray(), info = ByteArray(6), generation = 1, serial = serial, start = 500_000_000L - ageMinutes * 60,
            warmupMinutes = 60, wearMinutes = wearMinutes, address = address, sensorState = state, errorSince = errorSince
        )

    private fun overview(vararg sensors: Libre2Sensor, storing: String? = null, lastGood: Map<String, Long> = emptyMap()) =
        libre2Overview(sensors.toList(), emptyMap(), Libre2StoringState(storing, lastGood), now)

    @Test
    fun noSensorShowsNothing() {
        assertEquals(Libre2Overview(), overview())
    }

    @Test
    fun theFirstSensorShowsItsWarmUp() {
        val overview = overview(sensor("A", ageMinutes = 15, state = 2))
        val warmup = overview.state.warmup!!
        assertTrue(warmup.saidBySensor)
        assertEquals(now + 45 * 60_000L, warmup.endsAtMs)
        assertEquals(60 * 60_000L, warmup.totalMs)
        assertEquals(warmup.endsAtMs, overview.nextChangeMs)
        assertNull(overview.state.secondSensor)
        assertNull(overview(sensor("A", ageMinutes = 61)).state.warmup)
    }

    /** Without the word of the sensor only its age tells of the warm-up, so it ends at its time. */
    @Test
    fun aWarmUpKnownFromTheAgeEndsAtItsTime() {
        val warmup = overview(sensor("A", ageMinutes = 15, state = 3)).state.warmup!!
        assertFalse(warmup.saidBySensor)
        assertFalse(warmup.isOver(now))
        assertTrue(warmup.isOver(now + 45 * 60_000L))
    }

    @Test
    fun badValuesOfTheSensorInUseAreAProblem() {
        assertEquals(7, overview(sensor("A", DAY.toLong(), errorSince = 7)).state.problemSinceMs)
        assertNull(overview(sensor("A", DAY.toLong())).state.problemSinceMs)
        // A failed sensor has an alert of its own: it does not pass by itself.
        assertNull(overview(sensor("A", DAY.toLong(), state = 6, errorSince = 7)).state.problemSinceMs)
    }

    @Test
    fun aNewSensorNextToTheOneInUseIsTheSecondSensor() {
        val old = sensor("OLD", ageMinutes = 13L * DAY)
        val warming = overview(old, sensor("NEW", 30, state = 2), storing = "OLD")
        assertNull(warming.state.warmup)
        val second = warming.state.secondSensor!!
        assertEquals(Phase.WARMUP, second.phase)
        assertEquals(now - 30 * 60_000L, second.startedAtMs)
        assertFalse(second.switchedByUser)

        val new = sensor("NEW", 90)
        assertEquals(Phase.SETTLING, overview(old, new, storing = "OLD").state.secondSensor!!.phase)
        assertEquals(Phase.READY, overview(old, new, storing = "OLD", lastGood = mapOf("NEW" to now - 60_000L)).state.secondSensor!!.phase)
    }

    /** The old sensor can go on sending after the change. It is not a next sensor. */
    @Test
    fun theOldSensorIsNotTheSecondOne() {
        assertNull(overview(sensor("OLD", 13L * DAY), sensor("NEW", 90), storing = "NEW").state.secondSensor)
    }

    /** The overview shows the age of the storing sensor, so the limits must be of the same one. */
    @Test
    fun theLifetimeIsOfTheStoringSensor() {
        val old = sensor("OLD", 13L * DAY)
        val plus = sensor("PLUS", 30, state = 2, wearMinutes = 15 * DAY)
        assertEquals(14 * 24, libre2LifetimeHours(listOf(old, plus), "OLD"))
        assertEquals(15 * 24, libre2LifetimeHours(listOf(old, plus), "PLUS"))
        assertEquals(15 * 24, libre2LifetimeHours(listOf(old, plus), null))
        assertEquals(0, libre2LifetimeHours(emptyList(), "OLD"))
    }

    private companion object {

        const val DAY = 24 * 60
    }
}
