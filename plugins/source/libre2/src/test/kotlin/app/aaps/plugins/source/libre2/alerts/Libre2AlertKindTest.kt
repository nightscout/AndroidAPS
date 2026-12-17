package app.aaps.plugins.source.libre2.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test

class Libre2AlertKindTest {

    /** The ids are stored with the user's choice: a renamed id would quietly drop what the user chose for it. */
    @Test
    fun theIdsStayAsTheyAre() {
        assertThat(Libre2AlertKind.all.map { it.id }).containsExactly(
            "libre2.libre2_alert_sensor_error",
            "libre2.libre2_alert_pairing_lost",
            "libre2.libre2_alert_sensor_ending",
            "libre2.libre2_alert_sensor_ended",
            "libre2.libre2_alert_decoding_missing"
        ).inOrder()
    }

    /** Each Libre 2 alert is about missing readings, so each affects dosing and always rings (decided 2026-11-24). */
    @Test
    fun everyKindIsProtected() {
        Libre2AlertKind.all.forEach { assertWithMessage(it.id).that(it.isProtected).isTrue() }
    }

    /** In the settings a kind follows the CGM's group of what it does to dosing (decided 2026-11-26). */
    @Test
    fun eachKindIsInTheCgmGroupOfItsEffect() {
        Libre2AlertKind.all.forEach { kind ->
            assertThat(kind.group).isEqualTo(AlertGroup.of(AlertOrigin.CGM, listOf(kind.effect)))
            assertThat(kind.group.isProtected).isEqualTo(kind.isProtected)
            assertThat(kind.levels).contains(kind.severity)
        }
    }

    /** No reading rings until the user acts. A sensor that ends in an hour is a warning: readings still come. */
    @Test
    fun noReadingIsCriticalAndAnEndingSensorAWarning() {
        assertThat(Libre2AlertKind.SENSOR_ERROR.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(Libre2AlertKind.PAIRING_LOST.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(Libre2AlertKind.SENSOR_ENDED.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(Libre2AlertKind.DECODING_MISSING.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(Libre2AlertKind.SENSOR_ENDING.severity).isEqualTo(AlertSeverity.WARNING)
    }

    @Test
    fun everyKindIsTheSensors() {
        Libre2AlertKind.all.forEach {
            assertThat(it.source).isEqualTo(Libre2AlertKind.SOURCE)
            assertThat(it.origin).isEqualTo(AlertOrigin.CGM)
        }
    }
}
