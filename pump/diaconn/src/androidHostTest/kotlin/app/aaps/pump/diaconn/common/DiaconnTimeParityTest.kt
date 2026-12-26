package app.aaps.pump.diaconn.common

import com.google.common.truth.Truth.assertWithMessage
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.apache.commons.lang3.time.DateUtils
import org.joda.time.DateTime
import org.joda.time.DateTimeZone
import org.junit.jupiter.api.Test
import java.util.TimeZone as JavaTimeZone
import kotlin.time.Duration.Companion.minutes

/**
 * The driver did its local time maths with joda time, which is JVM only. The joda code is kept here as the reference:
 * [DiaconnTime] must give the same at every hour of a year, also when the clock changes.
 */
class DiaconnTimeParityTest {

    /** The old pump clock read: the local time in the zone, or no real time when joda refused it. */
    private fun jodaLocalMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, zone: DateTimeZone): Long? =
        try {
            DateTime(year, month, day, hour, minute, second, zone).millis
        } catch (_: IllegalArgumentException) {
            null
        }

    @Test
    fun aPumpClockIsTheSameTimeAsWithJoda() {
        val differences = mutableListOf<String>()
        var checked = 0
        var skipped = 0
        for (id in ZONES) {
            val joda = DateTimeZone.forID(id)
            val zone = TimeZoneContext.System.get(id)
            var day = DateTime(2026, 1, 1, 12, 0, joda)
            while (day.year == 2026) {
                for (hour in 0..23) for (minute in MINUTES) {
                    val expected = jodaLocalMillis(day.year, day.monthOfYear, day.dayOfMonth, hour, minute, 5, joda)
                    val actual = DiaconnTime.localMillis(day.year, day.monthOfYear, day.dayOfMonth, hour, minute, 5, zone)
                    if (actual != expected) differences += "$id ${day.toLocalDate()} $hour:$minute: $actual, joda $expected"
                    if (expected == null) skipped++
                    checked++
                }
                day = day.plusDays(1)
            }
        }
        assertWithMessage("differences to joda").that(differences.take(10)).isEmpty()
        assertWithMessage("times checked").that(checked).isGreaterThan(30_000)
        // The hour each zone skips in spring is no real time with both
        assertWithMessage("skipped times").that(skipped).isEqualTo(ZONES.size * MINUTES.size)
    }

    @Test
    fun aClockFieldOutOfRangeIsNoRealTime() {
        // A clock never set answered minute 65 (2026-11-11)
        assertWithMessage("minute 65").that(DiaconnTime.localMillis(2025, 3, 19, 0, 65, 21, TimeZoneContext.System.get("Europe/Prague"))).isNull()
        assertWithMessage("month 13").that(DiaconnTime.localMillis(2025, 13, 1, 0, 0, 0, TimeZoneContext.System.get("Europe/Prague"))).isNull()
    }

    @Test
    fun theStartOfADayAndTheLocalClockAreAsWithJoda() {
        val differences = mutableListOf<String>()
        for (id in ZONES) {
            val joda = DateTimeZone.forID(id)
            val zone = TimeZoneContext.System.get(id)
            var at = YEAR_START
            while (at < YEAR_END) {
                val jodaTime = DateTime(at, joda)
                val startOfDay = DiaconnTime.startOfDay(at, zone)
                if (startOfDay != jodaTime.withTimeAtStartOfDay().millis) differences += "$id start of day at $at: $startOfDay"
                val local = DiaconnTime.local(at, zone)
                val same = local.year == jodaTime.year && local.month.number == jodaTime.monthOfYear && local.day == jodaTime.dayOfMonth &&
                    local.hour == jodaTime.hourOfDay && local.minute == jodaTime.minuteOfHour && local.second == jodaTime.secondOfMinute
                if (!same) differences += "$id local clock at $at: $local, joda $jodaTime"
                at += STEP_MS
            }
        }
        assertWithMessage("differences to joda").that(differences.take(10)).isEmpty()
    }

    /** The old read of a log record time: Apache DateUtils, which takes the default zone of the JVM. */
    private fun apacheLogMillis(dttm: String, id: String): Long {
        val before = JavaTimeZone.getDefault()
        JavaTimeZone.setDefault(JavaTimeZone.getTimeZone(id))
        try {
            return DateUtils.parseDate(dttm, "yyyy-MM-dd HH:mm:ss").time
        } finally {
            JavaTimeZone.setDefault(before)
        }
    }

    @Test
    fun aLogTimeIsTheSameTimeAsWithApache() {
        val differences = mutableListOf<String>()
        var checked = 0
        for (id in LOG_ZONES) {
            val zone = TimeZoneContext.System.get(id)
            // Every 7 minutes of 2026, so every hour the clock changes in is checked at several minutes
            var local = LocalDateTime(2026, 1, 1, 0, 0, 5)
            while (local.year == 2026) {
                val dttm = DiaconnTime.LOG_TIME.format(local)
                val expected = apacheLogMillis(dttm, id)
                val actual = DiaconnTime.logMillis(dttm, zone)
                if (actual != expected) differences += "$id $dttm: $actual, Apache $expected"
                checked++
                local = local.toInstant(TimeZone.UTC).plus(7.minutes).toLocalDateTime(TimeZone.UTC)
            }
        }
        assertWithMessage("differences to Apache").that(differences.take(10)).isEmpty()
        assertWithMessage("times checked").that(checked).isGreaterThan(400_000)
    }

    /** The hour that the change back to standard time runs twice counts as standard time: the later of the two. */
    @Test
    fun aLogTimeThatRunsTwiceIsTheLaterOne() {
        val prague = TimeZoneContext.System.get("Europe/Prague")
        // 01:30 is summer time; 02:30 runs twice that night, at 00:30 and at 01:30 UTC
        val summer = DiaconnTime.logMillis("2026-10-25 01:30:00", prague)
        val twice = DiaconnTime.logMillis("2026-10-25 02:30:00", prague)
        assertWithMessage("hours after 01:30 summer time").that((twice - summer) / 3_600_000.0).isEqualTo(2.0)
    }

    private companion object {

        /** A change of whole hours in each half of the earth. */
        val ZONES = listOf("Europe/Prague", "America/New_York")

        /**
         * For the log times also: half an hour (Lord Howe), the zone whose summer time is its standard time in the time
         * zone data (Dublin), and the home of the pump, with no change at all (Seoul).
         */
        val LOG_ZONES = ZONES + listOf("Australia/Sydney", "Australia/Lord_Howe", "Europe/Dublin", "Asia/Seoul")
        val MINUTES = listOf(0, 17, 30, 59)

        /** 2026-01-01 and 2027-01-01, UTC. */
        const val YEAR_START = 1_767_225_600_000L
        const val YEAR_END = 1_798_761_600_000L

        /** 37 minutes and an odd number of milliseconds. */
        const val STEP_MS = 37 * 60_000L + 4_321L
    }
}
