package app.aaps.pump.dana.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * Acceptance T4 for the Dana kinds: protected exactly when the effect affects dosing, in the pump group of that effect,
 * and with ids that never change. That each alarm cause of a Dana has its kind is in the drivers' tests
 * (`DanaRSAlarmCodesTest`, `MsgErrorTest`).
 */
class DanaAlertKindTest {

    @Test
    fun aKindIsProtectedExactlyWhenItsEffectAffectsDosing() {
        DanaAlertKind.entries.forEach { kind ->
            assertThat(kind.isProtected).isEqualTo(kind.effect.affectsDosing)
        }
    }

    @Test
    fun eachKindIsInThePumpGroupOfItsEffect() {
        DanaAlertKind.entries.forEach { kind ->
            assertThat(kind.group).isEqualTo(AlertGroup.of(AlertOrigin.PUMP, listOf(kind.effect)))
            assertThat(kind.origin).isEqualTo(AlertOrigin.PUMP)
        }
    }

    /** A pump has no glucose alarm, so each kind rings with the severity of its effect. */
    @Test
    fun eachKindRingsWithTheSeverityOfItsEffect() {
        DanaAlertKind.entries.forEach { kind ->
            assertThat(kind.effect).isNotEqualTo(DosingEffect.GLUCOSE)
            assertThat(kind.severity).isEqualTo(kind.effect.severity)
            assertThat(kind.levels).containsExactly(kind.severity)
        }
    }

    /** The user's choice of a kind is stored under its id: an id must never change, and no two may be the same. */
    @Test
    fun theIdsStayAsTheyAre() {
        assertThat(DanaAlertKind.entries.map { it.id }).containsExactly(
            "dana.occlusion", "dana.empty_reservoir", "dana.battery_empty", "dana.shutdown", "dana.pump_error",
            "dana.check_shaft", "dana.basal_compare", "dana.basal_max", "dana.daily_max", "dana.pump_check_error",
            "dana.bolus_block", "dana.time_difference", "dana.low_battery", "dana.low_reservoir", "dana.daily_limit_near",
            "dana.bg_check", "dana.missed_bolus"
        ).inOrder()
        assertThat(DanaAlertKind.entries.map { it.source }.toSet()).containsExactly(DanaAlertKind.SOURCE)
    }

    /** The sorting agreed on 2026-12-01. */
    @Test
    fun theEffectsAreAsAgreed() {
        val byEffect = DanaAlertKind.entries.groupBy({ it.effect }, { it })
        assertThat(byEffect[DosingEffect.SOON]).containsExactly(
            DanaAlertKind.LOW_BATTERY, DanaAlertKind.LOW_RESERVOIR, DanaAlertKind.DAILY_LIMIT_NEAR
        )
        assertThat(byEffect[DosingEffect.ACTION]).containsExactly(DanaAlertKind.BG_CHECK, DanaAlertKind.MISSED_BOLUS)
        assertThat(byEffect[DosingEffect.INFO]).isNull()
        // Everything else stops the insulin or is not known to be harmless
        assertThat(byEffect[DosingEffect.NOW]!!.map { it.severity }.toSet()).containsExactly(AlertSeverity.CRITICAL)
        assertThat(byEffect[DosingEffect.NOW]).hasSize(DanaAlertKind.entries.size - 5)
    }
}
