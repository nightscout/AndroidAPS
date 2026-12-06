package app.aaps.pump.diaconn.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.alerts.levels
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.diaconn.R

/**
 * The kinds of the Diaconn G8's alerts, as the user sees them in the alert settings (`_docs/ALARMS.md`, section 6).
 *
 * One kind per title the user sees. Protected when one of its events affects dosing ([DosingEffect.affectsDosing]): the
 * user cannot set it to Silent or Off. In the settings it is in the pump's group of its effects ([AlertGroup.of]).
 *
 * [id] is written out, not taken from the title: the title is an Android resource id while this module is Android only,
 * and that number changes with each build. Never change an id: the user's choice for the kind is stored under it.
 */
enum class DiaconnAlertKind(
    /** The alert's key inside [SOURCE], and the end of [id]. */
    val key: String,
    private val titleRes: Int,
    /** What its events can do to dosing. */
    val effects: List<DosingEffect>
) : AlertKind {

    /** The insulin cannot get out (report 0xD8): the delivery has stopped. */
    INJECTION_BLOCKED("injection_blocked", R.string.injectionblocked, listOf(DosingEffect.NOW)),

    /** The battery runs low (report 0xD7): the pump stops unless the user acts, or it has stopped already. */
    BATTERY("battery", R.string.batterywarning, listOf(DosingEffect.SOON, DosingEffect.NOW)),

    /** The reservoir runs low (report 0xD9): the insulin stops unless the user acts, or it has stopped already. */
    INSULIN_LACK("insulin_lack", R.string.insulinlackwarning, listOf(DosingEffect.SOON, DosingEffect.NOW)),

    /** The pump clock is off by more than 1.5 h, or the pump has no real time: the driver stops, so the loop gives nothing. */
    TIME_DIFFERENCE("time_difference", R.string.largetimedifftitle, listOf(DosingEffect.NOW)),

    /** The insulin given today is near the most the pump gives in one day. */
    DAILY_LIMIT_NEAR("daily_limit_near", R.string.approachingdailylimit, listOf(DosingEffect.SOON));

    override val id: String get() = "$SOURCE.$key"
    override val source: String get() = SOURCE
    override val origin: AlertOrigin get() = AlertOrigin.PUMP
    override val title: TextRef get() = TextRef.AndroidRes(titleRes)
    override val isProtected: Boolean get() = effects.any { it.affectsDosing }
    override val group: AlertGroup get() = AlertGroup.of(origin, effects)
    override val levels: Set<AlertSeverity> get() = effects.levels()

    /**
     * What a report of this kind does to dosing, from the report's [grade] (1 info, 2 warning, 3 major, 4 critical) and
     * [process] (1 skip, 2 stop, 3 ignore). A kind with one effect has only that one. Otherwise the insulin has stopped
     * when the pump says it stopped, or when the grade is critical: what a critical report does was never seen on a
     * real pump, so it counts as stopped until it is.
     */
    fun effectOf(grade: Int, process: Int): DosingEffect =
        effects.singleOrNull()
            ?: if (process == PROCESS_STOP || grade == GRADE_CRITICAL) DosingEffect.NOW else DosingEffect.SOON

    companion object {

        /** The source of every Diaconn alert. */
        const val SOURCE = "diaconn"

        /** The process of a report when the pump stopped the delivery. */
        const val PROCESS_STOP = 2

        /** The highest grade of a report. */
        const val GRADE_CRITICAL = 4
    }
}
