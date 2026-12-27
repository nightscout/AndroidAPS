package app.aaps.plugins.source.libre2

import app.aaps.core.interfaces.source.StagingState
import kotlin.test.Test
import kotlin.test.assertEquals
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
        val warmup = overview.warmup!!
        assertTrue(warmup.active)
        assertEquals(45 * 60_000L, warmup.remainingMs)
        assertEquals(60 * 60_000L, warmup.totalMs)
        assertEquals(warmup.endsAtEpochMs, overview.nextChangeMs)
        assertEquals(StagingState.ABSENT, overview.secondState)
        assertNull(overview(sensor("A", ageMinutes = 61)).warmup)
    }

    @Test
    fun badValuesOfTheSensorInUseAreAProblem() {
        assertEquals(7, overview(sensor("A", DAY.toLong(), errorSince = 7)).problem!!.sinceEpochMs)
        assertNull(overview(sensor("A", DAY.toLong())).problem)
        // A failed sensor has an alert of its own: it does not pass by itself.
        assertNull(overview(sensor("A", DAY.toLong(), state = 6, errorSince = 7)).problem)
    }

    @Test
    fun aNewSensorNextToTheOneInUseIsTheSecondSensor() {
        val old = sensor("OLD", ageMinutes = 13L * DAY)
        val warming = overview(old, sensor("NEW", 30, state = 2), storing = "OLD")
        assertNull(warming.warmup)
        assertEquals(StagingState.WARMUP, warming.secondState)
        assertEquals(30 * 60_000L, warming.second!!.ageMs)

        val new = sensor("NEW", 90)
        assertEquals(StagingState.SETTLING, overview(old, new, storing = "OLD").secondState)
        assertEquals(StagingState.READY, overview(old, new, storing = "OLD", lastGood = mapOf("NEW" to now - 60_000L)).secondState)
    }

    /** The old sensor can go on sending after the change. It is not a next sensor. */
    @Test
    fun theOldSensorIsNotTheSecondOne() {
        assertEquals(StagingState.ABSENT, overview(sensor("OLD", 13L * DAY), sensor("NEW", 90), storing = "NEW").secondState)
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
