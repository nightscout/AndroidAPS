package app.aaps.pump.dana.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.alerts.levels
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.dana.DanaStrings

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
    private val titleText: TextRef,
    /** What its events do to dosing. Each Dana title has one. */
    val effect: DosingEffect
) : AlertKind {

    // Insulin delivery has stopped, or the pump does not give what AAPS thinks it gives.
    OCCLUSION("occlusion", DanaStrings.occlusion, DosingEffect.NOW),
    EMPTY_RESERVOIR("empty_reservoir", DanaStrings.emptyreservoir, DosingEffect.NOW),
    BATTERY_EMPTY("battery_empty", DanaStrings.batterydischarged, DosingEffect.NOW),
    SHUTDOWN("shutdown", DanaStrings.pumpshutdown, DosingEffect.NOW),
    PUMP_ERROR("pump_error", DanaStrings.pumperror, DosingEffect.NOW),
    CHECK_SHAFT("check_shaft", DanaStrings.checkshaft, DosingEffect.NOW),

    /** "Delivering less than preset basal rate". */
    BASAL_COMPARE("basal_compare", DanaStrings.basalcompare, DosingEffect.NOW),

    // What these do to the delivery was never seen on a real pump: NOW until it is, as an unknown code of Carelevo.
    BASAL_MAX("basal_max", DanaStrings.basalmax, DosingEffect.NOW),
    DAILY_MAX("daily_max", DanaStrings.dailymax, DosingEffect.NOW),
    PUMP_CHECK_ERROR("pump_check_error", DanaStrings.danai2_pump_check_error, DosingEffect.NOW),

    /** The pump's bolus block setting is on: no bolus, so no SMB either. */
    BOLUS_BLOCK("bolus_block", DanaStrings.dana_bolus_block, DosingEffect.NOW),

    /** The pump clock is off by more than 1.5 h: the driver stops, so the loop gives nothing. */
    TIME_DIFFERENCE("time_difference", DanaStrings.largetimedifftitle, DosingEffect.NOW),

    // The insulin still flows, but stops unless the user acts.
    LOW_BATTERY("low_battery", DanaStrings.lowbattery, DosingEffect.SOON),
    LOW_RESERVOIR("low_reservoir", DanaStrings.remaininsulinalert, DosingEffect.SOON),
    DAILY_LIMIT_NEAR("daily_limit_near", DanaStrings.approachingdailylimit, DosingEffect.SOON),

    // Reminders the user set on the pump.
    BG_CHECK("bg_check", DanaStrings.bloodsugarmeasurementalert, DosingEffect.ACTION),
    MISSED_BOLUS("missed_bolus", DanaStrings.missedbolus, DosingEffect.ACTION);

    override val id: String get() = "$SOURCE.$key"
    override val source: String get() = SOURCE
    override val origin: AlertOrigin get() = AlertOrigin.PUMP
    override val title: TextRef get() = titleText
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
