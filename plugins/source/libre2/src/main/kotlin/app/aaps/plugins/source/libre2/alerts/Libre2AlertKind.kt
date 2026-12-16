package app.aaps.plugins.source.libre2.alerts

import app.aaps.plugins.source.libre2.R
import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.alerts.levels
import app.aaps.core.keys.interfaces.TextRef

/**
 * The kinds of the Libre 2 alerts, as the user sees them in the alert settings (`_docs/ALARMS.md`, section 6), one per
 * title. The id is the name of the title string, which stays as it is because a renamed string loses its translations.
 *
 * A Libre 2 sensor raises no alarm of its own over Bluetooth. The driver finds each problem from what the sensor sends:
 * the sensor state of the NFC scan, the quality of the values, the end of wear, and a link that the sensor refuses.
 * The glucose alarms have no kind: AAPS's own BG alarms raise those.
 *
 * Protected when its effect affects dosing ([DosingEffect.affectsDosing], decided 2026-11-24).
 */
class Libre2AlertKind private constructor(
    /** The name of the title string, for the id. */
    name: String,
    override val title: TextRef,
    /** What the problem does to dosing. */
    val effect: DosingEffect
) : AlertKind {

    override val id: String = "$SOURCE.$name"
    override val source: String get() = SOURCE
    override val origin: AlertOrigin get() = AlertOrigin.CGM
    override val isProtected: Boolean = effect.affectsDosing
    override val group: AlertGroup = AlertGroup.of(origin, listOf(effect))
    override val levels: Set<AlertSeverity> = listOf(effect).levels()

    /** The severity of an alert of this kind. */
    val severity: AlertSeverity get() = checkNotNull(effect.severity)

    companion object {

        /** The source of every Libre 2 alert. */
        const val SOURCE = "libre2"

        /** The sensor gives no usable value, or it has failed. No reading, so dosing is affected now. */
        val SENSOR_ERROR = Libre2AlertKind("libre2_alert_sensor_error", TextRef.AndroidRes(R.string.libre2_alert_sensor_error), DosingEffect.NOW)

        /** The sensor refuses the Bluetooth link. No reading until the user scans it again. */
        val PAIRING_LOST = Libre2AlertKind("libre2_alert_pairing_lost", TextRef.AndroidRes(R.string.libre2_alert_pairing_lost), DosingEffect.NOW)

        /** The sensor ends in about 1 hour. No reading after that unless the user starts a new one. */
        val SENSOR_ENDING = Libre2AlertKind("libre2_alert_sensor_ending", TextRef.AndroidRes(R.string.libre2_alert_sensor_ending), DosingEffect.SOON)

        /** The sensor has ended. No reading. */
        val SENSOR_ENDED = Libre2AlertKind("libre2_alert_sensor_ended", TextRef.AndroidRes(R.string.libre2_alert_sensor_ended), DosingEffect.NOW)

        /**
         * Libre 2 was the BG source, but the native decoding does not load on this phone, so the plugin is forced off
         * and the core uses the default BG source. Raised once at the start, as a message: no reading from Libre 2.
         */
        val DECODING_MISSING = Libre2AlertKind("libre2_alert_decoding_missing", TextRef.AndroidRes(R.string.libre2_alert_decoding_missing), DosingEffect.NOW)

        val all: List<Libre2AlertKind> = listOf(SENSOR_ERROR, PAIRING_LOST, SENSOR_ENDING, SENSOR_ENDED, DECODING_MISSING)
    }
}
