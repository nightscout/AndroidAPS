package app.aaps.pump.equil.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.equil.R
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Acceptance T4 for the Equil kinds: protected exactly when an effect affects dosing, in the pump group of those
 * effects, a severity for each cause, ids that never change, and the pump log records that are alarms.
 */
class EquilAlertKindTest {

    @Test
    fun `a kind is protected exactly when one of its effects affects dosing`() {
        EquilAlertKind.entries.forEach { kind ->
            assertEquals(kind.effects.any { it.affectsDosing }, kind.isProtected)
        }
        // Only the bolus correction, which is information, may be set to Silent or Off
        assertEquals(listOf(EquilAlertKind.BOLUS_CORRECTED), EquilAlertKind.entries.filterNot { it.isProtected })
    }

    @Test
    fun `each kind is in the pump group of its effects`() {
        EquilAlertKind.entries.forEach { kind ->
            assertEquals(AlertGroup.of(AlertOrigin.PUMP, kind.effects), kind.group)
            assertEquals(AlertOrigin.PUMP, kind.origin)
            assertEquals(kind.group.isProtected, kind.isProtected)
        }
    }

    /** A pump has no glucose alarm: each effect has a severity, so no alarm is dropped. */
    @Test
    fun `each kind rings with the severities of its effects`() {
        EquilAlertKind.entries.forEach { kind ->
            assertFalse(DosingEffect.GLUCOSE in kind.effects)
            val severities = kind.effects.map { it.severity }
            assertFalse(null in severities, "an effect of ${kind.id} has no severity")
            assertEquals(severities.filterNotNull().sorted(), kind.levels.sorted())
        }
    }

    /** The user's choice of a kind is stored under its id: an id must never change, and no two may be the same. */
    @Test
    fun `the ids stay as they are`() {
        assertEquals(
            listOf(
                "equil.reservoir", "equil.battery", "equil.blockage", "equil.motor_reversal", "equil.motor_malfunction",
                "equil.auto_off", "equil.infusion_stopped", "equil.bolus_corrected"
            ),
            EquilAlertKind.entries.map { it.id }
        )
        assertEquals(setOf(EquilAlertKind.SOURCE), EquilAlertKind.entries.map { it.source }.toSet())
    }

    /** Port, type and level of each pump log record that is an alarm, with what it does to dosing. */
    @Test
    fun `the pump log records that are alarms`() {
        fun check(port: Int, type: Int, level: Int, kind: EquilAlertKind, effect: DosingEffect) {
            val alarm = EquilAlertKind.alarmOf(port, type, level)
            assertEquals(kind, alarm?.kind, "($port, $type, $level)")
            assertEquals(effect, alarm?.effect, "($port, $type, $level)")
            assertTrue(effect in kind.effects, "($port, $type, $level) is not an effect of $kind")
        }
        check(4, 1, 2, EquilAlertKind.RESERVOIR, DosingEffect.NOW)
        check(4, 2, 2, EquilAlertKind.BLOCKAGE, DosingEffect.NOW)
        check(4, 3, 0, EquilAlertKind.MOTOR_REVERSAL, DosingEffect.NOW)
        check(4, 3, 2, EquilAlertKind.MOTOR_MALFUNCTION, DosingEffect.NOW)
        check(4, 6, 1, EquilAlertKind.AUTO_OFF, DosingEffect.SOON)
        check(4, 6, 2, EquilAlertKind.AUTO_OFF, DosingEffect.NOW)
        check(5, 1, 2, EquilAlertKind.INFUSION_STOPPED, DosingEffect.NOW)
    }

    @Test
    fun `records that are no alarm`() {
        // Pump rewind, at every reservoir change: it once raised "auto off" (#5077)
        assertNull(EquilAlertKind.alarmOf(4, 8, 0))
        // Battery empty: the pump is dead then, AAPS reads it only later
        assertNull(EquilAlertKind.alarmOf(5, 0, 2))
        // Reservoir low and battery low: the levels the pump sends are the alerts
        assertNull(EquilAlertKind.alarmOf(4, 1, 1))
        assertNull(EquilAlertKind.alarmOf(5, 0, 1))
        // A bolus or a basal
        assertNull(EquilAlertKind.alarmOf(4, 0, 0))
        assertNull(EquilAlertKind.alarmOf(99, 99, 99))
    }

    @Test
    fun `the text under the title says more than the title, or there is none`() {
        assertNull(EquilAlertKind.alarmOf(4, 2, 2)?.text)
        assertNull(EquilAlertKind.alarmOf(4, 6, 2)?.text)
        assertEquals(TextRef.AndroidRes(R.string.equil_history_item2), EquilAlertKind.alarmOf(4, 1, 2)?.text)
        assertEquals(TextRef.AndroidRes(R.string.equil_shutdown_be), EquilAlertKind.alarmOf(4, 6, 1)?.text)
    }
}
