package app.aaps.core.data.time

import com.google.common.truth.Truth.assertWithMessage
import kotlinx.datetime.TimeZoneContext
import org.junit.jupiter.api.Test
import java.util.Calendar
import kotlin.random.Random

/**
 * [CalendarTime.millis] against the code it replaced: `java.util.Calendar`, set field by field from the pump bytes, as
 * the Equil history, the Diaconn log and the Omnipod 5 activation time did. Android's calendar handles a summer time
 * change as this one does (see `adjustDstOffsetForInvalidWallClock` in the SDK source).
 */
class CalendarTimeParityTest {

    private fun calendarMillis(zone: String, year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long {
        val calendar = Calendar.getInstance(java.util.TimeZone.getTimeZone(zone))
        calendar.set(Calendar.YEAR, year)
        calendar.set(Calendar.MONTH, month - 1)
        calendar.set(Calendar.DAY_OF_MONTH, day)
        calendar.set(Calendar.HOUR_OF_DAY, hour)
        calendar.set(Calendar.MINUTE, minute)
        calendar.set(Calendar.SECOND, second)
        calendar.set(Calendar.MILLISECOND, 0)
        return calendar.timeInMillis
    }

    private fun check(zone: String, year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int) {
        val expected = calendarMillis(zone, year, month, day, hour, minute, second)
        val actual = CalendarTime.millis(year, month, day, hour, minute, second, TimeZoneContext.System.get(zone))
        assertWithMessage("$zone $year-$month-$day $hour:$minute:$second").that(actual).isEqualTo(expected)
    }

    /**
     * Every 7 minutes of two years, so every summer time change of those years is in. The zones have a change of one
     * hour (Prague, New York), a half-hour offset (St. John's), a change of half an hour (Lord Howe), a change at
     * midnight (Santiago), a change on the other half of the year (Sydney) and no change (Kolkata).
     */
    @Test
    fun `every 7 minutes of two years gives what the calendar gave`() {
        for (zone in ZONES) {
            var millis = calendarMillis("UTC", 2025, 1, 1, 0, 0, 0)
            val end = calendarMillis("UTC", 2027, 1, 1, 0, 0, 0)
            val local = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
            while (millis < end) {
                local.timeInMillis = millis
                // The wall clock fields of a UTC time used as local times: each local time of the two years is hit
                check(
                    zone, local.get(Calendar.YEAR), local.get(Calendar.MONTH) + 1, local.get(Calendar.DAY_OF_MONTH),
                    local.get(Calendar.HOUR_OF_DAY), local.get(Calendar.MINUTE), (millis / 60_000 % 60).toInt()
                )
                millis += 7 * 60_000L
            }
        }
    }

    /** Each byte value in each field: a pump clock that was never set carries over, as the calendar did. */
    @Test
    fun `fields out of range carry over as the calendar did`() {
        val random = Random(20261212)
        for (zone in ZONES) repeat(20_000) {
            check(
                zone, 2000 + random.nextInt(256), random.nextInt(256), random.nextInt(256),
                random.nextInt(256), random.nextInt(256), random.nextInt(256)
            )
        }
        for (zone in ZONES) {
            check(zone, 2026, 0, 0, 0, 0, 0)
            check(zone, 2026, 13, 1, 0, 0, 0)
            check(zone, 2026, 2, 30, 24, 60, 60)
            check(zone, 2255, 255, 255, 255, 255, 255)
        }
    }

    /** The two times the changes of 2026 in Prague make: the skipped time and the time that runs twice. */
    @Test
    fun `a skipped time is standard time and a twice-run time is the second`() {
        val zone = TimeZoneContext.System.get("Europe/Prague")
        // 29 March, 02:30 is skipped: as 02:30 standard time, 01:30 UTC
        assertWithMessage("skipped").that(CalendarTime.millis(2026, 3, 29, 2, 30, 0, zone))
            .isEqualTo(calendarMillis("UTC", 2026, 3, 29, 1, 30, 0))
        // 25 October, 02:30 runs twice: the second one, 01:30 UTC
        assertWithMessage("twice").that(CalendarTime.millis(2026, 10, 25, 2, 30, 0, zone))
            .isEqualTo(calendarMillis("UTC", 2026, 10, 25, 1, 30, 0))
    }

    private companion object {

        val ZONES = listOf(
            "Europe/Prague", "America/New_York", "America/St_Johns", "Australia/Lord_Howe", "America/Santiago", "Australia/Sydney",
            "Asia/Kolkata", "UTC"
        )
    }
}
