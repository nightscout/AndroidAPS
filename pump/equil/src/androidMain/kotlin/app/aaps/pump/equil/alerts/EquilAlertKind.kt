package app.aaps.pump.equil.alerts

import androidx.annotation.StringRes
import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.alerts.levels
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.equil.R

/**
 * The kinds of the Equil's alerts, as the user sees them in the alert settings (`_docs/ALARMS.md`, section 6).
 *
 * One kind per title the user sees. Protected when one of its causes affects dosing ([DosingEffect.affectsDosing]): the
 * user cannot set it to Silent or Off. In the settings it is in the pump's group of its effects ([AlertGroup.of]).
 *
 * [id] is written out, not taken from the title: the title is an Android resource id while this module is Android only,
 * and that number changes with each build. Never change an id: the user's choice for the kind is stored under it.
 */
enum class EquilAlertKind(
    /** The alert's key inside [SOURCE], and the end of [id]. */
    val key: String,
    @StringRes internal val titleRes: Int,
    /** What its causes can do to dosing. */
    val effects: List<DosingEffect>
) : AlertKind {

    /** The reservoir runs low (the pump stops unless the user acts), or it is empty and the pump gives no insulin. */
    RESERVOIR("reservoir", R.string.equil_insulin_reservoir, listOf(DosingEffect.SOON, DosingEffect.NOW)),

    /** The battery runs low: the pump stops unless the user changes it. */
    BATTERY("battery", R.string.equil_history_item15, listOf(DosingEffect.SOON)),

    /** The pump found a blockage: the insulin cannot get out. */
    BLOCKAGE("blockage", R.string.equil_history_item3, listOf(DosingEffect.NOW)),

    /** The motor turned the wrong way. What this does to the insulin was never seen, so it counts as stopped. */
    MOTOR_REVERSAL("motor_reversal", R.string.equil_history_item4, listOf(DosingEffect.NOW)),

    /** The motor does not work. */
    MOTOR_MALFUNCTION("motor_malfunction", R.string.equil_history_item5, listOf(DosingEffect.NOW)),

    /** The pump switches itself off soon, or it has done so and gives no insulin. */
    AUTO_OFF("auto_off", R.string.equil_shutdown, listOf(DosingEffect.SOON, DosingEffect.NOW)),

    /** The pump stopped the insulin because something was wrong. */
    INFUSION_STOPPED("infusion_stopped", R.string.equil_history_item18, listOf(DosingEffect.NOW)),

    /**
     * The pump log showed that a bolus gave less than AAPS counted, and AAPS counts what the pump gave now. Information
     * only: what AAPS counts is right again, and the cause of the stop is an alert of its own.
     */
    BOLUS_CORRECTED("bolus_corrected", R.string.equil_alert_bolus_corrected, listOf(DosingEffect.INFO));

    override val id: String get() = "$SOURCE.$key"
    override val source: String get() = SOURCE
    override val origin: AlertOrigin get() = AlertOrigin.PUMP
    override val title: TextRef get() = TextRef.AndroidRes(titleRes)
    override val isProtected: Boolean get() = effects.any { it.affectsDosing }
    override val group: AlertGroup get() = AlertGroup.of(origin, effects)
    override val levels: Set<AlertSeverity> get() = effects.levels()

    companion object {

        /** The source of every Equil alert. */
        const val SOURCE = "equil"

        /**
         * The pump log records that are alarms, by port, type and level of the record.
         *
         * (4, 8, 0) is not here: it is "Pump rewind", which happens at every reservoir change. It used to be listed as
         * "auto off" and raised false alarms (#5077). "Battery empty" (5, 0, 2) is not here either: the pump is dead then,
         * so AAPS reads it only later. The driver records it in the careportal.
         */
        private val logAlarms: Map<Triple<Int, Int, Int>, PumpLogAlarm> = mapOf(
            Triple(4, 1, 2) to PumpLogAlarm(RESERVOIR, DosingEffect.NOW, R.string.equil_history_item2),
            Triple(4, 2, 2) to PumpLogAlarm(BLOCKAGE, DosingEffect.NOW, R.string.equil_history_item3),
            Triple(4, 3, 0) to PumpLogAlarm(MOTOR_REVERSAL, DosingEffect.NOW, R.string.equil_history_item4),
            Triple(4, 3, 2) to PumpLogAlarm(MOTOR_MALFUNCTION, DosingEffect.NOW, R.string.equil_history_item5),
            Triple(4, 6, 1) to PumpLogAlarm(AUTO_OFF, DosingEffect.SOON, R.string.equil_shutdown_be),
            Triple(4, 6, 2) to PumpLogAlarm(AUTO_OFF, DosingEffect.NOW, R.string.equil_shutdown),
            Triple(5, 1, 2) to PumpLogAlarm(INFUSION_STOPPED, DosingEffect.NOW, R.string.equil_history_item18),
        )

        /** The alarm of a pump log record with [port], [type] and [level], or null when the record is no alarm. */
        fun alarmOf(port: Int, type: Int, level: Int): PumpLogAlarm? = logAlarms[Triple(port, type, level)]
    }
}

/** A pump log record that is an alarm: its [kind], what it does to dosing, and its text. */
data class PumpLogAlarm(val kind: EquilAlertKind, val effect: DosingEffect, @StringRes val textRes: Int) {

    /** The text under the title, or null when it would only say the title again. */
    val text: TextRef? get() = if (textRes == kind.titleRes) null else TextRef.AndroidRes(textRes)
}
