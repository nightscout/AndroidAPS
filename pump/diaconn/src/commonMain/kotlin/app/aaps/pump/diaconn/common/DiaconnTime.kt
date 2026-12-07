package app.aaps.pump.diaconn.common

import app.aaps.core.data.time.SystemTimeZone
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.format.char
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * The local time maths of the Diaconn G8 driver, on every platform. It did this with joda time, and gives the same
 * results (`DiaconnTimeParityTest`): the pump clock is local wall clock time, without a zone.
 *
 * The phone's zone comes from [SystemTimeZone]: on iOS every read of `TimeZone.currentSystemDefault()` reads the zone
 * file from disk, and a pump log page has many records.
 */
object DiaconnTime {

    /**
     * The local wall clock [year]-[month]-[day] [hour]:[minute]:[second] in [zone], as epoch milliseconds. Null when no
     * such time exists: a field out of range (a clock never set answered minute 65), or a time that the change to
     * summer time skips. A time that the change back runs twice is the first of the two.
     */
    fun localMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, zone: TimeZone = SystemTimeZone.current()): Long? {
        val local = try {
            LocalDateTime(year, month, day, hour, minute, second)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val instant = local.toInstant(zone)
        // A skipped time comes back moved on by the skipped hour
        return if (instant.toLocalDateTime(zone) == local) instant.toEpochMilliseconds() else null
    }

    /** The start of the local day of [millis] in [zone]: midnight, or the first time of a day that skips midnight. */
    fun startOfDay(millis: Long, zone: TimeZone = SystemTimeZone.current()): Long =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone).date.atStartOfDayIn(zone).toEpochMilliseconds()

    /** The local wall clock of [millis] in [zone]. */
    fun local(millis: Long, zone: TimeZone = SystemTimeZone.current()): LocalDateTime =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)

    /** The time of a pump log record as the driver writes it: "2026-11-11 18:55:12". */
    val LOG_TIME = LocalDateTime.Format {
        year(); char('-'); monthNumber(); char('-'); day(); char(' ')
        hour(); char(':'); minute(); char(':'); second()
    }

    /**
     * The time of a pump log record ([LOG_TIME]), local wall clock in [zone], as epoch milliseconds. It gives what the
     * calendar of Java gave before (Apache DateUtils, `DiaconnTimeParityTest`): a time that the change to summer time
     * skips counts as standard time, and so does a time that the change back runs twice: the later of the two. The
     * Android calendar does the same.
     */
    fun logMillis(dttm: String, zone: TimeZone = SystemTimeZone.current()): Long {
        val local = LOG_TIME.parse(dttm)
        // A skipped time is moved on by the skipped hour, which is standard time. A time that runs twice is the first.
        val first = local.toInstant(zone)
        // The second one has the offset after the change, which comes less than 3 hours after the first one
        val second = local.toInstant(zone.offsetAt(first + 3.hours))
        return (if (second > first && second.toLocalDateTime(zone) == local) second else first).toEpochMilliseconds()
    }
}
