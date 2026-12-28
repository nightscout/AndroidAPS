package app.aaps.core.data.time

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/**
 * A local wall clock time without a zone, as a pump sends it, turned into epoch milliseconds on every platform. The
 * result is what `java.util.Calendar` gave when it was set field by field (`CalendarTimeParityTest`). The drivers that
 * did that before use it: Equil, Diaconn and Omnipod 5.
 *
 * The phone's zone comes from [SystemTimeZone]: on iOS every read of `TimeZone.currentSystemDefault()` reads the zone
 * file from disk, and a history read has many records.
 */
object CalendarTime {

    /**
     * The time [year]-[month]-[day] [hour]:[minute]:[second], local wall clock in [zone], as epoch milliseconds. As the
     * lenient calendar of Java did:
     * - A field out of its range carries into the next field. Month 13 is January of the next year, day 0 is the last
     *   day of the month before, minute 65 is 5 minutes past the next hour. A pump sends each field as a byte, and a
     *   clock that was never set must not stop a history read.
     * - A time that the change to summer time skips counts as standard time. It comes out moved on by the skipped time.
     * - A time that the change back runs twice is the second of the two.
     *
     * @param month 1 to 12, as on a calendar, not as `java.util.Calendar` counts it
     */
    fun millis(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, zone: TimeZone = SystemTimeZone.current()): Long {
        val date = LocalDate(year + (month - 1).floorDiv(12), (month - 1).mod(12) + 1, 1).plus(day - 1, DateTimeUnit.DAY)
        val timeOfDay = (hour * 3600L + minute * 60L + second).seconds
        // The date and time with the carried fields, counted in UTC, where each day has 24 hours
        val local = (date.atStartOfDayIn(TimeZone.UTC) + timeOfDay).toLocalDateTime(TimeZone.UTC)
        // A skipped time is moved on by the skipped time, which is standard time. A time that runs twice is the first.
        val first = local.toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE)
        // The second one has the offset after the change, which comes less than 3 hours after the first one
        val later = local.toInstant(zone.offsetAt(first + 3.hours))
        return (if (later > first && later.toLocalDateTime(zone) == local) later else first).toEpochMilliseconds()
    }
}
