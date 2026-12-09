package app.aaps.pump.diaconn.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Acceptance T4 for the Diaconn G8 kinds: protected exactly when an effect affects dosing, in the pump group of those
 * effects, a severity for each report, and ids that never change.
 */
class DiaconnAlertKindTest {

    @Test
    fun aKindIsProtectedExactlyWhenOneOfItsEffectsAffectsDosing() {
        DiaconnAlertKind.entries.forEach { kind ->
            assertEquals(kind.effects.any { it.affectsDosing }, kind.isProtected)
        }
        // Every Diaconn alert stops the insulin or will stop it unless the user acts
        assertTrue(DiaconnAlertKind.entries.all { it.isProtected })
    }

    @Test
    fun eachKindIsInThePumpGroupOfItsEffects() {
        DiaconnAlertKind.entries.forEach { kind ->
            assertEquals(AlertGroup.of(AlertOrigin.PUMP, kind.effects), kind.group)
            assertEquals(AlertOrigin.PUMP, kind.origin)
            assertEquals(kind.group.isProtected, kind.isProtected)
        }
    }

    /** A pump has no glucose alarm: each effect has a severity, so no report is dropped. */
    @Test
    fun eachKindRingsWithTheSeveritiesOfItsEffects() {
        DiaconnAlertKind.entries.forEach { kind ->
            assertFalse(DosingEffect.GLUCOSE in kind.effects)
            val severities = kind.effects.map { it.severity }
            assertFalse(null in severities, "an effect of ${kind.id} has no severity")
            assertEquals(severities.filterNotNull().sorted(), kind.levels.sorted())
        }
    }

    /** The user's choice of a kind is stored under its id: an id must never change, and no two may be the same. */
    @Test
    fun theIdsStayAsTheyAre() {
        assertEquals(
            listOf("diaconn.injection_blocked", "diaconn.battery", "diaconn.insulin_lack", "diaconn.time_difference", "diaconn.daily_limit_near"),
            DiaconnAlertKind.entries.map { it.id }
        )
        assertEquals(setOf(DiaconnAlertKind.SOURCE), DiaconnAlertKind.entries.map { it.source }.toSet())
    }

    @Test
    fun anInjectionBlockStopsTheInsulinWhateverItsGrade() {
        for (grade in 1..4) for (process in 1..3)
            assertEquals(DosingEffect.NOW, DiaconnAlertKind.INJECTION_BLOCKED.effectOf(grade, process))
    }

    /** Battery and insulin: a warning while the pump gives insulin, critical once it stopped or the grade is critical. */
    @Test
    fun aBatteryOrInsulinReportIsCriticalOnlyWhenTheInsulinStopped() {
        for (kind in listOf(DiaconnAlertKind.BATTERY, DiaconnAlertKind.INSULIN_LACK)) {
            assertEquals(DosingEffect.SOON, kind.effectOf(grade = 2, process = 1))
            assertEquals(DosingEffect.SOON, kind.effectOf(grade = 3, process = 3))
            assertEquals(DosingEffect.NOW, kind.effectOf(grade = 2, process = DiaconnAlertKind.PROCESS_STOP))
            assertEquals(DosingEffect.NOW, kind.effectOf(grade = DiaconnAlertKind.GRADE_CRITICAL, process = 1))
            assertEquals(AlertSeverity.WARNING, kind.effectOf(grade = 2, process = 1).severity)
            assertEquals(AlertSeverity.CRITICAL, kind.effectOf(grade = 2, process = DiaconnAlertKind.PROCESS_STOP).severity)
        }
    }

    @Test
    fun theStatesHaveOneEffectEach() {
        assertEquals(listOf(DosingEffect.NOW), DiaconnAlertKind.TIME_DIFFERENCE.effects)
        assertEquals(listOf(DosingEffect.SOON), DiaconnAlertKind.DAILY_LIMIT_NEAR.effects)
    }
}
