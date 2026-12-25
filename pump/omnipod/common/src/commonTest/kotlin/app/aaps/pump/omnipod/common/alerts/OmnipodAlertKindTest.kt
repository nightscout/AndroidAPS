package app.aaps.pump.omnipod.common.alerts

import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T4: every fault and every alert slot of the pod has a kind, and each kind is protected when it affects dosing. */
class OmnipodAlertKindTest {

    @Test
    fun everyFaultHasAKind() {
        AlarmType.entries.filter { it != AlarmType.NONE }.forEach { fault ->
            assertNotNull(OmnipodAlertKind.of(fault))
        }
        assertNull(OmnipodAlertKind.of(AlarmType.NONE))
    }

    @Test
    fun theFaultGroupsHaveTheirKinds() {
        assertEquals(OmnipodAlertKind.OCCLUSION, OmnipodAlertKind.of(AlarmType.ALARM_OCCLUDED))
        assertEquals(OmnipodAlertKind.EMPTY_RESERVOIR, OmnipodAlertKind.of(AlarmType.ALARM_EMPTY_RESERVOIR))
        assertEquals(OmnipodAlertKind.POD_EXPIRED, OmnipodAlertKind.of(AlarmType.ALARM_PUMP_EXPIRED))
        assertEquals(OmnipodAlertKind.POD_SHUT_OFF, OmnipodAlertKind.of(AlarmType.ALARM_ALERT0))
        assertEquals(OmnipodAlertKind.POD_SHUT_OFF, OmnipodAlertKind.of(AlarmType.ALARM_ALERT7))
        // A fault AAPS cannot read is still a stopped pod
        assertEquals(OmnipodAlertKind.POD_ERROR, OmnipodAlertKind.of(AlarmType.UNKNOWN))
    }

    @Test
    fun everySlotHasAKind() {
        AlertType.entries.forEach { slot -> assertNotNull(OmnipodAlertKind.of(slot)) }
        assertEquals(OmnipodAlertKind.POD_EXPIRES, OmnipodAlertKind.of(AlertType.EXPIRATION))
        assertEquals(OmnipodAlertKind.POD_SHUTS_OFF_SOON, OmnipodAlertKind.of(AlertType.EXPIRATION_IMMINENT))
        assertEquals(OmnipodAlertKind.EXPIRY_REMINDER, OmnipodAlertKind.of(AlertType.USER_SET_EXPIRATION))
        assertEquals(OmnipodAlertKind.DELIVERY_SUSPENDED, OmnipodAlertKind.of(AlertType.SUSPEND_ENDED))
        assertEquals(OmnipodAlertKind.UNKNOWN_POD_ALERT, OmnipodAlertKind.of(AlertType.UNKNOWN))
    }

    @Test
    fun theIdsAreUniqueAndStable() {
        val ids = OmnipodAlertKind.entries.map { it.id }
        assertEquals(ids.toList().distinct(), ids.toList())
        ids.forEach { assertTrue(it.startsWith("omnipod.")) }
        // Stored with the user's choice: never change these
        assertEquals("omnipod.occlusion", OmnipodAlertKind.OCCLUSION.id)
        assertEquals("omnipod.delivery_suspended", OmnipodAlertKind.DELIVERY_SUSPENDED.id)
    }

    @Test
    fun aKindThatAffectsDosingIsProtected() {
        OmnipodAlertKind.entries.forEach { kind ->
            assertEquals(kind.effect.affectsDosing, kind.isProtected)
        }
        assertFalse(OmnipodAlertKind.EXPIRY_REMINDER.isProtected)
        assertTrue(OmnipodAlertKind.LOW_RESERVOIR.isProtected)
    }

    @Test
    fun theEffectsAreTheAgreedOnes() {
        val now = OmnipodAlertKind.entries.filter { it.effect == DosingEffect.NOW }
        assertEquals(10, now.size)
        assertEquals(4, (OmnipodAlertKind.entries.filter { it.effect == DosingEffect.SOON }).size)
        assertEquals(listOf(OmnipodAlertKind.EXPIRY_REMINDER), (OmnipodAlertKind.entries.filter { it.effect == DosingEffect.ACTION }).toList())
        now.forEach { assertEquals(AlertSeverity.CRITICAL, it.severity) }
    }
}
