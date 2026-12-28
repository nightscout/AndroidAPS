package app.aaps.pump.omnipod.common.util

import app.aaps.core.data.time.systemUtcOffsetAt
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * The phone's local date and time at [epochMillis], as `Calendar.getInstance()` gave it: the offset of the system time
 * zone at that moment ([systemUtcOffsetAt]) added to the time. On Android that offset is
 * `TimeZone.getDefault().getOffset(epochMillis)`, which is what `Calendar` used, so the pod gets the same basal slot
 * and the same activation date as before. `PodLocalTimeParityTest` checks it against `Calendar`.
 */
fun localDateTimeAt(epochMillis: Long): LocalDateTime =
    Instant.fromEpochMilliseconds(epochMillis + systemUtcOffsetAt(epochMillis)).toLocalDateTime(TimeZone.UTC)
