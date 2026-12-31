package info.nightscout.pump.combov2.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.alerts.levels
import app.aaps.core.keys.interfaces.TextRef
import info.nightscout.comboctl.parser.AlertScreenContent
import info.nightscout.pump.combov2.R

/**
 * The kinds of the Combo's alerts, as the user sees them in the alert settings (`_docs/ALARMS.md`, section 6).
 *
 * One kind per title. It is protected when it affects dosing ([DosingEffect.affectsDosing]): the user cannot set it to
 * Silent or Off.
 *
 * Never change an [id]: the user's choice for the kind is stored under it.
 */
enum class ComboAlertKind(
    /** The alert's key inside [SOURCE], and the end of [id]. */
    val key: String,
    private val titleResId: Int,
    val effect: DosingEffect
) : AlertKind {

    // The Combo stops its insulin delivery at each error (E1 - E13).
    EMPTY_RESERVOIR("empty_reservoir", R.string.combov2_error_1, DosingEffect.NOW),
    BATTERY_EMPTY("battery_empty", R.string.combov2_error_2, DosingEffect.NOW),
    OCCLUSION("occlusion", R.string.combov2_error_4, DosingEffect.NOW),

    /** Every other error, and an alert screen that the driver cannot read. */
    PUMP_ERROR("pump_error", R.string.combov2_error, DosingEffect.NOW),

    /** The pump runs another basal profile than the one AAPS writes. The loop is off while it does. */
    WRONG_BASAL_PROFILE("wrong_basal_profile", R.string.combov2_alert_wrong_basal_profile, DosingEffect.NOW),

    // The insulin still flows, but stops unless the user acts.
    LOW_RESERVOIR("low_reservoir", R.string.combov2_reservoir_low_warning, DosingEffect.SOON),
    LOW_BATTERY("low_battery", R.string.combov2_battery_low_warning, DosingEffect.SOON),

    /** A warning that the driver does not confirm by itself. It stops each command until the user confirms it. */
    PUMP_WARNING("pump_warning", R.string.combov2_warning, DosingEffect.SOON),

    /** The pump ran a temp basal that AAPS did not set. The driver stopped it, but IOB does not count it. */
    UNKNOWN_TEMP_BASAL("unknown_temp_basal", R.string.combov2_alert_unknown_tbr, DosingEffect.SOON),

    /** The pump gave boluses that AAPS did not know about. They are in IOB now, and the user should check it. */
    UNKNOWN_BOLUS("unknown_bolus", R.string.combov2_alert_unknown_bolus, DosingEffect.ACTION);

    override val id: String get() = "$SOURCE.$key"
    override val source: String get() = SOURCE
    override val origin: AlertOrigin get() = AlertOrigin.PUMP
    override val title: TextRef get() = TextRef.AndroidRes(titleResId)
    override val isProtected: Boolean get() = effect.affectsDosing
    override val group: AlertGroup get() = AlertGroup.of(origin, listOf(effect))
    override val levels: Set<AlertSeverity> get() = listOf(effect).levels()

    /** The severity of its alerts. A pump has no glucose alarm, so each of its effects has one. */
    val severity: AlertSeverity get() = effect.severity ?: AlertSeverity.CRITICAL

    companion object {

        const val SOURCE = "combo"

        /** The kind of an alert screen of the pump. */
        fun of(alert: AlertScreenContent): ComboAlertKind = when (alert) {
            // W1 and W2 come here only when the driver could not confirm them on the pump
            is AlertScreenContent.Warning -> when (alert.code) {
                1    -> LOW_RESERVOIR
                2    -> LOW_BATTERY
                else -> PUMP_WARNING
            }

            is AlertScreenContent.Error   -> when (alert.code) {
                1    -> EMPTY_RESERVOIR
                2    -> BATTERY_EMPTY
                4    -> OCCLUSION
                else -> PUMP_ERROR
            }

            is AlertScreenContent.None    -> PUMP_ERROR
        }
    }
}
