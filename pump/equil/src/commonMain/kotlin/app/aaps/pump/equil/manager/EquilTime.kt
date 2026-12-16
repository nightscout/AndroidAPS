package app.aaps.pump.equil.manager

import app.aaps.core.data.time.SystemTimeZone
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.offsetAt
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/**
 * The clock of the Equil pump is local wall clock time, without a zone. This turns it into epoch milliseconds on every
 * platform, with the result that `java.util.Calendar` gave before (`EquilTimeParityTest`).
 *
 * The phone's zone comes from [SystemTimeZone]: on iOS every read of `TimeZone.currentSystemDefault()` reads the zone
 * file from disk, and a history read has many records.
 */
object EquilTime {

    /**
     * The pump time [year]-[month]-[day] [hour]:[minute]:[second], local wall clock in [zone], as epoch milliseconds.
     * As the lenient calendar of Java did:
     * - A field out of its range carries into the next field. Month 13 is January of the next year, day 0 is the last
     *   day of the month before, minute 65 is 5 minutes past the next hour. The pump sends each field as a byte, and a
     *   clock that was never set must not stop the history read.
     * - A time that the change to summer time skips counts as standard time. It comes out moved on by the skipped time.
     * - A time that the change back runs twice is the second of the two.
     */
    fun pumpMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, zone: TimeZone = SystemTimeZone.current()): Long {
        val date = LocalDate(year + (month - 1).floorDiv(12), (month - 1).mod(12) + 1, 1).plus(day - 1, DateTimeUnit.DAY)
        val timeOfDay = (hour * 3600L + minute * 60L + second).seconds
        // The date and time with the carried fields, counted in UTC, where each day has 24 hours
        val local = (date.atStartOfDayIn(TimeZone.UTC) + timeOfDay).toLocalDateTime(TimeZone.UTC)
        // A skipped time is moved on by the skipped time, which is standard time. A time that runs twice is the first.
        val first = local.toInstant(zone)
        // The second one has the offset after the change, which comes less than 3 hours after the first one
        val later = local.toInstant(zone.offsetAt(first + 3.hours))
        return (if (later > first && later.toLocalDateTime(zone) == local) later else first).toEpochMilliseconds()
    }
}
