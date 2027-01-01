package app.aaps.pump.medtrum.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.alerts.levels
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.comm.enums.AlarmState

/**
 * The kinds of the Medtrum's alerts, as the user sees them in the alert settings (`_docs/ALARMS.md`, section 6).
 *
 * One kind per title the user sees. Protected when one of its causes affects dosing ([DosingEffect.affectsDosing]): the
 * user cannot set it to Silent or Off. In the settings it is in the pump's group of its effects ([AlertGroup.of]).
 *
 * [id] is written out, not taken from the title, because a title can change. Never change an id: the user's choice for
 * the kind is stored under it.
 */
enum class MedtrumAlertKind(
    /** The end of [id]. */
    val key: String,
    override val title: TextRef,
    /** What its causes can do to dosing. */
    val effects: List<DosingEffect>
) : AlertKind {

    /** The patch found a blockage and stopped. */
    OCCLUSION("occlusion", MedtrumStrings.alarm_occlusion, listOf(DosingEffect.NOW)),

    /** The reservoir runs low, or it is empty and the patch gives no insulin. */
    RESERVOIR("reservoir", CoreUiStrings.reservoir_label, listOf(DosingEffect.SOON, DosingEffect.NOW)),

    /** The battery of the patch is low and the patch gives no bolus, or it is empty and the patch gives no insulin. */
    BATTERY("battery", CoreUiStrings.battery_label, listOf(DosingEffect.NOW)),

    /** The patch expires soon, or it has expired and gives no insulin. */
    EXPIRATION("expiration", MedtrumStrings.patch_expiration_title, listOf(DosingEffect.SOON, DosingEffect.NOW)),

    /** The patch found a fault of its own and stopped for good. */
    PATCH_FAULT("patch_fault", MedtrumStrings.alarm_patch_fault, listOf(DosingEffect.NOW)),

    /** The base found a fault of its own: another patch on it does not help. */
    BASE_FAULT("base_fault", MedtrumStrings.alarm_base_fault, listOf(DosingEffect.NOW)),

    /** The patch stopped the insulin, for example at the hourly or the daily maximum. The user can start it again. */
    SUSPENDED("suspended", MedtrumStrings.pump_is_suspended, listOf(DosingEffect.NOW)),

    /** A primed patch started again by itself: it forgot its activation and gives no insulin. */
    PATCH_RESTARTED("patch_restarted", MedtrumStrings.alert_patch_restarted, listOf(DosingEffect.NOW)),

    /** The patch refused one of its records: AAPS may not count all the insulin. */
    RECORD_SKIPPED("record_skipped", MedtrumStrings.alert_record_skipped, listOf(DosingEffect.NOW)),

    /** AAPS could not set the time zone of the patch, so its basal profile runs at the wrong hours. */
    TIME_NOT_SET("time_not_set", MedtrumStrings.alert_time_not_set, listOf(DosingEffect.NOW));

    override val id: String get() = "$SOURCE.$key"
    override val source: String get() = SOURCE
    override val origin: AlertOrigin get() = AlertOrigin.PUMP
    override val isProtected: Boolean get() = effects.any { it.affectsDosing }
    override val group: AlertGroup get() = AlertGroup.of(origin, effects)
    override val levels: Set<AlertSeverity> get() = effects.levels()

    companion object {

        /** The source of every Medtrum alert. */
        const val SOURCE = "medtrum"

        /** What each alarm of the patch is for the user, or null for [AlarmState.NONE]. */
        fun causeOf(alarm: AlarmState): PatchAlarmCause? = when (alarm) {
            AlarmState.NONE                 -> null
            // A real patch ended its bolus with this warning, and refused each one after it (2026-12-30)
            AlarmState.PUMP_LOW_BATTERY     -> PatchAlarmCause(BATTERY, DosingEffect.NOW)
            AlarmState.PUMP_LOW_RESERVOIR   -> PatchAlarmCause(RESERVOIR, DosingEffect.SOON)
            AlarmState.PUMP_EXPIRES_SOON    -> PatchAlarmCause(EXPIRATION, DosingEffect.SOON)
            AlarmState.LOW_BG_SUSPENDED,
            AlarmState.LOW_BG_SUSPENDED2,
            AlarmState.AUTO_SUSPENDED,
            AlarmState.HOURLY_MAX_SUSPENDED,
            AlarmState.DAILY_MAX_SUSPENDED,
            AlarmState.SUSPENDED,
            AlarmState.PAUSED               -> PatchAlarmCause(SUSPENDED, DosingEffect.NOW)
            AlarmState.OCCLUSION            -> PatchAlarmCause(OCCLUSION, DosingEffect.NOW)
            AlarmState.EXPIRED              -> PatchAlarmCause(EXPIRATION, DosingEffect.NOW)
            AlarmState.RESERVOIR_EMPTY      -> PatchAlarmCause(RESERVOIR, DosingEffect.NOW)
            // "No calibration" was never seen. The patch has stopped for good, as with a fault.
            AlarmState.PATCH_FAULT,
            AlarmState.PATCH_FAULT2,
            AlarmState.NO_CALIBRATION       -> PatchAlarmCause(PATCH_FAULT, DosingEffect.NOW)
            AlarmState.BASE_FAULT           -> PatchAlarmCause(BASE_FAULT, DosingEffect.NOW)
            AlarmState.BATTERY_OUT          -> PatchAlarmCause(BATTERY, DosingEffect.NOW)
        }
    }
}

/** The [kind] of an alarm of the patch, and what the alarm does to dosing. */
class PatchAlarmCause(val kind: MedtrumAlertKind, val effect: DosingEffect)
