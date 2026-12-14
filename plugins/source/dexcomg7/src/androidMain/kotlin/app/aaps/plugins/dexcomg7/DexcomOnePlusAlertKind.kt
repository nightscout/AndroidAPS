package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.alerts.levels
import app.aaps.core.keys.interfaces.TextRef

/**
 * The kinds of the sensor's alerts, as the user sees them in the alert settings (`_docs/ALARMS.md`, section 6).
 *
 * One kind per title. The id is the title's string name, which stays as it is, because the user's choice is stored
 * under it. A kind that affects dosing is protected ([DosingEffect.affectsDosing]). There is no glucose alarm and no
 * missed-readings alarm here: AAPS's own BG alarms raise those for every source.
 */
enum class DexcomOnePlusAlertKind(
    override val title: TextRef,
    /** What it does to dosing. It also decides the severity of the alert. */
    val effect: DosingEffect
) : AlertKind {

    /** The sensor failed, stopped before its end, or cannot be paired: no readings come. */
    SENSOR_FAILED(DexcomG7Strings.dexcom_oneplus_alert_sensor_failed, DosingEffect.NOW),

    /** The usable time of the sensor is over. */
    SENSOR_ENDED(DexcomG7Strings.dexcom_oneplus_alert_sensor_ended, DosingEffect.NOW),

    /** The sensor answers, but it sends no usable glucose value. */
    SENSOR_ISSUE(DexcomG7Strings.dexcom_oneplus_alert_sensor_issue, DosingEffect.NOW),

    /** The usable time ends soon. */
    ENDING_SOON(DexcomG7Strings.dexcom_oneplus_alert_ending_soon, DosingEffect.ACTION),

    /** The pre-soak sensor is ready to take over. */
    PRE_SOAK_READY(DexcomG7Strings.dexcom_oneplus_alert_pre_soak_ready, DosingEffect.INFO),

    /** The pre-soak sensor took over by itself. */
    SWITCHED(DexcomG7Strings.dexcom_oneplus_alert_switched, DosingEffect.INFO),

    /** The first usable reading after a warm-up. */
    WARMUP_DONE(DexcomG7Strings.dexcom_oneplus_alert_warmup_done, DosingEffect.INFO);

    override val id: String get() = "$SOURCE.${(title as TextRef.Named).name}"
    override val source: String get() = SOURCE
    override val origin: AlertOrigin get() = AlertOrigin.CGM
    override val isProtected: Boolean = effect.affectsDosing
    override val group: AlertGroup = AlertGroup.of(AlertOrigin.CGM, listOf(effect))
    override val levels: Set<AlertSeverity> = listOf(effect).levels()

    companion object {

        /** The source of every alert of this driver. */
        const val SOURCE = "dexcom_oneplus"
    }
}
