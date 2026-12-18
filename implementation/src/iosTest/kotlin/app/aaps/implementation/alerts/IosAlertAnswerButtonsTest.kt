package app.aaps.implementation.alerts

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertAnswers
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.keys.interfaces.TextRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The buttons of a warning's notification and the identifiers they are matched on (`_docs/ALARMS.md`, step 6).
 *
 * `IosAlertPlatform` posts through a notification centre a test binary does not have, but what decides *what a tapped
 * button means* is plain string work - and getting it wrong is silent: the user taps "Silence for 15 min" and nothing
 * happens.
 */
class IosAlertAnswerButtonsTest {

    @Test
    fun eachButtonMapsBackToItsMinutes() {
        for (minutes in IosAlertPlatform.CATEGORIES.values.flatMap { it.silenceMinutes })
            assertEquals(minutes, IosAlertPlatform.silenceMinutesOf("${IosAlertPlatform.SILENCE_PREFIX}$minutes"))
    }

    private fun warning(kind: AlertKind, lifetime: AlertLifetime = AlertLifetime.CONDITION, canMute: Boolean = true) =
        Alert(kind = kind, key = "test", severity = AlertSeverity.WARNING, title = TextRef.Literal("Test"), raisedAt = 1L, lifetime = lifetime, canMute = canMute)

    /** iOS shows the buttons of a registered category only: a warning whose answers are in none would have no button. */
    @Test
    fun everyWarningHasACategoryWithItsAnswers() {
        val warnings = listOf(
            warning(BgAlert.HIGH),
            warning(CoreAlert.COMMAND_FAILED),
            warning(CoreAlert.AUTOMATION_ALARM, AlertLifetime.EVENT),
            warning(CoreAlert.AUTOMATION_ALARM, AlertLifetime.EVENT, canMute = false)
        )
        for (alert in warnings) assertEquals(alert.answers, IosAlertPlatform.CATEGORIES[IosAlertPlatform.categoryOf(alert)])
        assertEquals(AlertAnswers(dismiss = true, silenceMinutes = listOf(15, 30)), warnings.first().answers)
    }

    /** A tap that is not one of ours is declined, so another handler can take it. */
    @Test
    fun anUnrelatedActionMatchesNothing() {
        assertNull(IosAlertPlatform.silenceMinutesOf("aaps-ignore-15"))
        assertNull(IosAlertPlatform.silenceMinutesOf("${IosAlertPlatform.SILENCE_PREFIX}7"))
    }

    /** The chime and the ring after a silence both name their alert, also a key with a dot. */
    @Test
    fun theNotificationNamesItsAlert() {
        assertEquals(AlertId("aaps", "carbs_required"), IosAlertPlatform.alertOf(IosAlertPlatform.chimeIdOf("aaps", "carbs_required")))
        assertEquals(AlertId("eversense", "alarm.VERY_LOW_BATTERY"), IosAlertPlatform.alertOf(IosAlertPlatform.snoozeIdOf("eversense", "alarm.VERY_LOW_BATTERY")))
    }

    @Test
    fun anotherNotificationNamesNoAlert() {
        assertNull(IosAlertPlatform.alertOf("aaps-loop"))
        assertNull(IosAlertPlatform.alertOf("${IosAlertPlatform.BOOKING_PREFIX}aaps/eat_reminder"))
    }
}
