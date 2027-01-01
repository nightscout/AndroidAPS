package app.aaps.pump.medtrum.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.pump.medtrum.comm.enums.AlarmState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Acceptance T4 for the Medtrum kinds: protected exactly when an effect affects dosing, in the pump group of those
 * effects, a severity for each cause, ids that never change, and what each alarm of the patch is.
 */
class MedtrumAlertKindTest {

    @Test
    fun `a kind is protected exactly when one of its effects affects dosing`() {
        MedtrumAlertKind.entries.forEach { kind -> assertEquals(kind.effects.any { it.affectsDosing }, kind.isProtected, kind.id) }
        // Every alarm of a patch stops the insulin or will stop it
        assertTrue(MedtrumAlertKind.entries.all { it.isProtected })
    }

    @Test
    fun `each kind is in the pump group of its effects`() {
        MedtrumAlertKind.entries.forEach { kind ->
            assertEquals(AlertGroup.of(AlertOrigin.PUMP, kind.effects), kind.group)
            assertEquals(AlertOrigin.PUMP, kind.origin)
            assertEquals(kind.group.isProtected, kind.isProtected)
        }
    }

    /** A pump has no glucose alarm: each effect has a severity, so no alarm is dropped. */
    @Test
    fun `each kind rings with the severities of its effects`() {
        MedtrumAlertKind.entries.forEach { kind ->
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
                "medtrum.occlusion", "medtrum.reservoir", "medtrum.battery", "medtrum.expiration", "medtrum.patch_fault",
                "medtrum.base_fault", "medtrum.suspended", "medtrum.patch_restarted", "medtrum.record_skipped", "medtrum.time_not_set"
            ),
            MedtrumAlertKind.entries.map { it.id }
        )
        assertEquals(setOf(MedtrumAlertKind.SOURCE), MedtrumAlertKind.entries.map { it.source }.toSet())
    }

    @Test
    fun `each alarm of the patch has a kind that has its effect`() {
        assertNull(MedtrumAlertKind.causeOf(AlarmState.NONE))
        AlarmState.entries.minus(AlarmState.NONE).forEach { alarm ->
            val cause = assertNotNull(MedtrumAlertKind.causeOf(alarm), alarm.name)
            assertTrue(cause.effect in cause.kind.effects, "$alarm is not an effect of ${cause.kind}")
        }
    }

    /** With these two the patch gives all insulin. With a low battery it gives no bolus, with each other alarm nothing. */
    @Test
    fun `only a low reservoir and the coming expiry are for later`() {
        assertEquals(
            setOf(AlarmState.PUMP_LOW_RESERVOIR, AlarmState.PUMP_EXPIRES_SOON),
            AlarmState.entries.filter { MedtrumAlertKind.causeOf(it)?.effect == DosingEffect.SOON }.toSet()
        )
    }

    /** What the user can start again has the action. A patch that stopped for good must be changed. */
    @Test
    fun `the alarms that the user can reset`() {
        assertEquals(
            setOf(
                AlarmState.LOW_BG_SUSPENDED, AlarmState.LOW_BG_SUSPENDED2, AlarmState.AUTO_SUSPENDED, AlarmState.HOURLY_MAX_SUSPENDED,
                AlarmState.DAILY_MAX_SUSPENDED, AlarmState.SUSPENDED, AlarmState.PAUSED
            ),
            AlarmState.entries.filter { MedtrumAlertKind.causeOf(it)?.kind == MedtrumAlertKind.SUSPENDED }.toSet()
        )
    }
}
