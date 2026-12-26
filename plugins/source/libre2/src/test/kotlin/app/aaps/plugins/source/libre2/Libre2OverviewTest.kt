package app.aaps.plugins.source.libre2

import app.aaps.core.interfaces.source.StagingState
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2OverviewTest {

    private val now = Libre2Readings.startMillis(500_000_000L)

    private fun sensor(serial: String, ageMinutes: Long, state: Int = 3, address: String? = "MAC", errorSince: Long = 0, wearMinutes: Int = 14 * DAY) =
        Libre2Sensor(
            uid = serial.toByteArray(), info = ByteArray(6), generation = 1, serial = serial, start = 500_000_000L - ageMinutes * 60,
            warmupMinutes = 60, wearMinutes = wearMinutes, address = address, sensorState = state, errorSince = errorSince
        )

    private fun overview(vararg sensors: Libre2Sensor, storing: String? = null, lastGood: Map<String, Long> = emptyMap()) =
        libre2Overview(sensors.toList(), emptyMap(), Libre2StoringState(storing, lastGood), now)

    @Test
    fun noSensorShowsNothing() {
        assertThat(overview()).isEqualTo(Libre2Overview())
    }

    @Test
    fun theFirstSensorShowsItsWarmUp() {
        val overview = overview(sensor("A", ageMinutes = 15, state = 2))
        val warmup = overview.warmup!!
        assertThat(warmup.active).isTrue()
        assertThat(warmup.remainingMs).isEqualTo(45 * 60_000L)
        assertThat(warmup.totalMs).isEqualTo(60 * 60_000L)
        assertThat(overview.nextChangeMs).isEqualTo(warmup.endsAtEpochMs)
        assertThat(overview.secondState).isEqualTo(StagingState.ABSENT)
        assertThat(overview(sensor("A", ageMinutes = 61)).warmup).isNull()
    }

    @Test
    fun badValuesOfTheSensorInUseAreAProblem() {
        assertThat(overview(sensor("A", DAY.toLong(), errorSince = 7)).problem!!.sinceEpochMs).isEqualTo(7)
        assertThat(overview(sensor("A", DAY.toLong())).problem).isNull()
        // A failed sensor has an alert of its own: it does not pass by itself.
        assertThat(overview(sensor("A", DAY.toLong(), state = 6, errorSince = 7)).problem).isNull()
    }

    @Test
    fun aNewSensorNextToTheOneInUseIsTheSecondSensor() {
        val old = sensor("OLD", ageMinutes = 13L * DAY)
        val warming = overview(old, sensor("NEW", 30, state = 2), storing = "OLD")
        assertThat(warming.warmup).isNull()
        assertThat(warming.secondState).isEqualTo(StagingState.WARMUP)
        assertThat(warming.second!!.ageMs).isEqualTo(30 * 60_000L)

        val new = sensor("NEW", 90)
        assertThat(overview(old, new, storing = "OLD").secondState).isEqualTo(StagingState.SETTLING)
        assertThat(overview(old, new, storing = "OLD", lastGood = mapOf("NEW" to now - 60_000L)).secondState).isEqualTo(StagingState.READY)
    }

    /** The old sensor can go on sending after the change. It is not a next sensor. */
    @Test
    fun theOldSensorIsNotTheSecondOne() {
        assertThat(overview(sensor("OLD", 13L * DAY), sensor("NEW", 90), storing = "NEW").secondState).isEqualTo(StagingState.ABSENT)
    }

    /** The overview shows the age of the storing sensor, so the limits must be of the same one. */
    @Test
    fun theLifetimeIsOfTheStoringSensor() {
        val old = sensor("OLD", 13L * DAY)
        val plus = sensor("PLUS", 30, state = 2, wearMinutes = 15 * DAY)
        assertThat(libre2LifetimeHours(listOf(old, plus), "OLD")).isEqualTo(14 * 24)
        assertThat(libre2LifetimeHours(listOf(old, plus), "PLUS")).isEqualTo(15 * 24)
        assertThat(libre2LifetimeHours(listOf(old, plus), null)).isEqualTo(15 * 24)
        assertThat(libre2LifetimeHours(emptyList(), "OLD")).isEqualTo(0)
    }

    private companion object {

        const val DAY = 24 * 60
    }
}
