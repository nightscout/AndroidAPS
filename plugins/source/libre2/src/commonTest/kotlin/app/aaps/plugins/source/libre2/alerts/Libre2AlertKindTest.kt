package app.aaps.plugins.source.libre2.alerts

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSeverity
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Libre2AlertKindTest {

    /** The ids are stored with the user's choice: a renamed id would quietly drop what the user chose for it. */
    @Test
    fun theIdsStayAsTheyAre() {
        assertEquals(listOf(
            "libre2.libre2_alert_sensor_error",
            "libre2.libre2_alert_pairing_lost",
            "libre2.libre2_alert_sensor_ending",
            "libre2.libre2_alert_sensor_overtime",
            "libre2.libre2_alert_sensor_ended"
        ), Libre2AlertKind.all.map { it.id })
    }

    /** Each Libre 2 alert is about missing readings, so each affects dosing and always rings (decided 2026-11-24). */
    @Test
    fun everyKindIsProtected() {
        Libre2AlertKind.all.forEach { assertTrue(it.isProtected, it.id) }
    }

    /** In the settings a kind follows the CGM's group of what it does to dosing (decided 2026-11-26). */
    @Test
    fun eachKindIsInTheCgmGroupOfItsEffect() {
        Libre2AlertKind.all.forEach { kind ->
            assertEquals(AlertGroup.of(AlertOrigin.CGM, listOf(kind.effect)), kind.group)
            assertEquals(kind.isProtected, kind.group.isProtected)
            assertContains(kind.levels, kind.severity)
        }
    }

    /** No reading rings until the user acts. A sensor that ends in an hour, or that sends past its wear time, is a warning: readings still come. */
    @Test
    fun noReadingIsCriticalAndAnEndingSensorAWarning() {
        assertEquals(AlertSeverity.CRITICAL, Libre2AlertKind.SENSOR_ERROR.severity)
        assertEquals(AlertSeverity.CRITICAL, Libre2AlertKind.PAIRING_LOST.severity)
        assertEquals(AlertSeverity.CRITICAL, Libre2AlertKind.SENSOR_ENDED.severity)
        assertEquals(AlertSeverity.WARNING, Libre2AlertKind.SENSOR_ENDING.severity)
        assertEquals(AlertSeverity.WARNING, Libre2AlertKind.SENSOR_OVERTIME.severity)
    }

    @Test
    fun everyKindIsTheSensors() {
        Libre2AlertKind.all.forEach {
            assertEquals(Libre2AlertKind.SOURCE, it.source)
            assertEquals(AlertOrigin.CGM, it.origin)
        }
    }
}
