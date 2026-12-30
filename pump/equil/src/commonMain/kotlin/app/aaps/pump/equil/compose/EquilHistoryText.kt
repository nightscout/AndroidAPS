package app.aaps.pump.equil.compose

import app.aaps.core.data.format.NumberFormat
import app.aaps.core.data.format.roundHalfUpAsText
import app.aaps.core.data.time.SystemTimeZone
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * The times and amounts of the history screen, with the same text as `SimpleDateFormat` and `String.format` gave on
 * Android before (`EquilHistoryTextParityTest`).
 */
object EquilHistoryText {

    private val DATE_TIME = LocalDateTime.Format {
        year(); char('-'); monthNumber(); char('-'); day(); char(' ')
        hour(); char(':'); minute(); char(':'); second()
    }

    private val THREE_DECIMALS = NumberFormat.withDecimals(3)

    /** The wall clock time of [millis] in [zone] as "2026-12-13 00:04:38", the old `yyyy-MM-dd HH:mm:ss`. */
    fun dateTime(millis: Long, zone: TimeZone = SystemTimeZone.current()): String =
        Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone).format(DATE_TIME)

    /**
     * [value] with three decimals and the decimal separator of the phone, as `"%.3f".format(value)` wrote it. That
     * rounds the shortest text of the double half up, so 0.0375 shows as 0.038 (`roundHalfUpAsText`).
     */
    fun threeDecimals(value: Double): String = THREE_DECIMALS.format(roundHalfUpAsText(value, 3))

    /** [value] as `"%.3f".format(value)` wrote a Float: the formatter widened it to a Double first, as this does. */
    fun threeDecimals(value: Float): String = threeDecimals(value.toDouble())
}
