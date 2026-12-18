package app.aaps.pump.omnipod.common.alerts

import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** T4: every fault and every alert slot of the pod has a kind, and each kind is protected when it affects dosing. */
class OmnipodAlertKindTest {

    @Test
    fun everyFaultHasAKind() {
        AlarmType.entries.filter { it != AlarmType.NONE }.forEach { fault ->
            assertThat(OmnipodAlertKind.of(fault)).isNotNull()
        }
        assertThat(OmnipodAlertKind.of(AlarmType.NONE)).isNull()
    }

    @Test
    fun theFaultGroupsHaveTheirKinds() {
        assertThat(OmnipodAlertKind.of(AlarmType.ALARM_OCCLUDED)).isEqualTo(OmnipodAlertKind.OCCLUSION)
        assertThat(OmnipodAlertKind.of(AlarmType.ALARM_EMPTY_RESERVOIR)).isEqualTo(OmnipodAlertKind.EMPTY_RESERVOIR)
        assertThat(OmnipodAlertKind.of(AlarmType.ALARM_PUMP_EXPIRED)).isEqualTo(OmnipodAlertKind.POD_EXPIRED)
        assertThat(OmnipodAlertKind.of(AlarmType.ALARM_ALERT0)).isEqualTo(OmnipodAlertKind.POD_SHUT_OFF)
        assertThat(OmnipodAlertKind.of(AlarmType.ALARM_ALERT7)).isEqualTo(OmnipodAlertKind.POD_SHUT_OFF)
        // A fault AAPS cannot read is still a stopped pod
        assertThat(OmnipodAlertKind.of(AlarmType.UNKNOWN)).isEqualTo(OmnipodAlertKind.POD_ERROR)
    }

    @Test
    fun everySlotHasAKind() {
        AlertType.entries.forEach { slot -> assertThat(OmnipodAlertKind.of(slot)).isNotNull() }
        assertThat(OmnipodAlertKind.of(AlertType.EXPIRATION)).isEqualTo(OmnipodAlertKind.POD_EXPIRES)
        assertThat(OmnipodAlertKind.of(AlertType.EXPIRATION_IMMINENT)).isEqualTo(OmnipodAlertKind.POD_SHUTS_OFF_SOON)
        assertThat(OmnipodAlertKind.of(AlertType.USER_SET_EXPIRATION)).isEqualTo(OmnipodAlertKind.EXPIRY_REMINDER)
        assertThat(OmnipodAlertKind.of(AlertType.SUSPEND_ENDED)).isEqualTo(OmnipodAlertKind.DELIVERY_SUSPENDED)
        assertThat(OmnipodAlertKind.of(AlertType.UNKNOWN)).isEqualTo(OmnipodAlertKind.UNKNOWN_POD_ALERT)
    }

    @Test
    fun theIdsAreUniqueAndStable() {
        val ids = OmnipodAlertKind.entries.map { it.id }
        assertThat(ids).containsNoDuplicates()
        ids.forEach { assertThat(it).startsWith("omnipod.") }
        // Stored with the user's choice: never change these
        assertThat(OmnipodAlertKind.OCCLUSION.id).isEqualTo("omnipod.occlusion")
        assertThat(OmnipodAlertKind.DELIVERY_SUSPENDED.id).isEqualTo("omnipod.delivery_suspended")
    }

    @Test
    fun aKindThatAffectsDosingIsProtected() {
        OmnipodAlertKind.entries.forEach { kind ->
            assertThat(kind.isProtected).isEqualTo(kind.effect.affectsDosing)
        }
        assertThat(OmnipodAlertKind.EXPIRY_REMINDER.isProtected).isFalse()
        assertThat(OmnipodAlertKind.LOW_RESERVOIR.isProtected).isTrue()
    }

    @Test
    fun theEffectsAreTheAgreedOnes() {
        val now = OmnipodAlertKind.entries.filter { it.effect == DosingEffect.NOW }
        assertThat(now).hasSize(10)
        assertThat(OmnipodAlertKind.entries.filter { it.effect == DosingEffect.SOON }).hasSize(4)
        assertThat(OmnipodAlertKind.entries.filter { it.effect == DosingEffect.ACTION }).containsExactly(OmnipodAlertKind.EXPIRY_REMINDER)
        now.forEach { assertThat(it.severity).isEqualTo(AlertSeverity.CRITICAL) }
    }
}
