package app.aaps.plugins.source.libre2.alerts

import app.aaps.plugins.source.libre2.Libre2Expiry
import app.aaps.plugins.source.libre2.Libre2LogMarkers
import app.aaps.plugins.source.libre2.Libre2Sensor

/**
 * Decides which Libre 2 alerts are active. It has no clock and no Android parts, so it can be tested alone.
 * `Libre2Manager` raises and resolves the result.
 *
 * - [Libre2AlertKind.SENSOR_ERROR]: the sensor gives no usable value or its state is "failure"
 *   ([Libre2Sensor.errorSince]), until it gives good values again or is removed.
 * - [Libre2AlertKind.PAIRING_LOST]: the sensor refused the Bluetooth link ([Libre2Sensor.pairingLostAt]), until an NFC
 *   scan pairs it again.
 * - [Libre2AlertKind.SENSOR_ENDING], [Libre2AlertKind.SENSOR_OVERTIME] and [Libre2AlertKind.SENSOR_ENDED]: the times of
 *   [Libre2Expiry].
 *
 * No alert for a sensor while another linked sensor gives good values: AAPS has readings then, so dosing is not affected.
 * No error and no lost pairing either when a newer sensor is paired: the user has already done what the alert asks for.
 * The error and the lost pairing of a sensor past its wear time are not raised either: without good values it gets the
 * "ended" alert, which says what to do.
 */
internal object Libre2AlertRules {

    /**
     * One active alert: its kind, the sensor it is about, and when it began. [endMillis] is the time in its text: the end of
     * wear for "ends soon", the last time AAPS can read the sensor for "wear time is over".
     */
    data class Wanted(val kind: Libre2AlertKind, val serial: String, val raisedAt: Long, val endMillis: Long? = null) {

        /** The sensor in the key and in the text. The core writes both into the log, so it is not the full serial. */
        val shortSerial: String get() = Libre2LogMarkers.maskSerial(serial)

        /** The key of the alert, one per kind and sensor. */
        val key: String get() = "${kind.id}:$shortSerial"
    }

    /** [lastGood] has the phone time of the last good value per serial. */
    fun wanted(sensors: List<Libre2Sensor>, lastGood: Map<String, Long>, now: Long): List<Wanted> {
        val notices = Libre2Expiry.notices(sensors, lastGood, now)
        val result = mutableListOf<Wanted>()
        notices.expiring?.let { result += Wanted(Libre2AlertKind.SENSOR_ENDING, it.serial, it.endMillis - Libre2Expiry.WARN_BEFORE_MS, it.endMillis) }
        notices.overtime?.let { result += Wanted(Libre2AlertKind.SENSOR_OVERTIME, it.serial, it.endMillis, it.endMillis + Libre2Sensor.LINK_END_MARGIN_MS) }
        notices.expired?.let { result += Wanted(Libre2AlertKind.SENSOR_ENDED, it.serial, it.sinceMillis) }
        for (sensor in sensors) {
            val ended = Libre2Expiry.endMillis(sensor)?.let { now >= it } == true
            if (ended || Libre2Expiry.otherSensorSends(sensors, lastGood, sensor.serial, now) || Libre2Expiry.newerSensorPaired(sensors, sensor, now)) continue
            // A failed sensor always has an error start: see Libre2Sensor.withErrorStart. So the start comes from the
            // store, never from the time of this call, and stays the same after a restart (acceptance A4).
            if (sensor.errorSince > 0) result += Wanted(Libre2AlertKind.SENSOR_ERROR, sensor.serial, sensor.errorSince)
            if (sensor.pairingLostAt > 0) result += Wanted(Libre2AlertKind.PAIRING_LOST, sensor.serial, sensor.pairingLostAt)
        }
        return result
    }

    /** The FRAM state of a failed sensor. */
    const val SENSOR_FAILURE = 6
}
