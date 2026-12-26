package app.aaps.pump.diaconn.emulator

import com.google.common.truth.Truth.assertWithMessage
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.number
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.LocalDateTime as JavaLocalDateTime

/**
 * The pump clock of the emulator moved from java.time to kotlinx-datetime, so that it runs on every platform. The
 * java.time code it had is kept here as the reference: both must give the same wall clock and the same start of the next
 * hour at every moment of a year, also on the days the clock changes, in zones with odd offsets and changes.
 */
class DiaconnPumpClockParityTest {

    private fun javaPumpLocal(at: Long, offsetMs: Long, zone: ZoneId): JavaLocalDateTime =
        JavaLocalDateTime.ofInstant(Instant.ofEpochMilli(Math.floorDiv(at + offsetMs, 1000L) * 1000L), zone)

    private fun javaNextHourStart(at: Long, offsetMs: Long, zone: ZoneId): Long {
        val next = JavaLocalDateTime.ofInstant(Instant.ofEpochMilli(at + offsetMs), zone).truncatedTo(ChronoUnit.HOURS).plusHours(1)
        return maxOf(next.atZone(zone).toInstant().toEpochMilli() - offsetMs, at + 1)
    }

    @Test
    fun theClockIsTheSameAsWithJavaTimeAllYear() {
        val differences = mutableListOf<String>()
        var checked = 0
        for (id in ZONES) {
            val javaZone = ZoneId.of(id)
            val zone = TimeZoneContext.System.get(id)
            for (offsetMs in OFFSETS) {
                var at = YEAR_START
                while (at < YEAR_END) {
                    val expected = javaPumpLocal(at, offsetMs, javaZone)
                    val actual = DiaconnPumpEmulator.pumpLocal(at, offsetMs, zone)
                    val same = actual.year == expected.year && actual.month.number == expected.monthValue && actual.day == expected.dayOfMonth &&
                        actual.hour == expected.hour && actual.minute == expected.minute && actual.second == expected.second
                    if (!same) differences += "$id, offset $offsetMs ms, at $at: wall clock $actual, java.time $expected"
                    val nextHour = DiaconnPumpEmulator.nextHourStart(at, offsetMs, zone)
                    val javaNextHour = javaNextHourStart(at, offsetMs, javaZone)
                    if (nextHour != javaNextHour) differences += "$id, offset $offsetMs ms, at $at: next hour $nextHour, java.time $javaNextHour"
                    checked++
                    at += STEP_MS
                }
            }
        }
        assertWithMessage("moments checked").that(checked).isGreaterThan(500_000)
        assertWithMessage("differences to java.time").that(differences.take(10)).isEmpty()
    }

    private companion object {

        /** Whole-hour changes on both halves of the earth, a change of 30 minutes, an offset of 5:45, and none. */
        val ZONES = listOf("Europe/Prague", "America/New_York", "Australia/Lord_Howe", "Asia/Kathmandu", "UTC")

        /** The pump clock as the phone's, a bit behind, ahead by an odd time, and far behind. */
        val OFFSETS = listOf(0L, -30_000L, 45 * 60_000L + 123L, -3 * 3_600_000L)

        /** 2026-01-01 and 2027-01-01, UTC. */
        const val YEAR_START = 1_767_225_600_000L
        const val YEAR_END = 1_798_761_600_000L

        /** 17 minutes and an odd number of milliseconds: every hour of the year is hit at many different minutes. */
        const val STEP_MS = 17 * 60_000L + 7_777L
    }
}
