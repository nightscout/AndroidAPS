package app.aaps.pump.danars.comm

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.datetime.TimeZoneContext

/**
 * The pump's local times as moments, with fixed expected values. These tests run on every platform, so they check the
 * zone rules of iOS too, not only those of the JVM. `DanaRsPacketTimeParityTest` compares the same code with the old
 * joda code, on the JVM only.
 *
 * Every date is in the past, so a change of the zone rules for the future cannot change the result.
 */
class DanaRsPacketTimeTest {

    private val prague = TimeZoneContext.System.get("Europe/Prague")

    /** Chile moves the clock at midnight. */
    private val santiago = TimeZoneContext.System.get("America/Santiago")

    private fun millis(utc: String): Long = Instant.parse(utc).toEpochMilliseconds()

    @Test
    fun localTimeInWinterAndInSummer() {
        assertEquals(millis("2025-01-15T09:30:00Z"), DanaRSPacket.localTimeToMillis(LocalDateTime(2025, 1, 15, 10, 30, 0), prague))
        assertEquals(millis("2025-07-15T08:30:00Z"), DanaRSPacket.localTimeToMillis(LocalDateTime(2025, 7, 15, 10, 30, 0), prague))
    }

    @Test
    fun localTimeInUtc() {
        assertEquals(millis("2025-07-15T10:30:00Z"), DanaRSPacket.localTimeToMillis(LocalDateTime(2025, 7, 15, 10, 30, 0), TimeZone.UTC))
    }

    @Test
    fun timeInTheSpringGapIsTheNextHour() {
        // 2025-03-30 in Prague the clock goes from 02:00 to 03:00. A pump clock that has not moved yet says 02:30.
        assertEquals(millis("2025-03-30T01:30:00Z"), DanaRSPacket.localTimeToMillis(LocalDateTime(2025, 3, 30, 2, 30, 0), prague))
    }

    @Test
    fun timeInTheAutumnOverlapIsTheFirstOne() {
        // 2025-10-26 in Prague the clock goes from 03:00 back to 02:00, so 02:30 comes twice. The first is summer time.
        assertEquals(millis("2025-10-26T00:30:00Z"), DanaRSPacket.localTimeToMillis(LocalDateTime(2025, 10, 26, 2, 30, 0), prague))
    }

    @Test
    fun dateTimeFromTheSixBytesOfARecord() {
        // The record starts after the type and the opcode: year - 2000, month, day, hour, minute, second
        val buff = byteArrayOf(0, 0, 25, 1, 15, 10, 30, 5)
        assertEquals(millis("2025-01-15T09:30:05Z"), DanaRSPacket().dateTimeSecFromBuff(buff, 0, prague))
    }

    @Test
    fun dateTimeThatIsNoDateIsZero() {
        // All zero (#5169) and an hour of 190 (corrupted data) have both come from real pumps
        assertEquals(0L, DanaRSPacket().dateTimeSecFromBuff(ByteArray(8), 0, prague))
        assertEquals(0L, DanaRSPacket().dateTimeSecFromBuff(byteArrayOf(0, 0, 25, 1, 15, 190.toByte(), 30, 5), 0, prague))
    }

    @Test
    fun dayStartsAtTheFirstTimeThatExists() {
        assertEquals(millis("2025-01-14T23:00:00Z"), DanaRSPacket().dateFromBuff(byteArrayOf(25, 1, 15), 0, prague))
        // 2025-09-07 in Santiago the clock goes from 00:00 to 01:00, so the day starts at 01:00 (-03:00)
        assertEquals(millis("2025-09-07T04:00:00Z"), DanaRSPacket().dateFromBuff(byteArrayOf(25, 9, 7), 0, santiago))
    }

    @Test
    fun timeBytesAreTheLocalTimeInTheZone() {
        val time = millis("2025-07-15T08:30:05Z")
        assertContentEquals(byteArrayOf(25, 7, 15, 10, 30, 5), DanaRSPacket.timeBytes(time, prague))
        assertContentEquals(byteArrayOf(25, 7, 15, 8, 30, 5), DanaRSPacket.timeBytes(time, TimeZone.UTC))
    }
}
