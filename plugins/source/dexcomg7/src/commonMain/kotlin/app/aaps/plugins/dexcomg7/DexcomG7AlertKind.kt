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
 * One kind per title. The user's choice is stored under the [id], so an id never changes. A kind that affects dosing
 * is protected ([DosingEffect.affectsDosing]). There is no glucose alarm and no missed-readings alarm here: AAPS's own
 * BG alarms raise those for every source.
 */
enum class DexcomG7AlertKind(
    /** The part of the [id] that names the kind. */
    private val idName: String,
    override val title: TextRef,
    /** What it does to dosing. It also decides the severity of the alert. */
    val effect: DosingEffect
) : AlertKind {

    /** The sensor failed, stopped before its end, or cannot be paired: no readings come. */
    SENSOR_FAILED("sensor_failed", DexcomG7Strings.dexcom_g7_alert_sensor_failed, DosingEffect.NOW),

    /** The usable time of the sensor is over. */
    SENSOR_ENDED("sensor_ended", DexcomG7Strings.dexcom_g7_alert_sensor_ended, DosingEffect.NOW),

    /** The sensor answers, but it sends no usable glucose value. */
    SENSOR_ISSUE("sensor_issue", DexcomG7Strings.dexcom_g7_alert_sensor_issue, DosingEffect.NOW),

    /** The phone's Bluetooth pairing with the sensor is out of date, so no reading reaches the phone. The user repairs it. */
    LINK_BROKEN("link_broken", DexcomG7Strings.dexcom_g7_bond_title, DosingEffect.NOW),

    /** The pre-soak sensor became the sensor in use, but a step after that failed: maybe no readings come. */
    SWITCH_NOT_COMPLETE("switch_not_complete", DexcomG7Strings.dexcom_g7_alert_switch_not_complete, DosingEffect.NOW),

    /** The usable time ends soon. */
    ENDING_SOON("ending_soon", DexcomG7Strings.dexcom_g7_alert_ending_soon, DosingEffect.ACTION),

    /** The phone lost the sensor, and the loop runs on the readings of the watch. */
    WATCH_ONLY("watch_only", DexcomG7Strings.dexcom_g7_alert_watch_only, DosingEffect.INFO),

    /** The pre-soak sensor is ready to take over. */
    PRE_SOAK_READY("pre_soak_ready", DexcomG7Strings.dexcom_g7_alert_pre_soak_ready, DosingEffect.INFO),

    /** The pre-soak sensor took over by itself. */
    SWITCHED("switched", DexcomG7Strings.dexcom_g7_alert_switched, DosingEffect.INFO),

    /** The first usable reading after a warm-up. */
    WARMUP_DONE("warmup_done", DexcomG7Strings.dexcom_g7_alert_warmup_done, DosingEffect.INFO);

    override val id: String get() = "$SOURCE.${SOURCE}_alert_$idName"
    override val source: String get() = SOURCE
    override val origin: AlertOrigin get() = AlertOrigin.CGM
    override val isProtected: Boolean = effect.affectsDosing
    override val group: AlertGroup = AlertGroup.of(AlertOrigin.CGM, listOf(effect))
    override val levels: Set<AlertSeverity> = listOf(effect).levels()

    companion object {

        /** The source of every alert of this driver. The stored ids start with it: the name from before the driver was renamed to G7. */
        const val SOURCE = "dexcom_oneplus"
    }
}
