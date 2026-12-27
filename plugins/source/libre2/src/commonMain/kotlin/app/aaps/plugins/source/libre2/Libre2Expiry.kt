package app.aaps.plugins.source.libre2

/**
 * Decides which notices about the end of a sensor to show. It has no clock and no
 * Android parts, so it can be tested alone. `Libre2Manager` shows the result.
 *
 * - From [WARN_BEFORE_MS] before the end of wear until the end: "ends soon".
 * - From the end of wear, while the sensor still gives values: "wear time is over". The driver reads such a sensor for up
 *   to [Libre2Sensor.LINK_END_MARGIN_MS] more.
 * - From [endedMillis], when it gives no more values: "has ended", until the user removes the sensor or a newer sensor
 *   takes over. AAPS has no reading in that time, so the alert stays (acceptance A6).
 * - No notice for a sensor while another linked sensor sends values, or when a newer sensor that has not
 *   ended is known. Then the user has already changed the sensor, and a notice would only be noise.
 */
internal object Libre2Expiry {

    /** [endMillis] is the end of wear. [sinceMillis] is when the notice began, for a sensor that has ended. */
    data class Expiring(val serial: String, val endMillis: Long, val sinceMillis: Long = endMillis)

    /** [overtime] is past its wear time and still gives values. [expired] gives no more. Never both. */
    data class Notices(val expiring: Expiring? = null, val overtime: Expiring? = null, val expired: Expiring? = null)

    /** How long before the end of wear the "ends soon" notice comes. */
    const val WARN_BEFORE_MS = 60 * 60 * 1000L

    /** A sensor whose last value is newer than this sends values. Values come every minute. */
    const val RECENT_VALUE_MS = 5 * 60 * 1000L

    /** Longest wait between two checks. */
    const val MAX_WAIT_MS = 15 * 60 * 1000L

    /** End of wear, or null when the start of the sensor is not known yet. */
    fun endMillis(sensor: Libre2Sensor): Long? =
        sensor.start.takeIf { it > 0 }?.let { Libre2Readings.startMillis(it) + sensor.wearMinutes * 60_000L }

    /**
     * When the sensor gives no more values: the end of wear, or later while values still come. Then it is
     * [Libre2StoringSensor.SWITCH_AFTER_MS] after the last good value, the same time after which another sensor may take
     * over, and at most the end of the link ([Libre2Sensor.linkEndMillis]). Null when the start is not known yet.
     *
     * A sensor paired past its end of wear has the same time for its first good value, from [Libre2Sensor.pairedAt] on:
     * the first scan can have none.
     *
     * It depends on the sensor and on [lastGood] only, not on the time of the call, so an alert keeps its start after a
     * restart (acceptance A4).
     */
    fun endedMillis(sensor: Libre2Sensor, lastGood: Long?): Long? {
        val end = endMillis(sensor) ?: return null
        val linkEnd = end + Libre2Sensor.LINK_END_MARGIN_MS
        return when {
            sensor.pairingLostAt > 0                                -> sensor.pairingLostAt.coerceIn(end, linkEnd)
            !sensor.streamingEnabled || sensor.sensorState !in 1..3 -> end
            else                                                    -> (maxOf(lastGood ?: 0L, sensor.pairedAt) + Libre2StoringSensor.SWITCH_AFTER_MS).coerceIn(end, linkEnd)
        }
    }

    /** [lastGood] has the phone time of the last good value per serial. */
    fun notices(sensors: List<Libre2Sensor>, lastGood: Map<String, Long>, now: Long): Notices {
        val ends = sensors.mapNotNull { sensor -> endMillis(sensor)?.let { sensor.serial to it } }

        fun replaced(serial: String, end: Long): Boolean =
            otherSensorSends(sensors, lastGood, serial, now) || ends.any { (other, otherEnd) -> other != serial && otherEnd > end && now < otherEnd }

        val expiring = ends
            .filter { (serial, end) -> now >= end - WARN_BEFORE_MS && now < end && !replaced(serial, end) }
            .minByOrNull { it.second }
        val over = ends
            .filter { (serial, end) -> now >= end && !replaced(serial, end) }
            .maxByOrNull { it.second }
            ?.let { (serial, end) -> Expiring(serial, end, endedMillis(sensors.first { it.serial == serial }, lastGood[serial]) ?: end) }
        return Notices(
            expiring = expiring?.let { Expiring(it.first, it.second) },
            overtime = over?.takeIf { now < it.sinceMillis }?.let { Expiring(it.serial, it.endMillis) },
            expired = over?.takeIf { now >= it.sinceMillis }
        )
    }

    /** True when a linked sensor other than [serial], not ended, gave a good value in the last [RECENT_VALUE_MS]. */
    fun otherSensorSends(sensors: List<Libre2Sensor>, lastGood: Map<String, Long>, serial: String, now: Long): Boolean =
        sensors.any { other ->
            val end = endMillis(other)
            other.serial != serial && end != null && now < end && now - (lastGood[other.serial] ?: 0L) < RECENT_VALUE_MS
        }

    /**
     * True when the user has already put on the next sensor: a newer one that is paired, and that has not ended or failed.
     * Also in its warm-up, when it gives no values yet.
     */
    fun newerSensorPaired(sensors: List<Libre2Sensor>, sensor: Libre2Sensor, now: Long): Boolean =
        sensors.any { other ->
            other.serial != sensor.serial && other.start > sensor.start && other.streamingEnabled && other.pairingLostAt == 0L &&
                other.sensorState in 1..3 && endMillis(other)?.let { now < it } == true
        }

    /**
     * Milliseconds until the result of [notices] can change only because time goes on. At least 1
     * second, at most [MAX_WAIT_MS], so a change of the phone clock is seen.
     */
    fun nextCheckIn(sensors: List<Libre2Sensor>, lastGood: Map<String, Long>, now: Long): Long {
        val times = sensors.mapNotNull(::endMillis).flatMap { listOf(it - WARN_BEFORE_MS, it) } +
            sensors.mapNotNull { endedMillis(it, lastGood[it.serial]) } +
            lastGood.values.filter { it > 0 }.map { it + RECENT_VALUE_MS }
        val next = times.filter { it > now }.minOrNull() ?: return MAX_WAIT_MS
        return (next - now).coerceIn(1000L, MAX_WAIT_MS)
    }
}
