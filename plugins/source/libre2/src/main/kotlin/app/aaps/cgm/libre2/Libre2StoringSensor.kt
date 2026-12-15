package app.aaps.cgm.libre2

/**
 * Picks the one sensor whose values are stored. Pure Kotlin, not thread safe: call it under the manager's lock.
 *
 * Users often start a new sensor a day before the old one ends. Then both send a value each minute, and two series
 * that differ by 10-20 mg/dL would alternate in the BG table, in Nightscout and in the deltas of the loop. So only one
 * sensor stores. Another sensor takes over only when that one has stopped: it was removed, it ended or failed, its
 * Bluetooth pairing was lost, its wear time is over, or it gave no good value for [SWITCH_AFTER_MS].
 *
 * @param initial the sensor that stored before the app started, or null.
 * @param lastGood the phone time of the last good value of each sensor, from the store.
 * @param startedAt the phone time of the app start. The sensor that stored before gets [SWITCH_AFTER_MS] from here to
 *   send again, so a restart does not hand over to a new sensor that happens to connect first.
 */
class Libre2StoringSensor(initial: String?, lastGood: Map<String, Long>, private val startedAt: Long) {

    sealed interface Decision {

        /** [Libre2StoringSensor.serial] stores. */
        data object Store : Decision

        /** The sensor takes over from [previous] (null when no sensor stored before). */
        data class Switch(val previous: String?) : Decision

        /** Another sensor stores. The values of this one are not stored. */
        data class NotStoring(val storing: String) : Decision
    }

    /** The sensor that stores now, or null before the first value. */
    var serial: String? = initial
        private set

    private val lastGood = lastGood.toMutableMap()

    /** The phone time of the last good value of each sensor, to keep in the store. */
    val lastGoodValues: Map<String, Long> get() = lastGood.toMap()

    /** Call for each good value of [serial], before [decide]. */
    fun onGoodValue(serial: String, now: Long) {
        lastGood[serial] = now
    }

    /** Forgets a removed sensor. */
    fun forget(serial: String) {
        lastGood -= serial
    }

    /** Decides whether the values of [candidate] are stored, and switches to it when the storing sensor stopped. */
    fun decide(candidate: Libre2Sensor, sensors: List<Libre2Sensor>, now: Long): Decision {
        val current = serial
        if (current == candidate.serial) return Decision.Store
        if (current != null && !stopped(sensors.find { it.serial == current }, now)) return Decision.NotStoring(current)
        serial = candidate.serial
        // It gives values now, so it must not count as stopped before its next good value is noted.
        lastGood[candidate.serial] = maxOf(lastGood[candidate.serial] ?: 0L, now)
        return Decision.Switch(current)
    }

    private fun stopped(sensor: Libre2Sensor?, now: Long): Boolean {
        if (sensor == null) return true
        if (sensor.sensorState !in 1..3 || !sensor.streamingEnabled || sensor.pairingLostAt > 0) return true
        if (sensor.linkEndMillis()?.let { now >= it } == true) return true
        val last = maxOf(lastGood[sensor.serial] ?: 0L, startedAt)
        return now - last > SWITCH_AFTER_MS
    }

    companion object {

        /** A storing sensor without a good value for this long has stopped, and another sensor may take over. */
        const val SWITCH_AFTER_MS = 10 * 60_000L
    }
}
