package app.aaps.plugins.source.libre2

/**
 * Picks the one sensor whose values are stored. Pure Kotlin, not thread safe: call it under the manager's lock.
 *
 * Users often start a new sensor a day before the old one ends. Then both send a value each minute, and two series
 * that differ by 10-20 mg/dL would alternate in the BG table, in Nightscout and in the deltas of the loop. So only one
 * sensor stores. Another sensor takes over only when that one has stopped: it was removed, it ended or failed, its
 * Bluetooth pairing was lost, its wear time is over, or it gave no good value for [SWITCH_AFTER_MS].
 *
 * After a gap in which no sensor gave a good value for [SWITCH_AFTER_MS] (for example the phone was away from both),
 * the storing sensor gets [SWITCH_AFTER_MS] again from the end of the gap. Otherwise the sensor whose frame comes first
 * would take over after each gap, and the BG line would jump between the two sensors.
 *
 * After a switch, the new sensor stores only values after [storingFrom]. Its later frames and scans bring history from
 * before the switch again, and these values would come between the values of the sensor before.
 *
 * @param initial the sensor that stored before the app started, or null.
 * @param lastGood the phone time of the last good value of each sensor, from the store.
 * @param initialStoringFrom the [storingFrom] of [initial], from the store.
 * @param startedAt the phone time of the app start. The sensor that stored before gets [SWITCH_AFTER_MS] from here to
 *   send again, so a restart does not hand over to a new sensor that happens to connect first.
 */
class Libre2StoringSensor(initial: String?, lastGood: Map<String, Long>, initialStoringFrom: Long, private val startedAt: Long) {

    sealed interface Decision {

        /** [Libre2StoringSensor.serial] stores. */
        data object Store : Decision

        /** The sensor can take over from [previous] (null when no sensor stored before), see [switchTo]. */
        data class Switch(val previous: String?) : Decision

        /** Another sensor stores. The values of this one are not stored. */
        data class NotStoring(val storing: String) : Decision
    }

    /** The sensor that stores now, or null before the first value. */
    var serial: String? = initial
        private set

    /** Values of [serial] at or before this time are not stored. 0 when there was no value before it. */
    var storingFrom: Long = initialStoringFrom
        private set

    private val lastGood = lastGood.toMutableMap()

    /** The phone time of the first good value after a gap of all sensors, 0 when there was none. */
    private var gapEnd = 0L

    /** The phone time of the last good value of each sensor, to keep in the store. */
    val lastGoodValues: Map<String, Long> get() = lastGood.toMap()

    /** Call for each good value of [serial] that can be stored (not LO or HI), before [decide]. */
    fun onGoodValue(serial: String, now: Long) {
        val lastOfAll = lastGood.values.maxOrNull() ?: 0L
        if (lastOfAll > 0 && now - lastOfAll > SWITCH_AFTER_MS) gapEnd = now
        lastGood[serial] = now
    }

    /**
     * Makes [serial] the storing sensor after a [Decision.Switch]. Call it only when the database write has worked: after
     * a failed write the next value decides again, and nothing of the switch is lost.
     *
     * @param from the new [storingFrom]: the time of the last value that is stored already, 0 when there is none.
     */
    fun switchTo(serial: String, from: Long, now: Long) {
        this.serial = serial
        storingFrom = from
        // It gives values now, so it must not count as stopped before its next good value is noted.
        lastGood[serial] = maxOf(lastGood[serial] ?: 0L, now)
    }

    /** Forgets a removed sensor. */
    fun forget(serial: String) {
        lastGood -= serial
    }

    /**
     * Decides whether the values of [candidate] are stored, or whether it takes over because the storing sensor stopped.
     * Changes nothing: see [switchTo]. A sensor takes over from another one only with [hasGoodValue]: a sensor in its
     * warm-up has nothing to store yet.
     */
    fun decide(candidate: Libre2Sensor, sensors: List<Libre2Sensor>, now: Long, hasGoodValue: Boolean): Decision {
        val current = serial
        if (current == candidate.serial) return Decision.Store
        if (current != null && (!hasGoodValue || !stopped(sensors.find { it.serial == current }, now))) return Decision.NotStoring(current)
        return Decision.Switch(current)
    }

    private fun stopped(sensor: Libre2Sensor?, now: Long): Boolean {
        if (sensor == null) return true
        if (sensor.sensorState !in 1..3 || !sensor.streamingEnabled || sensor.pairingLostAt > 0) return true
        if (sensor.linkEndMillis()?.let { now >= it } == true) return true
        val last = maxOf(lastGood[sensor.serial] ?: 0L, startedAt, gapEnd)
        return now - last > SWITCH_AFTER_MS
    }

    companion object {

        /** A storing sensor without a good value for this long has stopped, and another sensor may take over. */
        const val SWITCH_AFTER_MS = 10 * 60_000L
    }
}
