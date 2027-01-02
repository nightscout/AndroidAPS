package app.aaps.pump.tandem.common.util

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

fun LocalDateTime.Companion.now(): LocalDateTime =
    Clock.System.now()
        .toLocalDateTime(TimeZoneContext.System.currentTimeZone())

fun LocalDateTime.Companion.nowUTC(): LocalDateTime =
    Clock.System.now()
        .toLocalDateTime(TimeZone.UTC)

operator fun LocalDateTime.minus(other: LocalDateTime): Duration =
    this.toInstant(TimeZone.UTC) -
        other.toInstant(TimeZone.UTC)

operator fun LocalDateTime.plus(duration: Duration): LocalDateTime =
    (this.toInstant(TimeZone.UTC) + duration)
        .toLocalDateTime(TimeZone.UTC)

operator fun LocalDateTime.minus(duration: Duration): LocalDateTime =
    (this.toInstant(TimeZone.UTC) - duration)
        .toLocalDateTime(TimeZone.UTC)

fun LocalDateTime.plusSeconds(seconds: Long): LocalDateTime =
    this + seconds.seconds

fun LocalDateTime.plusMinutes(minutes: Long): LocalDateTime =
    this + minutes.minutes

fun LocalDateTime.plusHours(hours: Long): LocalDateTime =
    this + hours.hours

fun LocalDateTime.minusSeconds(seconds: Long): LocalDateTime =
    this - seconds.seconds

fun LocalDateTime.minusMinutes(minutes: Long): LocalDateTime =
    this - minutes.minutes

fun LocalDateTime.minusHours(hours: Long): LocalDateTime =
    this - hours.hours

fun LocalDateTime.Companion.fromEpochMilliseconds(
    millis: Long,
    timeZone: TimeZone = TimeZoneContext.System.currentTimeZone()
): LocalDateTime =
    Instant.fromEpochMilliseconds(millis).toLocalDateTime(timeZone)

fun LocalDateTime.Companion.fromInstant(
    instant: Instant,
    timeZone: TimeZone = TimeZoneContext.System.currentTimeZone()
): LocalDateTime =
    instant.toLocalDateTime(timeZone)


fun LocalDateTime.toEpochMilliseconds(
    timeZone: TimeZone = TimeZoneContext.System.currentTimeZone()
): Long =
    this.toInstant(timeZone).toEpochMilliseconds()