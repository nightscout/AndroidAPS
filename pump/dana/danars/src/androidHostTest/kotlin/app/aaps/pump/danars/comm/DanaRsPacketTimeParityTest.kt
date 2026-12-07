package app.aaps.pump.danars.comm

import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.database.DanaHistoryRecordDao
import app.aaps.pump.danars.DanaRSTestBase
import com.google.common.truth.Truth.assertWithMessage
import org.joda.time.DateTime
import org.joda.time.DateTimeZone
import org.joda.time.LocalDate
import org.joda.time.LocalDateTime
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.whenever
import java.time.Instant
import java.time.ZoneId
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/**
 * The times the Dana RS packets read and write, compared with the joda code they had before the driver moved to shared
 * code. [Joda] is a copy of that code, kept here as the oracle.
 *
 * Every case runs in time zones with and without daylight saving: half-hour offsets (Kolkata, St. John's), a half-hour
 * daylight saving (Lord Howe), a change at midnight (Santiago) and a +12:45 offset (Chatham). The times are every 20
 * minutes over the two days around each clock change of 2024 and 2025, and the local times inside each gap and each
 * overlap. Past dates only: the time zone data of the JVM and of joda can differ for the years to come.
 *
 * Where joda threw, the packet must fail too, unless the test says otherwise.
 */
class DanaRsPacketTimeParityTest : DanaRSTestBase() {

    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var detailedBolusInfoStorage: DetailedBolusInfoStorage
    @Mock lateinit var temporaryBasalStorage: TemporaryBasalStorage
    @Mock lateinit var danaHistoryRecordDao: DanaHistoryRecordDao

    private val javaZone: TimeZone = TimeZone.getDefault()
    private val jodaZone: DateTimeZone = DateTimeZone.getDefault()

    @AfterEach
    fun restoreZones() {
        TimeZone.setDefault(javaZone)
        DateTimeZone.setDefault(jodaZone)
        SystemTimeZone.invalidate()
    }

    // --- Times to test ---

    private class Local(val year: Int, val month: Int, val day: Int, val hour: Int, val minute: Int, val second: Int) {

        override fun toString() = "%04d-%02d-%02d %02d:%02d:%02d".format(year, month, day, hour, minute, second)
    }

    /** Every 20 minutes (and 37 s) over the two days around each clock change of 2024 and 2025 in [zone], and some plain days. */
    private fun instants(zone: String): List<Long> {
        val result = mutableListOf<Long>()
        transitions(zone).forEach { change ->
            var t = change - DAY + 37_000L
            while (t <= change + DAY) {
                result += t
                t += STEP
            }
        }
        PLAIN_DAYS.forEach { result += Instant.parse(it).toEpochMilli() }
        return result
    }

    /** The phone times of [instants] in [zone], and the local times inside each gap and each overlap. */
    private fun locals(zone: String): List<Local> {
        val id = ZoneId.of(zone)
        val result = instants(zone).map { Instant.ofEpochMilli(it).atZone(id).toLocalDateTime().toLocal() }.toMutableList()
        var from = Instant.parse(FROM)
        while (true) {
            val change = id.rules.nextTransition(from) ?: break
            if (change.instant >= Instant.parse(TO)) break
            // In a gap the clock jumps from before to after; in an overlap it goes back from before to after
            var local = if (change.isGap) change.dateTimeBefore else change.dateTimeAfter
            val end = if (change.isGap) change.dateTimeAfter else change.dateTimeBefore
            while (local < end) {
                result += local.toLocal()
                local = local.plusMinutes(10)
            }
            from = change.instant
        }
        return result
    }

    private fun java.time.LocalDateTime.toLocal() = Local(year, monthValue, dayOfMonth, hour, minute, second)

    private fun transitions(zone: String): List<Long> {
        val result = mutableListOf<Long>()
        var from = Instant.parse(FROM)
        while (true) {
            val change = ZoneId.of(zone).rules.nextTransition(from) ?: break
            if (change.instant >= Instant.parse(TO)) break
            result += change.instant.toEpochMilli()
            from = change.instant
        }
        return result
    }

    private fun inEveryZone(block: (zone: String) -> Unit) {
        for (zone in ZONES) {
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            DateTimeZone.setDefault(DateTimeZone.forID(zone))
            // The packets read the zone through SystemTimeZone, which keeps it for 10 s
            SystemTimeZone.invalidate()
            block(zone)
        }
    }

    // --- Comparing ---

    private fun <T> outcome(block: () -> T): Result<T> = runCatching(block)

    /** Equal values, or a failure where joda failed. */
    private fun <T> assertSame(what: String, joda: Result<T>, packet: Result<T>) {
        val expected = joda.getOrNull()
        if (joda.isFailure)
            assertWithMessage("$what: joda threw ${joda.exceptionOrNull()}, the packet gave ${packet.getOrNull().show()}").that(packet.isFailure).isTrue()
        else
            assertWithMessage("$what: the packet ${packet.exceptionOrNull()?.let { "threw $it" } ?: "gave ${packet.getOrNull().show()}"}, joda ${expected.show()}")
                .that(packet.getOrNull().show()).isEqualTo(expected.show())
    }

    private fun Any?.show(): String = when (this) {
        is ByteArray -> joinToString(" ") { (it.toInt() and 0xFF).toString() }
        else         -> toString()
    }

    private fun pumpTimeReply(local: Local, extra: ByteArray = ByteArray(0)): ByteArray =
        byteArrayOf(0, 0, (local.year - 2000).toByte(), local.month.toByte(), local.day.toByte(), local.hour.toByte(), local.minute.toByte(), local.second.toByte()) + extra

    // --- The cases ---

    @Test
    fun aDateAndTimeFromThePumpIsReadAsBefore() {
        val packet = DanaRSPacketOptionGetPumpTime(aapsLogger, dateUtil, danaPump)
        inEveryZone { zone ->
            for (local in locals(zone)) {
                val bytes = pumpTimeReply(local)
                assertSame("$zone $local dateTimeSecFromBuff", outcome { Joda.dateTimeSec(local) }, outcome { packet.dateTimeSecFromBuff(bytes, 0) })
            }
        }
    }

    @Test
    fun theStartOfADayFromThePumpIsReadAsBefore() {
        val packet = DanaRSPacketOptionGetPumpTime(aapsLogger, dateUtil, danaPump)
        inEveryZone { zone ->
            for (local in locals(zone)) {
                val bytes = byteArrayOf((local.year - 2000).toByte(), local.month.toByte(), local.day.toByte())
                assertSame("$zone $local dateFromBuff", outcome { Joda.startOfDay(local) }, outcome { packet.dateFromBuff(bytes, 0) })
            }
        }
    }

    @Test
    fun aDateIsValidAsBefore() {
        for (year in listOf(2000, 2023, 2024, 2100))
            for (month in 0..13)
                for (day in 0..32)
                    for ((hour, minute, second) in listOf(Triple(0, 0, 0), Triple(23, 59, 59), Triple(24, 0, 0), Triple(0, 60, 0), Triple(0, 0, 60)))
                        assertSame(
                            "$year-$month-$day $hour:$minute:$second isValidDateTime",
                            outcome { Joda.isValidDateTime(year, month, day, hour, minute, second) },
                            outcome { DanaRSPacket.isValidDateTime(year, month, day, hour, minute, second) }
                        )
    }

    @Test
    fun thePumpClockIsReadAsBefore() {
        inEveryZone { zone ->
            for (local in locals(zone)) {
                val packet = DanaRSPacketOptionGetPumpTime(aapsLogger, dateUtil, danaPump)
                assertSame(
                    "$zone $local get pump time",
                    outcome { Joda.localTimeToMillis(LocalDateTime(local.year, local.month, local.day, local.hour, local.minute, local.second)) },
                    outcome { packet.handleMessage(pumpTimeReply(local)); danaPump.pumpTime }
                )
            }
        }
    }

    @Test
    fun thePumpUtcClockIsReadAsBefore() {
        inEveryZone { zone ->
            for (local in locals(zone)) {
                val packet = DanaRSPacketOptionGetPumpUTCAndTimeZone(aapsLogger, dateUtil).also { it.danaPump = danaPump }
                assertSame(
                    "$zone $local get pump UTC time",
                    outcome { DateTime(local.year, local.month, local.day, local.hour, local.minute, local.second, DateTimeZone.UTC).millis },
                    outcome { packet.handleMessage(pumpTimeReply(local, byteArrayOf(2))); danaPump.pumpTime }
                )
            }
        }
    }

    @Test
    fun thePumpClockIsSetAsBefore() {
        inEveryZone { zone ->
            for (time in instants(zone)) {
                assertSame("$zone $time set pump time", outcome { Joda.localFields(time) }, outcome { DanaRSPacketOptionSetPumpTime(aapsLogger, dateUtil).with(time).getRequestParams() })
                assertSame(
                    "$zone $time set pump UTC time",
                    outcome { Joda.utcFields(time) + byteArrayOf(3) },
                    outcome { DanaRSPacketOptionSetPumpUTCAndTimeZone(aapsLogger, dateUtil).with(time, 3).getRequestParams() }
                )
            }
        }
    }

    @Test
    fun anEventIsWrittenToThePumpHistoryAsBefore() {
        inEveryZone { zone ->
            for (usingUtc in listOf(false, true)) {
                danaPump.hwModel = if (usingUtc) 0x09 else 0x05 // a Dana-i keeps UTC, a Dana RS local time
                for (time in instants(zone)) {
                    val request = outcome { DanaRSPacketAPSSetEventHistory(aapsLogger, dateUtil, danaPump).with(DanaPump.HistoryEntry.CARBS.value, time, 5, 0).getRequestParams() }
                    assertSame(
                        "$zone $time utc=$usingUtc set event history",
                        outcome { if (usingUtc) Joda.utcFields(time) else Joda.localFields(time) },
                        request.map { it.copyOfRange(1, 7) }
                    )
                }
            }
        }
    }

    @Test
    fun theEventHistoryIsAskedFromTheSameTimeAsBefore() {
        whenever(dateUtil.now()).thenReturn(Long.MAX_VALUE)
        inEveryZone { zone ->
            for (usingUtc in listOf(false, true)) {
                danaPump.hwModel = if (usingUtc) 0x09 else 0x05 // a Dana-i keeps UTC, a Dana RS local time
                for (time in instants(zone)) {
                    val packet = DanaRSPacketAPSHistoryEvents(aapsLogger, dateUtil, rxBus, rh, danaPump, detailedBolusInfoStorage, temporaryBasalStorage, preferences, pumpSync)
                    assertSame(
                        "$zone $time utc=$usingUtc history events from",
                        outcome { if (usingUtc) Joda.utcFields(time) else Joda.localFields(time) },
                        outcome { packet.with(time).getRequestParams() }
                    )
                }
            }
        }
    }

    @Test
    fun theHistoryIsAskedFromTheSameTimeAsBefore() {
        inEveryZone { zone ->
            for (time in instants(zone)) {
                val packet = DanaRSPacketHistoryBolus(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump)
                assertSame("$zone $time history from", outcome { Joda.calendarFields(time) }, outcome { packet.with(time).getRequestParams() })
            }
        }
    }

    @Test
    fun aHistoryRecordHasTheSameTimeAsBefore() {
        inEveryZone { zone ->
            for (usingUtc in listOf(false, true)) {
                danaPump.hwModel = if (usingUtc) 0x09 else 0x05 // a Dana-i keeps UTC, a Dana RS local time
                for (local in locals(zone)) {
                    val year = local.year - 2000
                    // A prime record: the time with seconds
                    val prime = byteArrayOf(0, 0, 0x04, year.toByte(), local.month.toByte(), local.day.toByte(), local.hour.toByte(), local.minute.toByte(), local.second.toByte(), 0, 0, 50)
                    assertSame(
                        "$zone $local utc=$usingUtc prime record",
                        outcome { Joda.historyTime(local, usingUtc, withSeconds = true) },
                        outcome { DanaRSPacketHistoryBolus(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).also { it.handleMessage(prime) }.danaRHistoryRecord.timestamp }
                    )
                    // A bolus record: the time without seconds (that byte is the duration)
                    val bolus = byteArrayOf(0, 0, 0x02, year.toByte(), local.month.toByte(), local.day.toByte(), local.hour.toByte(), local.minute.toByte(), 0, 0x80.toByte(), 0, 50)
                    assertSame(
                        "$zone $local utc=$usingUtc bolus record",
                        outcome { Joda.historyTime(local, usingUtc, withSeconds = false) },
                        outcome { DanaRSPacketHistoryBolus(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).also { it.handleMessage(bolus) }.danaRHistoryRecord.timestamp }
                    )
                    // A daily total: the date only, at the start of that day
                    val daily = byteArrayOf(0, 0, 0x03, year.toByte(), local.month.toByte(), local.day.toByte(), 0, 100, 0, 50, 0, 0)
                    assertSame(
                        "$zone $local utc=$usingUtc daily record",
                        outcome { Joda.startOfDay(local) },
                        outcome { DanaRSPacketHistoryBolus(aapsLogger, dateUtil, rxBus, danaHistoryRecordDao, pumpSync, danaPump).also { it.handleMessage(daily) }.danaRHistoryRecord.timestamp }
                    )
                }
            }
        }
    }

    @Test
    fun theLastBolusTimeIsTheSameAsBefore() {
        inEveryZone { zone ->
            for (usingUtc in listOf(false, true)) {
                danaPump.hwModel = if (usingUtc) 0x09 else 0x05 // a Dana-i keeps UTC, a Dana RS local time
                for (now in instants(zone)) {
                    whenever(dateUtil.now()).thenReturn(now)
                    val nowLocal = Instant.ofEpochMilli(now).atZone(if (usingUtc) ZoneId.of("UTC") else ZoneId.of(zone))
                    // Now, a time later today, the start and the end of a day, and the times around the change
                    val times = listOf(nowLocal.hour to nowLocal.minute, (nowLocal.hour + 1) % 24 to 10, 0 to 0, 23 to 59, 2 to 30, 3 to 0, 1 to 59)
                    for ((hour, minute) in times) {
                        val reply = ByteArray(14).also { it[6] = hour.toByte(); it[7] = minute.toByte(); it[8] = 25 }
                        assertSame(
                            "$zone now=$now utc=$usingUtc last bolus at $hour:$minute",
                            outcome { Joda.lastBolusTime(now, hour, minute, usingUtc) },
                            outcome { DanaRSPacketBolusGetStepBolusInformation(aapsLogger, dateUtil, danaPump).handleMessage(reply); danaPump.lastBolusTime }
                        )
                    }
                }
            }
        }
    }

    /** The joda code of the packets before the move, unchanged. */
    private object Joda {

        fun localTimeToMillis(local: LocalDateTime): Long {
            val existing = if (DateTimeZone.getDefault().isLocalDateTimeGap(local)) local.plusHours(1) else local
            return existing.toDateTime().millis
        }

        fun isValidDateTime(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Boolean =
            month in 1..12 && day in 1..LocalDate(year, month, 1).dayOfMonth().maximumValue && hour in 0..23 && minute in 0..59 && second in 0..59

        fun dateTimeSec(local: Local): Long =
            if (!isValidDateTime(local.year, local.month, local.day, local.hour, local.minute, local.second)) 0L
            else localTimeToMillis(LocalDateTime(local.year, local.month, local.day, local.hour, local.minute, local.second))

        fun startOfDay(local: Local): Long = LocalDate(local.year, local.month, local.day).toDateTimeAtStartOfDay().millis

        private fun fields(date: DateTime): ByteArray = byteArrayOf(
            (date.year - 2000 and 0xff).toByte(), (date.monthOfYear and 0xff).toByte(), (date.dayOfMonth and 0xff).toByte(),
            (date.hourOfDay and 0xff).toByte(), (date.minuteOfHour and 0xff).toByte(), (date.secondOfMinute and 0xff).toByte()
        )

        fun localFields(time: Long): ByteArray = fields(DateTime(time))

        fun utcFields(time: Long): ByteArray = fields(DateTime(time).withZone(DateTimeZone.UTC))

        fun calendarFields(time: Long): ByteArray {
            val cal = GregorianCalendar()
            cal.timeInMillis = time
            return byteArrayOf(
                (cal[Calendar.YEAR] - 1900 - 100 and 0xff).toByte(), (cal[Calendar.MONTH] + 1 and 0xff).toByte(), (cal[Calendar.DAY_OF_MONTH] and 0xff).toByte(),
                (cal[Calendar.HOUR_OF_DAY] and 0xff).toByte(), (cal[Calendar.MINUTE] and 0xff).toByte(), (cal[Calendar.SECOND] and 0xff).toByte()
            )
        }

        fun historyTime(local: Local, usingUtc: Boolean, withSeconds: Boolean): Long {
            val second = if (withSeconds) local.second else 0
            return if (usingUtc) DateTime(local.year, local.month, local.day, local.hour, local.minute, second, DateTimeZone.UTC).millis
            else DateTime(localTimeToMillis(LocalDateTime(local.year, local.month, local.day, local.hour, local.minute, second))).millis
        }

        /**
         * One change on purpose, after the move: on the day the clock goes forward, joda moved a time in the gap (02:30 to
         * 03:30) and kept the move when it went back a day, though 02:30 of the day before exists, so the last bolus was
         * an hour off. The packet takes the pump's time on the day before, so the oracle does too (the `withTime` after
         * `minusDays`). See the step bolus information test.
         */
        fun lastBolusTime(now: Long, hours: Int, minutes: Int, usingUtc: Boolean): Long {
            val zone = if (usingUtc) DateTimeZone.UTC else DateTimeZone.getDefault()
            val today = DateTime(now, zone).withTime(hours, minutes, 0, 0)
            return if (today.millis > now + 5 * 60_000L) today.minusDays(1).withTime(hours, minutes, 0, 0).millis else today.millis
        }
    }

    companion object {

        private val ZONES = listOf(
            "UTC", "Europe/Prague", "America/New_York", "Australia/Sydney", "Asia/Kolkata",
            "America/St_Johns", "Australia/Lord_Howe", "America/Santiago", "Pacific/Chatham"
        )

        private const val FROM = "2024-01-01T00:00:00Z"
        private const val TO = "2026-01-01T00:00:00Z"
        private const val DAY = 24 * 60 * 60_000L
        private const val STEP = 20 * 60_000L

        /** A leap day, a year end, a new year and a month end. */
        private val PLAIN_DAYS = listOf("2024-02-29T12:34:56Z", "2024-12-31T23:59:59Z", "2025-01-01T00:00:00Z", "2025-06-30T23:30:00Z")
    }
}
