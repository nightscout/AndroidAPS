package app.aaps.pump.omnipod.common.util

import com.google.common.truth.Truth.assertWithMessage
import kotlinx.datetime.number
import org.junit.jupiter.api.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * [localDateTimeAt] against the `Calendar` code it replaced. That code gave the pod its basal slot (`ProgramBasalUtil`)
 * and its activation date (`SetUniqueIdCommand`), so a different field here is a different dose time.
 *
 * Zones with summer time on both halves of the world, a half-hour summer time (Lord Howe), a clock change at midnight
 * (Santiago), offsets of a quarter and a half hour, +14 h and none. A time every 433 s over two years, so each second of
 * the minute and each hour around a clock change comes up.
 */
class PodLocalTimeParityTest {

    @Test
    fun theLocalTimeIsTheOneCalendarGave() {
        val saved = TimeZone.getDefault()
        try {
            for (zone in ZONES) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                val calendar = Calendar.getInstance()
                var time = START
                while (time < END) {
                    calendar.timeInMillis = time
                    val local = localDateTimeAt(time)
                    val expected = listOf(
                        calendar[Calendar.YEAR], calendar[Calendar.MONTH] + 1, calendar[Calendar.DATE],
                        calendar[Calendar.HOUR_OF_DAY], calendar[Calendar.MINUTE], calendar[Calendar.SECOND]
                    )
                    val actual = listOf(local.year, local.month.number, local.day, local.hour, local.minute, local.second)
                    if (actual != expected) assertWithMessage("$zone at $time").that(actual).isEqualTo(expected)
                    time += STEP
                }
            }
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    private companion object {

        val ZONES = listOf(
            "Europe/Prague", "America/New_York", "Australia/Sydney", "Australia/Lord_Howe", "America/Santiago",
            "Asia/Kolkata", "Asia/Kathmandu", "America/St_Johns", "Pacific/Chatham", "Pacific/Kiritimati", "UTC"
        )
        const val START = 1_735_689_600_000L // 2025-01-01T00:00:00Z
        const val END = 1_798_761_600_000L // 2027-01-01T00:00:00Z
        const val STEP = 433_000L
    }
}
