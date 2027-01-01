package app.aaps.pump.medtrum

import com.google.common.truth.Truth.assertWithMessage
import kotlinx.datetime.TimeZone
import org.junit.jupiter.api.Test
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone as JavaTimeZone

/** The rate of the profile now is found by the minute of the local day. It was read with Java's calendar before. */
class MinuteOfDayParityTest {

    private fun asJavaDidIt(timestamp: Long, zone: String): Int =
        GregorianCalendar(JavaTimeZone.getTimeZone(zone)).run {
            timeInMillis = timestamp
            get(Calendar.HOUR_OF_DAY) * 60 + get(Calendar.MINUTE)
        }

    @Test
    fun theMinuteIsTheSameOverAYear() {
        // Also half-hour offsets, a summer time of half an hour and a change at midnight
        for (zone in listOf("UTC", "Europe/Prague", "America/New_York", "Asia/Kolkata", "Australia/Lord_Howe", "America/Santiago")) {
            val kotlinZone = TimeZone.of(zone)
            for (step in 0..(365 * 24 * 60 / 7)) {
                val time = START + step * 7 * 60_000L
                val minute = MedtrumPump.minuteOfDay(time, kotlinZone)
                if (minute != asJavaDidIt(time, zone)) assertWithMessage("$zone $time").that(minute).isEqualTo(asJavaDidIt(time, zone))
            }
        }
    }

    private companion object {

        const val START = 1_767_225_600_000L // 2026-01-01T00:00:00Z
    }
}
