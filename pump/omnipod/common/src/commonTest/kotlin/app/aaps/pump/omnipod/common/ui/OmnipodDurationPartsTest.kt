package app.aaps.pump.omnipod.common.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The boundaries of the "how long ago" wording. `OmnipodDurationPartsParityTest` checks the same boundaries against
 * `readableDuration` itself; this one states them, and runs on the iOS simulator too.
 */
class OmnipodDurationPartsTest {

    @Test
    fun underTenSecondsIsMomentsAgo() {
        assertEquals(OmnipodDurationParts.MomentsAgo, omnipodDurationParts(0))
        assertEquals(OmnipodDurationParts.MomentsAgo, omnipodDurationParts(9_999))
    }

    @Test
    fun aPumpClockAheadOfThePhoneIsMomentsAgoAndNotATimeInTheFuture() {
        // No clamp anywhere: the seconds of a negative input are below ten, so both platforms land here.
        assertEquals(OmnipodDurationParts.MomentsAgo, omnipodDurationParts(-1))
        assertEquals(OmnipodDurationParts.MomentsAgo, omnipodDurationParts(-5_000))
        assertEquals(OmnipodDurationParts.MomentsAgo, omnipodDurationParts(-3_600_000))
    }

    @Test
    fun underAMinuteSaysSo() {
        assertEquals(OmnipodDurationParts.LessThanAMinute, omnipodDurationParts(10_000))
        assertEquals(OmnipodDurationParts.LessThanAMinute, omnipodDurationParts(59_999))
    }

    @Test
    fun underAnHourCountsMinutes() {
        assertEquals(OmnipodDurationParts.Minutes(1), omnipodDurationParts(60_000))
        assertEquals(OmnipodDurationParts.Minutes(5), omnipodDurationParts(5 * 60_000L))
        assertEquals(OmnipodDurationParts.Minutes(59), omnipodDurationParts(3_599_000))
    }

    @Test
    fun underADayCountsHoursAndTheMinutesLeft() {
        assertEquals(OmnipodDurationParts.Hours(1), omnipodDurationParts(3_600_000))
        assertEquals(OmnipodDurationParts.HoursAndMinutes(2, 13), omnipodDurationParts(8_010_000))
        assertEquals(OmnipodDurationParts.HoursAndMinutes(23, 59), omnipodDurationParts(86_340_000))
    }

    @Test
    fun aDayAndMoreCountsDaysAndTheHoursLeft() {
        assertEquals(OmnipodDurationParts.Days(1), omnipodDurationParts(86_400_000))
        assertEquals(OmnipodDurationParts.DaysAndHours(2, 2), omnipodDurationParts(180_000_000))
        assertEquals(OmnipodDurationParts.Days(3), omnipodDurationParts(3 * 86_400_000L))
    }
}
