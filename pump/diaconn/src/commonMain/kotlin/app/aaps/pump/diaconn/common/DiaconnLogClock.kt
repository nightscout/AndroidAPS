package app.aaps.pump.diaconn.common

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.math.abs

/**
 * The times of pump log records that were written while the pump clock was off, found from that clock.
 *
 * The pump clock is a wall clock with no zone, and a record keeps the time of that clock. Read as local time of the
 * phone, as [DiaconnTime.logMillis] does, a record gets a wrong time when the clock is off:
 * - A real G8 (fw 2.50, 2026-12-09) answered 2117-11-11 20:28 after 30 s without its battery. Its clock was right before.
 * - At a change to or from summer time the phone moves by an hour, and the pump clock does not.
 *
 * The clock goes on at the right speed, only from a wrong start. So a record written on the clock that was read is placed
 * by how long before the read it was written. This is exact also across a change of summer time, and for records written
 * after the read, as long as nobody sets the clock.
 *
 * @param pumpClock the pump clock as the pump answered it at [readAt], the phone time of that read
 * @param fromRecord the first record written on the clock that was read, as [orderOf] gives it: the record of a reset.
 * Null: every record was written on the clock that was read.
 * @param before the clock of the records before [fromRecord]. Null: that clock was right, and they keep the local time of
 * the phone.
 */
class DiaconnLogClock(
    private val pumpClock: LocalDateTime,
    private val readAt: Long,
    private val fromRecord: Long? = null,
    private val before: DiaconnLogClock? = null
) {

    /** The time of the record with the time [dttm] ([DiaconnTime.LOG_TIME]), the number [logNum] and the wrap count [wrappingCount]. */
    fun millis(dttm: String, wrappingCount: Int, logNum: Int): Long {
        if (fromRecord != null && orderOf(wrappingCount, logNum) < fromRecord)
            return before?.millis(dttm, wrappingCount, logNum) ?: DiaconnTime.logMillis(dttm)
        val record = DiaconnTime.LOG_TIME.parse(dttm)
        // Both as wall clocks with no zone, so a change of summer time between the two does not count.
        val seconds = pumpClock.toInstant(TimeZone.UTC).epochSeconds - record.toInstant(TimeZone.UTC).epochSeconds
        return readAt - secondsWithinRecordRange(seconds) * 1000L
    }

    /** This clock from the reset [record] on. The records before it were written on [before], see the class. */
    fun fromRecord(record: Long, before: DiaconnLogClock?): DiaconnLogClock =
        DiaconnLogClock(pumpClock, readAt, record, before?.let { DiaconnLogClock(it.pumpClock, it.readAt) })

    /**
     * Whether [other] is the same pump clock, not set between the two reads: both put a record at the same time, within
     * [toleranceSeconds]. A change of summer time on the phone does not count, the pump clock does not change with it.
     */
    fun isSameClockAs(other: DiaconnLogClock, toleranceSeconds: Long): Boolean =
        abs(secondsWithinRecordRange(startSeconds() - other.startSeconds())) <= toleranceSeconds

    /** The pump clock as seconds with no zone, less the phone time of the read: the same while nobody sets the clock. */
    private fun startSeconds(): Long = pumpClock.toInstant(TimeZone.UTC).epochSeconds - readAt / 1000L

    /**
     * The pump keeps the time of a record in 32 bits of seconds from 1970, so a clock after 2106 gives records 2^32 s (136
     * years) earlier. A real G8 whose clock answered 2117-11-11 wrote records of 1981-10-05 (2026-12-09). No record is
     * 68 years old, so a difference is taken within +- 2^31 s.
     */
    private fun secondsWithinRecordRange(seconds: Long): Long {
        val wrapped = ((seconds % RECORD_SECONDS) + RECORD_SECONDS) % RECORD_SECONDS
        return if (wrapped >= RECORD_SECONDS / 2) wrapped - RECORD_SECONDS else wrapped
    }

    override fun toString(): String =
        "pump clock $pumpClock at $readAt, from record ${fromRecord ?: "first"}" + (before?.let { ", before it the $it" } ?: "")

    companion object {

        /** The pump numbers its log 0 until this, then starts again at 0 with a wrap count one higher. */
        const val LOG_NUMBERS = 10000

        /** Where a record is in the pump log, a higher number for a newer record. */
        fun orderOf(wrappingCount: Int, logNum: Int): Long = wrappingCount.toLong() * LOG_NUMBERS + logNum

        /** How many seconds the pump can keep as the time of a record: 32 bits. */
        private const val RECORD_SECONDS = 1L shl 32
    }
}
