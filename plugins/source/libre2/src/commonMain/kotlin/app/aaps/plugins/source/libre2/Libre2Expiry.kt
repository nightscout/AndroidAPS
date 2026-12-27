package app.aaps.plugins.source.libre2

/**
 * Decides which "sensor ends soon" and "sensor has ended" notices to show. It has no clock and no
 * Android parts, so it can be tested alone. `Libre2Manager` shows the result.
 *
 * - From [WARN_BEFORE_MS] before the end of wear until the end: "ends soon".
 * - From the end of wear: "has ended", until the user removes the sensor or a newer sensor takes over.
 *   AAPS has no reading in that time, so the alert stays (acceptance A6).
 * - No notice for a sensor while another linked sensor sends values, or when a newer sensor that has not
 *   ended is known. Then the user has already changed the sensor, and a notice would only be noise.
 */
internal object Libre2Expiry {

    data class Expiring(val serial: String, val endMillis: Long)

    /** [expired] is the sensor that has ended. */
    data class Notices(val expiring: Expiring? = null, val expired: Expiring? = null)

    /** How long before the end of wear the "ends soon" notice comes. */
    const val WARN_BEFORE_MS = 60 * 60 * 1000L

    /** A sensor whose last value is newer than this sends values. Values come every minute. */
    const val RECENT_VALUE_MS = 5 * 60 * 1000L

    /** Longest wait between two checks. */
    const val MAX_WAIT_MS = 15 * 60 * 1000L

    /** End of wear, or null when the start of the sensor is not known yet. */
    fun endMillis(sensor: Libre2Sensor): Long? =
        sensor.start.takeIf { it > 0 }?.let { Libre2Readings.startMillis(it) + sensor.wearMinutes * 60_000L }

    /** [lastGood] has the phone time of the last good value per serial. */
    fun notices(sensors: List<Libre2Sensor>, lastGood: Map<String, Long>, now: Long): Notices {
        val ends = sensors.mapNotNull { sensor -> endMillis(sensor)?.let { sensor.serial to it } }

        fun replaced(serial: String, end: Long): Boolean =
            otherSensorSends(sensors, lastGood, serial, now) || ends.any { (other, otherEnd) -> other != serial && otherEnd > end && now < otherEnd }

        val expiring = ends
            .filter { (serial, end) -> now >= end - WARN_BEFORE_MS && now < end && !replaced(serial, end) }
            .minByOrNull { it.second }
        val expired = ends
            .filter { (serial, end) -> now >= end && !replaced(serial, end) }
            .maxByOrNull { it.second }
        return Notices(expiring?.let { Expiring(it.first, it.second) }, expired?.let { Expiring(it.first, it.second) })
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
            lastGood.values.filter { it > 0 }.map { it + RECENT_VALUE_MS }
        val next = times.filter { it > now }.minOrNull() ?: return MAX_WAIT_MS
        return (next - now).coerceIn(1000L, MAX_WAIT_MS)
    }
}
