package app.aaps.plugins.source.libre2.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.alerts.levels
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.source.libre2.Libre2Strings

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
        val SENSOR_ERROR = Libre2AlertKind("libre2_alert_sensor_error", Libre2Strings.libre2_alert_sensor_error, DosingEffect.NOW)

        /** The sensor refuses the Bluetooth link. No reading until the user scans it again. */
        val PAIRING_LOST = Libre2AlertKind("libre2_alert_pairing_lost", Libre2Strings.libre2_alert_pairing_lost, DosingEffect.NOW)

        /** The sensor ends in about 1 hour. The user has to start a new one. */
        val SENSOR_ENDING = Libre2AlertKind("libre2_alert_sensor_ending", Libre2Strings.libre2_alert_sensor_ending, DosingEffect.SOON)

        /** The wear time is over, but the sensor still gives values, for some hours at most. No reading after that. */
        val SENSOR_OVERTIME = Libre2AlertKind("libre2_alert_sensor_overtime", Libre2Strings.libre2_alert_sensor_overtime, DosingEffect.SOON)

        /** The wear time is over and the sensor gives no more values. No reading. */
        val SENSOR_ENDED = Libre2AlertKind("libre2_alert_sensor_ended", Libre2Strings.libre2_alert_sensor_ended, DosingEffect.NOW)

        val all: List<Libre2AlertKind> = listOf(SENSOR_ERROR, PAIRING_LOST, SENSOR_ENDING, SENSOR_OVERTIME, SENSOR_ENDED)
    }
}
