package app.aaps.pump.diaconn.common

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * The local time maths of the Diaconn G8 driver, on every platform. It did this with joda time, and gives the same
 * results (`DiaconnTimeParityTest`): the pump clock is local wall clock time, without a zone.
 */
object DiaconnTime {

    /**
     * The local wall clock [year]-[month]-[day] [hour]:[minute]:[second] in [zone], as epoch milliseconds. Null when no
     * such time exists: a field out of range (a clock never set answered minute 65), or a time that the change to
     * summer time skips. A time that the change back runs twice is the first of the two.
     */
    fun localMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, zone: TimeZone = TimeZone.currentSystemDefault()): Long? {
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
    fun startOfDay(millis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): Long =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone).date.atStartOfDayIn(zone).toEpochMilliseconds()

    /** The local wall clock of [millis] in [zone]. */
    fun local(millis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): LocalDateTime =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone)
}
