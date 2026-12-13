package app.aaps.pump.dana.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/**
 * Acceptance T4 for the Dana kinds: protected exactly when the effect affects dosing, in the pump group of that effect,
 * and with ids that never change. That each alarm cause of a Dana has its kind is in the drivers' tests
 * (`DanaRSAlarmCodesTest`, `MsgErrorTest`).
 */
class DanaAlertKindTest {

    @Test
    fun aKindIsProtectedExactlyWhenItsEffectAffectsDosing() {
        DanaAlertKind.entries.forEach { kind ->
            assertEquals(kind.effect.affectsDosing, kind.isProtected)
        }
    }

    @Test
    fun eachKindIsInThePumpGroupOfItsEffect() {
        DanaAlertKind.entries.forEach { kind ->
            assertEquals(AlertGroup.of(AlertOrigin.PUMP, listOf(kind.effect)), kind.group)
            assertEquals(AlertOrigin.PUMP, kind.origin)
        }
    }

    /** A pump has no glucose alarm, so each kind rings with the severity of its effect. */
    @Test
    fun eachKindRingsWithTheSeverityOfItsEffect() {
        DanaAlertKind.entries.forEach { kind ->
            assertNotEquals(DosingEffect.GLUCOSE, kind.effect)
            assertEquals(kind.effect.severity, kind.severity)
            assertEquals(listOf(kind.severity).groupingBy { it }.eachCount(), kind.levels.toList().groupingBy { it }.eachCount())
        }
    }

    /** The user's choice of a kind is stored under its id: an id must never change, and no two may be the same. */
    @Test
    fun theIdsStayAsTheyAre() {
        assertEquals(listOf("dana.occlusion", "dana.empty_reservoir", "dana.battery_empty", "dana.shutdown", "dana.pump_error",
            "dana.check_shaft", "dana.basal_compare", "dana.basal_max", "dana.daily_max", "dana.pump_check_error",
            "dana.bolus_block", "dana.time_difference", "dana.low_battery", "dana.low_reservoir", "dana.daily_limit_near",
            "dana.bg_check", "dana.missed_bolus"), DanaAlertKind.entries.map { it.id }.toList())
        assertEquals(listOf(DanaAlertKind.SOURCE).groupingBy { it }.eachCount(), DanaAlertKind.entries.map { it.source }.toSet().toList().groupingBy { it }.eachCount())
    }

    /** The sorting agreed on 2026-12-01. */
    @Test
    fun theEffectsAreAsAgreed() {
        val byEffect = DanaAlertKind.entries.groupBy({ it.effect }, { it })
        assertEquals(listOf(DanaAlertKind.LOW_BATTERY, DanaAlertKind.LOW_RESERVOIR, DanaAlertKind.DAILY_LIMIT_NEAR).groupingBy { it }.eachCount(), byEffect.getValue(DosingEffect.SOON).toList().groupingBy { it }.eachCount())
        assertEquals(listOf(DanaAlertKind.BG_CHECK, DanaAlertKind.MISSED_BOLUS).groupingBy { it }.eachCount(), byEffect.getValue(DosingEffect.ACTION).toList().groupingBy { it }.eachCount())
        assertNull(byEffect[DosingEffect.INFO])
        // Everything else stops the insulin or is not known to be harmless
        assertEquals(listOf(AlertSeverity.CRITICAL).groupingBy { it }.eachCount(), byEffect[DosingEffect.NOW]!!.map { it.severity }.toSet().toList().groupingBy { it }.eachCount())
        assertEquals(DanaAlertKind.entries.size - 5, byEffect.getValue(DosingEffect.NOW).size)
    }
}
