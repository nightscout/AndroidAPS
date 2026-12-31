package info.nightscout.pump.combov2.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.DosingEffect
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import info.nightscout.comboctl.parser.AlertScreenContent
import org.junit.jupiter.api.Test

/** Acceptance T4 for the Combo kinds: every alert screen has its kind, protected exactly when it affects dosing. */
class ComboAlertKindTest {

    private val state = AlertScreenContent.AlertScreenState.TO_SNOOZE

    @Test
    fun aKindFollowsItsEffect() {
        ComboAlertKind.entries.forEach { kind ->
            assertWithMessage(kind.name).that(kind.isProtected).isEqualTo(kind.effect.affectsDosing)
            assertWithMessage(kind.name).that(kind.group).isEqualTo(AlertGroup.of(AlertOrigin.PUMP, listOf(kind.effect)))
            assertWithMessage(kind.name).that(kind.effect.severity).isEqualTo(kind.severity)
            assertWithMessage(kind.name).that(kind.levels).containsExactly(kind.severity)
        }
    }

    /** The Combo stops the insulin at each error, so each one rings, also one that is not known. */
    @Test
    fun everyErrorIsNow() {
        val kinds = (0..99).associateWith { ComboAlertKind.of(AlertScreenContent.Error(it, state)) }

        kinds.forEach { (code, kind) -> assertWithMessage("E$code").that(kind.effect).isEqualTo(DosingEffect.NOW) }
        assertThat(kinds.filterValues { it != ComboAlertKind.PUMP_ERROR })
            .containsExactly(1, ComboAlertKind.EMPTY_RESERVOIR, 2, ComboAlertKind.BATTERY_EMPTY, 4, ComboAlertKind.OCCLUSION)
    }

    @Test
    fun everyWarningIsSoon() {
        val kinds = (0..99).associateWith { ComboAlertKind.of(AlertScreenContent.Warning(it, state)) }

        kinds.forEach { (code, kind) -> assertWithMessage("W$code").that(kind.effect).isEqualTo(DosingEffect.SOON) }
        assertThat(kinds.filterValues { it != ComboAlertKind.PUMP_WARNING })
            .containsExactly(1, ComboAlertKind.LOW_RESERVOIR, 2, ComboAlertKind.LOW_BATTERY)
    }

    /** The user's choice of a kind is stored under its id: an id must never change. */
    @Test
    fun theIdsStayAsTheyAre() {
        assertThat(ComboAlertKind.entries.map { it.id }).containsExactly(
            "combo.empty_reservoir", "combo.battery_empty", "combo.occlusion", "combo.pump_error", "combo.wrong_basal_profile",
            "combo.low_reservoir", "combo.low_battery", "combo.pump_warning", "combo.unknown_temp_basal", "combo.unknown_bolus"
        )
    }
}
