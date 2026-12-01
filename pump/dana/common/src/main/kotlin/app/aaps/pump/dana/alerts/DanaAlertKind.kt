package app.aaps.pump.dana.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.alerts.levels
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.dana.R

/**
 * The kinds of a Dana pump's alerts, as the user sees them in the alert settings (`_docs/ALARMS.md`, section 6). One
 * list for every Dana driver - DanaR, DanaR Korean, DanaR v2, Dana RS and Dana-i - because their alarms are the same
 * (decided 2026-12-01). Each driver maps its own codes to these.
 *
 * One kind per title the user sees. Protected when its events affect dosing ([DosingEffect.affectsDosing]): the user
 * cannot set it to Silent or Off. In the settings it is in the pump's group of its effect ([AlertGroup.of]).
 *
 * [id] is written out, not taken from the title: the title is an Android resource id while this module is Android only,
 * and that number changes with each build. Never change an id: the user's choice for the kind is stored under it.
 */
enum class DanaAlertKind(
    /** The alert's key inside [SOURCE], and the end of [id]. */
    val key: String,
    private val titleRes: Int,
    /** What its events do to dosing. Each Dana title has one. */
    val effect: DosingEffect
) : AlertKind {

    // Insulin delivery has stopped, or the pump does not give what AAPS thinks it gives.
    OCCLUSION("occlusion", R.string.occlusion, DosingEffect.NOW),
    EMPTY_RESERVOIR("empty_reservoir", R.string.emptyreservoir, DosingEffect.NOW),
    BATTERY_EMPTY("battery_empty", R.string.batterydischarged, DosingEffect.NOW),
    SHUTDOWN("shutdown", R.string.pumpshutdown, DosingEffect.NOW),
    PUMP_ERROR("pump_error", R.string.pumperror, DosingEffect.NOW),
    CHECK_SHAFT("check_shaft", R.string.checkshaft, DosingEffect.NOW),

    /** "Delivering less than preset basal rate". */
    BASAL_COMPARE("basal_compare", R.string.basalcompare, DosingEffect.NOW),

    // What these do to the delivery was never seen on a real pump: NOW until it is, as an unknown code of Carelevo.
    BASAL_MAX("basal_max", R.string.basalmax, DosingEffect.NOW),
    DAILY_MAX("daily_max", R.string.dailymax, DosingEffect.NOW),
    PUMP_CHECK_ERROR("pump_check_error", R.string.danai2_pump_check_error, DosingEffect.NOW),

    /** The pump's bolus block setting is on: no bolus, so no SMB either. */
    BOLUS_BLOCK("bolus_block", R.string.dana_bolus_block, DosingEffect.NOW),

    /** The pump clock is off by more than 1.5 h: the driver stops, so the loop gives nothing. */
    TIME_DIFFERENCE("time_difference", R.string.largetimedifftitle, DosingEffect.NOW),

    // The insulin still flows, but stops unless the user acts.
    LOW_BATTERY("low_battery", R.string.lowbattery, DosingEffect.SOON),
    LOW_RESERVOIR("low_reservoir", R.string.remaininsulinalert, DosingEffect.SOON),
    DAILY_LIMIT_NEAR("daily_limit_near", R.string.approachingdailylimit, DosingEffect.SOON),

    // Reminders the user set on the pump.
    BG_CHECK("bg_check", R.string.bloodsugarmeasurementalert, DosingEffect.ACTION),
    MISSED_BOLUS("missed_bolus", R.string.missedbolus, DosingEffect.ACTION);

    override val id: String get() = "$SOURCE.$key"
    override val source: String get() = SOURCE
    override val origin: AlertOrigin get() = AlertOrigin.PUMP
    override val title: TextRef get() = TextRef.AndroidRes(titleRes)
    override val isProtected: Boolean get() = effect.affectsDosing
    override val group: AlertGroup get() = AlertGroup.of(origin, listOf(effect))
    override val levels: Set<AlertSeverity> get() = listOf(effect).levels()

    /** The severity of its alerts. A pump has no glucose alarm, so each of its effects has one. */
    val severity: AlertSeverity get() = effect.severity ?: AlertSeverity.CRITICAL

    companion object {

        /** The source of every Dana alert, whichever Dana driver raised it. */
        const val SOURCE = "dana"
    }
}
