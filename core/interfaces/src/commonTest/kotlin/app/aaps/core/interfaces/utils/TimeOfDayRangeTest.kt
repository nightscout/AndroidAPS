package app.aaps.core.interfaces.utils

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TimeOfDayRangeTest {

    private fun at(hour: Int, minute: Int = 0) = hour * 3600 + minute * 60

    @Test
    fun aRangeInsideOneDayHoldsTheTimesBetweenItsEnds() {
        assertTrue(secondsOfDayInRange(at(8, 30), from = at(8), to = at(9)))
        assertFalse(secondsOfDayInRange(at(7, 59), from = at(8), to = at(9)))
        assertFalse(secondsOfDayInRange(at(9, 1), from = at(8), to = at(9)))
    }

    @Test
    fun bothEndsAreInTheRange() {
        assertTrue(secondsOfDayInRange(at(8), from = at(8), to = at(9)))
        assertTrue(secondsOfDayInRange(at(9), from = at(8), to = at(9)))
    }

    // Issue #5891: the watch read 20:00 to 02:00 as an empty range, so the entry never showed on the tile
    @Test
    fun aRangeOverMidnightHoldsTheEveningAndTheNight() {
        assertTrue(secondsOfDayInRange(at(21), from = at(20), to = at(2)))
        assertTrue(secondsOfDayInRange(at(1), from = at(20), to = at(2)))
        assertTrue(secondsOfDayInRange(at(0), from = at(20), to = at(2)))
        assertTrue(secondsOfDayInRange(at(23, 59), from = at(20), to = at(2)))
    }

    @Test
    fun aRangeOverMidnightDoesNotHoldTheDay() {
        assertFalse(secondsOfDayInRange(at(12), from = at(20), to = at(2)))
        assertFalse(secondsOfDayInRange(at(2, 1), from = at(20), to = at(2)))
        assertFalse(secondsOfDayInRange(at(19, 59), from = at(20), to = at(2)))
    }

    @Test
    fun aRangeOfTheWholeDayHoldsEachTime() {
        assertTrue(secondsOfDayInRange(0, from = 0, to = 86340))
        assertTrue(secondsOfDayInRange(at(12), from = 0, to = 86340))
        assertTrue(secondsOfDayInRange(at(12), from = 0, to = 86400))
    }

    @Test
    fun aRangeOfOneSecondHoldsOnlyThatSecond() {
        assertTrue(secondsOfDayInRange(0, from = 0, to = 0))
        assertFalse(secondsOfDayInRange(1, from = 0, to = 0))
    }
}
