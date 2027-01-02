package app.aaps.pump.tandem.common.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.alerts.levels
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.tandem.R

/**
 * The kinds of the Tandem's alerts, as the user sees them in the alert settings (`_docs/ALARMS.md`, section 6).
 *
 * One kind per title the user sees. Protected when it affects dosing ([DosingEffect.affectsDosing]): the user cannot set
 * it to Silent or Off. In the settings it is in the pump's group of its effect ([AlertGroup.of]).
 *
 * [id] is written out, not taken from the title, because a title can change. Never change an id: the user's choice for
 * the kind is stored under it.
 */
enum class TandemAlertKind(
    /** The alert's key inside [SOURCE], and the end of [id]. */
    val key: String,
    override val title: TextRef,
    /** What it does to dosing. */
    val effect: DosingEffect
) : AlertKind {

    // What the pump reports, see [TandemPumpAlarm], [TandemPumpAlert] and [TandemPumpNotice.malfunction]
    OCCLUSION("occlusion", TextRef.AndroidRes(R.string.tandem_alert_occlusion), DosingEffect.NOW),
    CARTRIDGE("cartridge", TextRef.AndroidRes(R.string.tandem_alert_cartridge), DosingEffect.NOW),
    BATTERY("battery", CoreUiStrings.battery_label, DosingEffect.NOW),
    ENVIRONMENT("environment", TextRef.AndroidRes(R.string.tandem_alert_environment), DosingEffect.NOW),
    DELIVERY_OFF("delivery_off", TextRef.AndroidRes(R.string.tandem_alert_delivery_off), DosingEffect.NOW),
    AUTO_OFF("auto_off", TextRef.AndroidRes(R.string.tandem_alert_auto_off), DosingEffect.NOW),
    PUMP_RESTART("pump_restart", TextRef.AndroidRes(R.string.tandem_alert_pump_restart), DosingEffect.NOW),
    CHANGE_NOT_FINISHED("change_not_finished", TextRef.AndroidRes(R.string.tandem_alert_change_not_finished), DosingEffect.NOW),
    PUMP_LOOP("pump_loop", TextRef.AndroidRes(R.string.tandem_alert_pump_loop), DosingEffect.NOW),
    MALFUNCTION("malfunction", TextRef.AndroidRes(R.string.notif_malfunction), DosingEffect.NOW),
    /** An alarm that AAPS does not know. The pump gives alarms when it may not give insulin, so it rings. */
    OTHER_ALARM("other_alarm", TextRef.AndroidRes(R.string.tandem_alert_other_alarm), DosingEffect.NOW),
    LOW_INSULIN("low_insulin", TextRef.AndroidRes(R.string.tandem_alert_low_insulin), DosingEffect.SOON),
    LOW_BATTERY("low_battery", TextRef.AndroidRes(R.string.tandem_alert_low_battery), DosingEffect.SOON),
    AUTO_OFF_SOON("auto_off_soon", TextRef.AndroidRes(R.string.tandem_alert_auto_off_soon), DosingEffect.SOON),
    MAX_BASAL("max_basal", TextRef.AndroidRes(R.string.tandem_alert_max_basal), DosingEffect.ACTION),
    NOT_CHARGING("not_charging", TextRef.AndroidRes(R.string.tandem_alert_not_charging), DosingEffect.ACTION),
    BOLUS_NOT_STARTED("bolus_not_started", TextRef.AndroidRes(R.string.tandem_alert_bolus_not_started), DosingEffect.ACTION),
    /** An alert that AAPS does not know. */
    OTHER_ALERT("other_alert", TextRef.AndroidRes(R.string.tandem_alert_other_alert), DosingEffect.ACTION),
    LOW_BASAL("low_basal", TextRef.AndroidRes(R.string.tandem_alert_low_basal), DosingEffect.INFO),

    // Delivery that is not what the user asked for, or not known
    BOLUS_NOT_CONFIRMED("bolus_not_confirmed", TextRef.AndroidRes(R.string.tandem_alert_bolus_not_confirmed), DosingEffect.NOW),
    BOLUS_NOT_STOPPED("bolus_not_stopped", TextRef.AndroidRes(R.string.tandem_alert_bolus_not_stopped), DosingEffect.NOW),
    /** The pump was removed from AAPS and not reached, so its temp basal may go on. */
    TEMP_BASAL_MAY_RUN("temp_basal_may_run", TextRef.AndroidRes(R.string.tandem_alert_temp_basal_may_run), DosingEffect.NOW),
    /** AAPS cannot command the pump until it is paired again. */
    PAIRING("pairing", TextRef.AndroidRes(R.string.tandem_alert_pairing), DosingEffect.NOW),

    // Something to do. A profile the pump did not take rings as an alert of the app itself; this one says why.
    PROFILE("profile", TextRef.AndroidRes(R.string.tandem_alert_profile), DosingEffect.ACTION),
    COMMAND_FAILED("command_failed", TextRef.AndroidRes(R.string.tandem_alert_command_failed), DosingEffect.ACTION),
    SETTINGS_NOT_CHANGED("settings_not_changed", TextRef.AndroidRes(R.string.tandem_alert_settings_not_changed), DosingEffect.ACTION),
    TIME_DIFFERENCE("time_difference", TextRef.AndroidRes(R.string.tandem_alert_time_difference), DosingEffect.ACTION),
    SITE_REMINDER("site_reminder", TextRef.AndroidRes(R.string.sr_title), DosingEffect.ACTION),

    // For information only
    SETTINGS_CHANGED("settings_changed", TextRef.AndroidRes(R.string.tandem_alert_settings_changed), DosingEffect.INFO),
    TIME_UPDATED("time_updated", CoreUiStrings.pump_time_updated, DosingEffect.INFO);

    override val id: String get() = "$SOURCE.$key"
    override val source: String get() = SOURCE
    override val origin: AlertOrigin get() = AlertOrigin.PUMP
    override val isProtected: Boolean get() = effect.affectsDosing
    override val group: AlertGroup get() = AlertGroup.of(origin, listOf(effect))
    override val levels: Set<AlertSeverity> get() = listOf(effect).levels()

    companion object {

        /** The source of every Tandem alert. */
        const val SOURCE = "tandem"
    }
}
