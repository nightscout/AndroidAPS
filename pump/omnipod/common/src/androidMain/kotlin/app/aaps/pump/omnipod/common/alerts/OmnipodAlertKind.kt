package app.aaps.pump.omnipod.common.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.alerts.levels
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory

/**
 * The kinds of the alerts of an Omnipod Dash and an Omnipod 5, as the user sees them in the alert settings
 * (`_docs/ALARMS.md`, section 6). One list for both drivers, because they read the same alert slots ([AlertType]) and
 * the same faults ([AlarmType]). Eros does not use them. The list was agreed on 2026-12-08; its rules are in
 * `_docs/PUMP_DESIGN.md`, section 4.
 *
 * One kind per title the user sees. Protected when its effect affects dosing ([DosingEffect.affectsDosing]): the user
 * cannot set it to Silent or Off. In the settings it is in the pump's group of its effect ([AlertGroup.of]).
 *
 * [id] is written out, not taken from the title. Never change an id: the user's choice for the kind is stored under it.
 */
enum class OmnipodAlertKind(
    /** The alert's key inside [SOURCE], and the end of [id]. */
    val key: String,
    private val titleText: TextRef,
    /** What its alerts do to dosing. Each title has one. */
    val effect: DosingEffect
) : AlertKind {

    // Pod faults ([AlarmType], grouped by PdmFaultCategory). The pod has stopped for good.
    OCCLUSION("occlusion", OmnipodCommonStrings.omnipod_common_alert_kind_occlusion, DosingEffect.NOW),
    EMPTY_RESERVOIR("empty_reservoir", OmnipodCommonStrings.omnipod_common_alert_kind_empty_reservoir, DosingEffect.NOW),
    POD_EXPIRED("pod_expired", OmnipodCommonStrings.omnipod_common_alert_kind_pod_expired, DosingEffect.NOW),

    /**
     * `ALARM_ALERT0` to `ALARM_ALERT7`: an alert slot that was not answered stopped the pod. Not expected, because
     * AAPS does not program the slot that does this (`AUTO_OFF`). Kept so that every fault has a kind and rings.
     */
    POD_SHUT_OFF("pod_shut_off", OmnipodCommonStrings.omnipod_common_alert_kind_pod_shut_off, DosingEffect.NOW),

    /** Every other fault code. The code is in the text. */
    POD_ERROR("pod_error", OmnipodCommonStrings.omnipod_common_alert_kind_pod_error, DosingEffect.NOW),

    // The pod's alert slots ([AlertType]). The insulin still flows.
    LOW_RESERVOIR("low_reservoir", OmnipodCommonStrings.omnipod_common_alert_low_reservoir, DosingEffect.SOON),

    /** The `EXPIRATION` slot: plan a pod change. Not during the activation, where the slot is the timer to finish it. */
    POD_EXPIRES("pod_expires", OmnipodCommonStrings.omnipod_common_alert_expiration_advisory, DosingEffect.SOON),

    /** The `EXPIRATION_IMMINENT` slot: the insulin stops soon. A kind of its own, so it is not silenced with the first. */
    POD_SHUTS_OFF_SOON("pod_shuts_off_soon", OmnipodCommonStrings.omnipod_common_alert_kind_pod_shuts_off_soon, DosingEffect.SOON),

    /** The `USER_SET_EXPIRATION` slot: the reminder the user set. */
    EXPIRY_REMINDER("expiry_reminder", OmnipodCommonStrings.omnipod_common_alert_kind_expiry_reminder, DosingEffect.ACTION),

    /** The `AUTO_OFF` slot. Not expected, because AAPS does not program it. Kept so that every slot has a kind. */
    AUTO_OFF_SOON("auto_off_soon", OmnipodCommonStrings.omnipod_common_alert_shutdown_imminent, DosingEffect.SOON),

    /** The pod is suspended and nobody means it to be, or it reports one of the two suspend slots. */
    DELIVERY_SUSPENDED("delivery_suspended", OmnipodCommonStrings.omnipod_common_alert_delivery_suspended, DosingEffect.NOW),

    /** The `MULTI_COMMAND` slot and a slot AAPS does not know. Not known to do no harm, so NOW until seen on a pod. */
    UNKNOWN_POD_ALERT("unknown_pod_alert", OmnipodCommonStrings.omnipod_common_alert_unknown_alert, DosingEffect.NOW),

    // Raised by the driver, not reported by the pod.
    /** A dose command whose result is not known yet. Resolved when a status read settles it. */
    DELIVERY_NOT_CONFIRMED("delivery_not_confirmed", OmnipodCommonStrings.omnipod_common_alert_kind_delivery_not_confirmed, DosingEffect.NOW),

    /** The pod time is wrong and AAPS could not set it: the basal runs at the wrong time of day. */
    TIME_DIFFERENCE("time_difference", OmnipodCommonStrings.omnipod_common_alert_kind_time_difference, DosingEffect.NOW),

    /** Omnipod 5 only: this phone has no certificate of the pod, so AAPS cannot reach it and cannot dose. */
    CERTIFICATE_MISSING("certificate_missing", OmnipodCommonStrings.omnipod_common_alert_kind_certificate_missing, DosingEffect.NOW);

    override val id: String get() = "$SOURCE.$key"
    override val source: String get() = SOURCE
    override val origin: AlertOrigin get() = AlertOrigin.PUMP
    override val title: TextRef get() = titleText
    override val isProtected: Boolean get() = effect.affectsDosing
    override val group: AlertGroup get() = AlertGroup.of(origin, listOf(effect))
    override val levels: Set<AlertSeverity> get() = listOf(effect).levels()

    /** The severity of its alerts. A pod has no glucose alarm, so each of its effects has one. */
    val severity: AlertSeverity get() = effect.severity ?: AlertSeverity.CRITICAL

    /** Whether the pod reports it (a fault or a slot), and not the driver. */
    val fromPod: Boolean get() = this != DELIVERY_NOT_CONFIRMED && this != TIME_DIFFERENCE && this != CERTIFICATE_MISSING

    companion object {

        /** The source of every Omnipod Dash and Omnipod 5 alert. */
        const val SOURCE = "omnipod"

        /** The kind a fault of the pod is shown as, or null for [AlarmType.NONE]. */
        fun of(fault: AlarmType): OmnipodAlertKind? =
            if (fault == AlarmType.NONE) null
            else when (fault.pdmFaultCategory) {
                PdmFaultCategory.OCCLUDED        -> OCCLUSION
                PdmFaultCategory.RESERVOIR_EMPTY -> EMPTY_RESERVOIR
                PdmFaultCategory.POD_EXPIRED     -> POD_EXPIRED
                PdmFaultCategory.AUTO_OFF        -> POD_SHUT_OFF
                // UNKNOWN has no category: the pod reported a fault AAPS cannot read
                PdmFaultCategory.POD_ERROR, null -> POD_ERROR
            }

        /** The kind an alert slot of the pod is shown as. */
        fun of(slot: AlertType): OmnipodAlertKind = when (slot) {
            AlertType.LOW_RESERVOIR       -> LOW_RESERVOIR
            AlertType.EXPIRATION          -> POD_EXPIRES
            AlertType.EXPIRATION_IMMINENT -> POD_SHUTS_OFF_SOON
            AlertType.USER_SET_EXPIRATION -> EXPIRY_REMINDER
            AlertType.AUTO_OFF            -> AUTO_OFF_SOON
            AlertType.SUSPEND_IN_PROGRESS,
            AlertType.SUSPEND_ENDED       -> DELIVERY_SUSPENDED

            AlertType.MULTI_COMMAND,
            AlertType.UNKNOWN             -> UNKNOWN_POD_ALERT
        }
    }
}
