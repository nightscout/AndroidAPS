package app.aaps.plugins.source.libre2

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Libre2SensorTimeTest {

    private val start = 500_000_000L
    private val zero = Libre2Readings.startMillis(start)
    private val minute = 60_000L

    @Test
    fun theSensorStartGivesTheTimeWhenItFits() {
        assertEquals(Libre2SensorTime(zero), Libre2SensorTime.first(start, 100, zero + 100 * minute + 40_000L))
        // Off by minutes, or not known: the phone clock.
        val now = zero + 100 * minute + 8 * minute
        assertEquals(now, Libre2SensorTime.first(start, 100, now).timeOf(100))
        assertEquals(now, Libre2SensorTime.first(0L, 100, now).timeOf(100))
    }

    @Test
    fun aScanInTheMinuteDoesNotMoveTheTimes() {
        val time = Libre2SensorTime(zero)
        assertEquals(time, time.seen(100, zero + 100 * minute + 50_000L, fromScan = true))
        assertEquals(time, time.seen(100, zero + 100 * minute, fromScan = true))
    }

    @Test
    fun oneLateFrameDoesNotMoveTheTimes() {
        var time = Libre2SensorTime(zero)
        time = time.seen(100, zero + 100 * minute + 45_000L, fromScan = false)
        assertEquals(zero, time.zero)
        time = time.seen(101, zero + 101 * minute + 1_000L, fromScan = false)
        assertEquals(Libre2SensorTime(zero), time)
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
                assertTrue(at <= now + Libre2SensorTime.STEP_MS, "$at")
                assertTrue(now - at <= Libre2SensorTime.MAX_AGE_FRAME_MS + 3 * Libre2SensorTime.STEP_MS, "${now - at}")
                if (before > 0) assertTrue(abs(at - before - minute) <= Libre2SensorTime.STEP_MS, "${abs(at - before - minute)}")
                before = at
            }
        }
    }

    /** The sensor clock is not exact, so the last minute can look some minutes older or newer than it is. */
    @Test
    fun aScanAfterTheEndKeepsTheTimesOfTheSensor() {
        val time = Libre2SensorTime(zero, late = 1)
        for (off in listOf(-7, 0, 7)) assertEquals(time, time.seenAfterEnd(100, zero + (100 + 600 + off) * minute, 600))
    }

    /** The phone clock was changed. The last minute must not come near the time of the scan, and not after it. */
    @Test
    fun aScanAfterTheEndDoesNotMakeTheLastMinuteNew() {
        val time = Libre2SensorTime(zero, late = 1)
        for (now in listOf(zero + 100 * minute, zero + 5_000 * minute))
            assertEquals(now - 600 * minute, time.seenAfterEnd(100, now, 600).timeOf(100))
        val now = zero + 99 * minute
        assertEquals(now - 5 * minute, time.seenAfterEnd(100, now, 5).timeOf(100))
    }

    /** After a day without a link, or when the phone clock was changed. */
    @Test
    fun aBigDifferenceIsCorrectedAtOnce() {
        for (difference in listOf(-60 * minute, -11 * minute, 5 * minute, 60 * minute)) {
            val now = zero + 100 * minute + difference
            assertEquals(now, Libre2SensorTime(zero).seen(100, now, fromScan = false).timeOf(100))
        }
    }

    @Test
    fun handledQuarterHoursAreKeptForTenHours() {
        val time = Libre2SensorTime(zero).handled(listOf(15, 30), stored = 61)
        assertEquals(setOf(15, 30, 60), time.done)
        // Between two quarter hours.
        assertEquals(setOf(15, 30, 60), time.handled(emptyList(), stored = 67).done)
        assertEquals(setOf(60, 645), time.handled(listOf(645), stored = null).done)
    }

    @Test
    fun aMinuteAndItsTimeFitTogether() {
        val time = Libre2SensorTime(zero + 123)
        assertEquals(777, time.minuteOf(time.timeOf(777)))
    }

    @Test
    fun aDamagedTextIsNotRead() {
        assertNull(Libre2SensorTime.read(""))
        assertNull(Libre2SensorTime.read("x;0;"))
        assertEquals(Libre2SensorTime(5L), Libre2SensorTime.read(Libre2SensorTime(5L).write()))
    }
}
