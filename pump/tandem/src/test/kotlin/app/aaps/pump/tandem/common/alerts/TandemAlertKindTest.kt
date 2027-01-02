package app.aaps.pump.tandem.common.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.DosingEffect
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test

/**
 * Acceptance T4 for the Tandem kinds: protected exactly when the effect affects dosing, in the pump group of that effect,
 * a severity for each kind, and ids that never change.
 */
class TandemAlertKindTest {

    @Test
    fun `a kind is protected exactly when it affects dosing`() {
        TandemAlertKind.entries.forEach { kind ->
            assertWithMessage(kind.id).that(kind.isProtected).isEqualTo(kind.effect.affectsDosing)
        }
        // What the user may set to Silent or Off
        assertThat(TandemAlertKind.entries.filterNot { it.isProtected }).containsExactly(
            TandemAlertKind.MAX_BASAL, TandemAlertKind.NOT_CHARGING, TandemAlertKind.BOLUS_NOT_STARTED, TandemAlertKind.OTHER_ALERT, TandemAlertKind.LOW_BASAL,
            TandemAlertKind.PROFILE, TandemAlertKind.COMMAND_FAILED, TandemAlertKind.SETTINGS_NOT_CHANGED, TandemAlertKind.TIME_DIFFERENCE,
            TandemAlertKind.SITE_REMINDER, TandemAlertKind.SETTINGS_CHANGED, TandemAlertKind.TIME_UPDATED
        )
    }

    @Test
    fun `each kind is in the pump group of its effect`() {
        TandemAlertKind.entries.forEach { kind ->
            assertThat(kind.origin).isEqualTo(AlertOrigin.PUMP)
            assertThat(kind.group).isEqualTo(AlertGroup.of(AlertOrigin.PUMP, listOf(kind.effect)))
            assertWithMessage(kind.id).that(kind.group.isProtected).isEqualTo(kind.isProtected)
        }
    }

    /** A pump has no glucose alarm: each effect has a severity, so no alarm is dropped. */
    @Test
    fun `each kind rings with the severity of its effect`() {
        TandemAlertKind.entries.forEach { kind ->
            assertThat(kind.effect).isNotEqualTo(DosingEffect.GLUCOSE)
            assertWithMessage(kind.id).that(kind.levels).containsExactly(kind.effect.severity)
        }
    }

    @Test
    fun `each alarm of the pump rings until the user answers`() {
        TandemPumpAlarm.entries.forEach { alarm ->
            assertWithMessage(alarm.name).that(alarm.kind.levels).containsExactly(AlertSeverity.CRITICAL)
        }
        assertThat(TandemAlertKind.OTHER_ALARM.levels).containsExactly(AlertSeverity.CRITICAL)
        assertThat(TandemAlertKind.MALFUNCTION.levels).containsExactly(AlertSeverity.CRITICAL)
    }

    /** Little insulin or battery: the pump still gives insulin, so one chime, and the user cannot switch it off. */
    @Test
    fun `what will stop the insulin soon warns and is protected`() {
        listOf(TandemAlertKind.LOW_INSULIN, TandemAlertKind.LOW_BATTERY, TandemAlertKind.AUTO_OFF_SOON).forEach { kind ->
            assertWithMessage(kind.id).that(kind.effect).isEqualTo(DosingEffect.SOON)
        }
    }

    /** The user's choice of a kind is stored under its id: an id must never change, and no two may be the same. */
    @Test
    fun `the ids stay as they are`() {
        assertThat(TandemAlertKind.entries.map { it.id }).containsExactly(
            "tandem.occlusion", "tandem.cartridge", "tandem.battery", "tandem.environment", "tandem.delivery_off",
            "tandem.auto_off", "tandem.pump_restart", "tandem.change_not_finished", "tandem.pump_loop", "tandem.malfunction", "tandem.other_alarm",
            "tandem.low_insulin", "tandem.low_battery", "tandem.auto_off_soon", "tandem.max_basal", "tandem.not_charging",
            "tandem.bolus_not_started", "tandem.other_alert", "tandem.low_basal",
            "tandem.bolus_not_confirmed", "tandem.bolus_not_stopped", "tandem.temp_basal_may_run", "tandem.pairing",
            "tandem.profile", "tandem.command_failed", "tandem.settings_not_changed", "tandem.time_difference", "tandem.site_reminder",
            "tandem.settings_changed", "tandem.time_updated"
        ).inOrder()
        assertThat(TandemAlertKind.entries.map { it.source }.toSet()).containsExactly(TandemAlertKind.SOURCE)
    }

    /** What the pump reports must not take the place of an alert that the driver raises by itself: that one has the key of its kind. */
    @Test
    fun `no kind has a key like the ones of the pump's reports`() {
        TandemAlertKind.entries.forEach { kind ->
            assertWithMessage(kind.id).that(TandemPumpNotice.Report.entries.filter { kind.key.startsWith(it.keyPrefix) }).isEmpty()
        }
    }
}
