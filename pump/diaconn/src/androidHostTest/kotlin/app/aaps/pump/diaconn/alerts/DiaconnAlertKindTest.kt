package app.aaps.pump.diaconn.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * Acceptance T4 for the Diaconn G8 kinds: protected exactly when an effect affects dosing, in the pump group of those
 * effects, a severity for each report, and ids that never change.
 */
class DiaconnAlertKindTest {

    @Test
    fun aKindIsProtectedExactlyWhenOneOfItsEffectsAffectsDosing() {
        DiaconnAlertKind.entries.forEach { kind ->
            assertThat(kind.isProtected).isEqualTo(kind.effects.any { it.affectsDosing })
        }
        // Every Diaconn alert stops the insulin or will stop it unless the user acts
        assertThat(DiaconnAlertKind.entries.all { it.isProtected }).isTrue()
    }

    @Test
    fun eachKindIsInThePumpGroupOfItsEffects() {
        DiaconnAlertKind.entries.forEach { kind ->
            assertThat(kind.group).isEqualTo(AlertGroup.of(AlertOrigin.PUMP, kind.effects))
            assertThat(kind.origin).isEqualTo(AlertOrigin.PUMP)
            assertThat(kind.isProtected).isEqualTo(kind.group.isProtected)
        }
    }

    /** A pump has no glucose alarm: each effect has a severity, so no report is dropped. */
    @Test
    fun eachKindRingsWithTheSeveritiesOfItsEffects() {
        DiaconnAlertKind.entries.forEach { kind ->
            assertThat(kind.effects).doesNotContain(DosingEffect.GLUCOSE)
            assertThat(kind.levels).containsExactlyElementsIn(kind.effects.map { it.severity })
        }
    }

    /** The user's choice of a kind is stored under its id: an id must never change, and no two may be the same. */
    @Test
    fun theIdsStayAsTheyAre() {
        assertThat(DiaconnAlertKind.entries.map { it.id }).containsExactly(
            "diaconn.injection_blocked", "diaconn.battery", "diaconn.insulin_lack", "diaconn.time_difference", "diaconn.daily_limit_near"
        ).inOrder()
        assertThat(DiaconnAlertKind.entries.map { it.source }.toSet()).containsExactly(DiaconnAlertKind.SOURCE)
    }

    @Test
    fun anInjectionBlockStopsTheInsulinWhateverItsGrade() {
        for (grade in 1..4) for (process in 1..3)
            assertThat(DiaconnAlertKind.INJECTION_BLOCKED.effectOf(grade, process)).isEqualTo(DosingEffect.NOW)
    }

    /** Battery and insulin: a warning while the pump gives insulin, critical once it stopped or the grade is critical. */
    @Test
    fun aBatteryOrInsulinReportIsCriticalOnlyWhenTheInsulinStopped() {
        for (kind in listOf(DiaconnAlertKind.BATTERY, DiaconnAlertKind.INSULIN_LACK)) {
            assertThat(kind.effectOf(grade = 2, process = 1)).isEqualTo(DosingEffect.SOON)
            assertThat(kind.effectOf(grade = 3, process = 3)).isEqualTo(DosingEffect.SOON)
            assertThat(kind.effectOf(grade = 2, process = DiaconnAlertKind.PROCESS_STOP)).isEqualTo(DosingEffect.NOW)
            assertThat(kind.effectOf(grade = DiaconnAlertKind.GRADE_CRITICAL, process = 1)).isEqualTo(DosingEffect.NOW)
            assertThat(kind.effectOf(grade = 2, process = 1).severity).isEqualTo(AlertSeverity.WARNING)
            assertThat(kind.effectOf(grade = 2, process = DiaconnAlertKind.PROCESS_STOP).severity).isEqualTo(AlertSeverity.CRITICAL)
        }
    }

    @Test
    fun theStatesHaveOneEffectEach() {
        assertThat(DiaconnAlertKind.TIME_DIFFERENCE.effects).containsExactly(DosingEffect.NOW)
        assertThat(DiaconnAlertKind.DAILY_LIMIT_NEAR.effects).containsExactly(DosingEffect.SOON)
    }
}
