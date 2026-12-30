package app.aaps.pump.diaconn.common

import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class DiaconnLogClockTest {

    /** A real G8 after 30 s without its battery (2026-12-09): it answered this at [READ_AT], 22:24:11 in Prague. */
    private val afterBatteryChange = LocalDateTime(2117, 11, 11, 20, 28, 19)

    @Test
    fun aRecordAfterTheResetIsPlacedByHowLongBeforeTheClockReadItWasWritten() {
        val clock = DiaconnLogClock(afterBatteryChange, READ_AT, fromRecord = DiaconnLogClock.orderOf(0, 4350))

        assertEquals(READ_AT - (4 * 60 + 19) * 1000L, clock.millis("2117-11-11 20:24:00", wrappingCount = 0, logNum = 4352))
    }

    @Test
    fun theResetRecordItselfIsOnTheClockThatWasRead() {
        val clock = DiaconnLogClock(afterBatteryChange, READ_AT, fromRecord = DiaconnLogClock.orderOf(0, 4350))

        assertEquals(READ_AT - 8 * 60 * 1000L, clock.millis("2117-11-11 20:20:19", wrappingCount = 0, logNum = 4350))
    }

    @Test
    fun aRecordBeforeTheResetKeepsTheLocalTimeOfThePhone() {
        val clock = DiaconnLogClock(afterBatteryChange, READ_AT, fromRecord = DiaconnLogClock.orderOf(0, 4350))

        assertEquals(DiaconnTime.logMillis("2026-12-09 22:16:29"), clock.millis("2026-12-09 22:16:29", wrappingCount = 0, logNum = 4349))
    }

    @Test
    fun withoutAResetEveryRecordIsOnTheClockThatWasRead() {
        val clock = DiaconnLogClock(afterBatteryChange, READ_AT, fromRecord = null)

        assertEquals(READ_AT - 60 * 60 * 1000L, clock.millis("2117-11-11 19:28:19", wrappingCount = 0, logNum = 1))
    }

    @Test
    fun aRecordOfTheWrapBeforeComesBeforeTheReset() {
        val clock = DiaconnLogClock(afterBatteryChange, READ_AT, fromRecord = DiaconnLogClock.orderOf(1, 3))

        assertEquals(DiaconnTime.logMillis("2026-12-09 22:16:29"), clock.millis("2026-12-09 22:16:29", wrappingCount = 0, logNum = 9998))
        assertEquals(READ_AT - 10 * 1000L, clock.millis("2117-11-11 20:28:09", wrappingCount = 1, logNum = 5))
    }

    @Test
    fun aRecordTimePastTheSecondsThePumpCanKeepIsFound() {
        // The same G8 at 22:47:25 in Prague. Its reset record says 1981-10-05 13:59:31, 2^32 s before its clock went: it
        // was the battery change, which the user ended at about 22:23.
        val readAt = 1_796_852_845_457L
        val clock = DiaconnLogClock(LocalDateTime(2117, 11, 11, 20, 51, 32), readAt, fromRecord = DiaconnLogClock.orderOf(0, 4359))

        assertEquals(Instant.parse("2026-12-09T21:23:40.457Z").toEpochMilliseconds(), clock.millis("1981-10-05 13:59:31", wrappingCount = 0, logNum = 4359))
    }

    @Test
    fun theEndOfSummerTimeDoesNotMoveARecord() {
        // Prague went from 03:00 summer time back to 02:00 at 01:00 UTC on 2026-10-25. The pump clock did not, so at
        // 01:30 UTC it showed 03:30. A record it wrote at 00:50 UTC shows 02:50, which runs twice that night.
        val readAt = Instant.parse("2026-10-25T01:30:00Z").toEpochMilliseconds()
        val clock = DiaconnLogClock(LocalDateTime(2026, 10, 25, 3, 30, 0), readAt, fromRecord = null)

        assertEquals(Instant.parse("2026-10-25T00:50:00Z").toEpochMilliseconds(), clock.millis("2026-10-25 02:50:00", wrappingCount = 0, logNum = 7))
    }

    @Test
    fun aRecordAfterTheReadIsPlacedByTheSameClock() {
        // The pump refused the clock setting while an extended bolus ran, and wrote a bolus 10 minutes after the read.
        val clock = DiaconnLogClock(afterBatteryChange, READ_AT)

        assertEquals(READ_AT + 10 * 60 * 1000L, clock.millis("2117-11-11 20:38:19", wrappingCount = 0, logNum = 4370))
    }

    @Test
    fun aRecordBeforeASecondResetIsOnTheClockOfTheReadBefore() {
        // The clock of the first read was still off, and the pump reset again before the next read.
        val first = DiaconnLogClock(afterBatteryChange, READ_AT, fromRecord = DiaconnLogClock.orderOf(0, 4350))
        val readAt = READ_AT + 60 * 60 * 1000L
        val clock = DiaconnLogClock(LocalDateTime(2117, 11, 11, 20, 5, 0), readAt).fromRecord(DiaconnLogClock.orderOf(0, 4380), before = first)

        // Written on the first clock 20 minutes after its read, and on the new one 5 minutes before the second read.
        assertEquals(READ_AT + 20 * 60 * 1000L, clock.millis("2117-11-11 20:48:19", wrappingCount = 0, logNum = 4370))
        assertEquals(readAt - 5 * 60 * 1000L, clock.millis("2117-11-11 20:00:00", wrappingCount = 0, logNum = 4381))
    }

    @Test
    fun aClockThatNobodySetIsTheSameAtTheNextRead() {
        val first = DiaconnLogClock(afterBatteryChange, READ_AT)
        val later = DiaconnLogClock(LocalDateTime(2117, 11, 11, 21, 28, 21), READ_AT + 60 * 60 * 1000L)

        assertEquals(true, first.isSameClockAs(later, toleranceSeconds = 60))
    }

    @Test
    fun aClockSetBetweenTheReadsIsNotTheSame() {
        val first = DiaconnLogClock(afterBatteryChange, READ_AT)
        // The user set it to the right time, 22:30 in Prague, a few minutes later.
        val later = DiaconnLogClock(LocalDateTime(2026, 12, 9, 22, 30, 0), Instant.parse("2026-12-09T21:30:00Z").toEpochMilliseconds())

        assertEquals(false, first.isSameClockAs(later, toleranceSeconds = 60))
    }

    @Test
    fun theEndOfSummerTimeDoesNotMakeAnotherClock() {
        // The pump clock an hour off since the end of summer time, read before and after the second 02:00 of the night.
        val first = DiaconnLogClock(LocalDateTime(2026, 10, 25, 3, 30, 0), Instant.parse("2026-10-25T01:30:00Z").toEpochMilliseconds())
        val later = DiaconnLogClock(LocalDateTime(2026, 10, 25, 5, 0, 0), Instant.parse("2026-10-25T03:00:00Z").toEpochMilliseconds())

        assertEquals(true, first.isSameClockAs(later, toleranceSeconds = 60))
    }

    private companion object {

        val READ_AT = Instant.parse("2026-12-09T21:24:11Z").toEpochMilliseconds()
    }
}
