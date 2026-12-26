package app.aaps.plugins.source.libre2

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import kotlin.math.abs

class Libre2SensorTimeTest {

    private val start = 500_000_000L
    private val zero = Libre2Readings.startMillis(start)
    private val minute = 60_000L

    @Test
    fun theSensorStartGivesTheTimeWhenItFits() {
        assertThat(Libre2SensorTime.first(start, 100, zero + 100 * minute + 40_000L)).isEqualTo(Libre2SensorTime(zero))
        // Off by minutes, or not known: the phone clock.
        val now = zero + 100 * minute + 8 * minute
        assertThat(Libre2SensorTime.first(start, 100, now).timeOf(100)).isEqualTo(now)
        assertThat(Libre2SensorTime.first(0L, 100, now).timeOf(100)).isEqualTo(now)
    }

    @Test
    fun aScanInTheMinuteDoesNotMoveTheTimes() {
        val time = Libre2SensorTime(zero)
        assertThat(time.seen(100, zero + 100 * minute + 50_000L, fromScan = true)).isEqualTo(time)
        assertThat(time.seen(100, zero + 100 * minute, fromScan = true)).isEqualTo(time)
    }

    @Test
    fun oneLateFrameDoesNotMoveTheTimes() {
        var time = Libre2SensorTime(zero)
        time = time.seen(100, zero + 100 * minute + 45_000L, fromScan = false)
        assertThat(time.zero).isEqualTo(zero)
        time = time.seen(101, zero + 101 * minute + 1_000L, fromScan = false)
        assertThat(time).isEqualTo(Libre2SensorTime(zero))
    }

    /** The sensor clock runs 1% slow or fast for 14 days: the times stay near the phone, and the values a minute apart. */
    @Test
    fun aDriftingSensorKeepsTheRightTimes() {
        for (realMinute in listOf(59_400L, 60_600L)) {
            var time = Libre2SensorTime.first(start, 60, zero + 60 * minute)
            var before = 0L
            for (m in 61..14 * 24 * 60) {
                val now = zero + 60 * minute + (m - 60) * realMinute
                time = time.seen(m, now, fromScan = false)
                val at = time.timeOf(m)
                assertThat(at).isAtMost(now + Libre2SensorTime.STEP_MS)
                assertThat(now - at).isAtMost(Libre2SensorTime.MAX_AGE_FRAME_MS + 3 * Libre2SensorTime.STEP_MS)
                if (before > 0) assertThat(abs(at - before - minute)).isAtMost(Libre2SensorTime.STEP_MS)
                before = at
            }
        }
    }

    /** After a day without a link, or when the phone clock was changed. */
    @Test
    fun aBigDifferenceIsCorrectedAtOnce() {
        for (difference in listOf(-60 * minute, -11 * minute, 5 * minute, 60 * minute)) {
            val now = zero + 100 * minute + difference
            assertThat(Libre2SensorTime(zero).seen(100, now, fromScan = false).timeOf(100)).isEqualTo(now)
        }
    }

    @Test
    fun handledQuarterHoursAreKeptForTenHours() {
        val time = Libre2SensorTime(zero).handled(listOf(15, 30), stored = 61)
        assertThat(time.done).containsExactly(15, 30, 60)
        // Between two quarter hours.
        assertThat(time.handled(emptyList(), stored = 67).done).containsExactly(15, 30, 60)
        assertThat(time.handled(listOf(645), stored = null).done).containsExactly(60, 645)
    }

    @Test
    fun aMinuteAndItsTimeFitTogether() {
        val time = Libre2SensorTime(zero + 123)
        assertThat(time.minuteOf(time.timeOf(777))).isEqualTo(777)
    }

    @Test
    fun aDamagedTextIsNotRead() {
        assertThat(Libre2SensorTime.read("")).isNull()
        assertThat(Libre2SensorTime.read("x;0;")).isNull()
        assertThat(Libre2SensorTime.read(Libre2SensorTime(5L).write())).isEqualTo(Libre2SensorTime(5L))
    }
}
