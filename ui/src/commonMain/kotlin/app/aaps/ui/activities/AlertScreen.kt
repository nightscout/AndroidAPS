package app.aaps.ui.activities

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlin.time.Clock

/** How long the host may take to show the next alarm on this screen. */
private const val NEXT_ALARM_MS = 2_000L

/**
 * The alarm screen of one pump alert, for every pump driver and every platform.
 *
 * It is [ErrorScreen] with the pump alert wiring in front of it, and it is shared because both platforms need the
 * same screen: `ErrorActivity` hosts it on Android, the Compose host of the iOS app shows it there. The buttons are
 * the same on both, so a driver's alert looks and behaves the same wherever it is raised. See `_docs/PUMP_DESIGN.md`,
 * section 2.
 *
 * ## What it reads and what it does not
 *
 * The title, the text and the action label come from the live alert in [Alerts.active], not from arguments, so an
 * alert the driver raises again with a new text - the same `key`, the same occurrence - shows the new text while the
 * screen is open. When the alert leaves `active`, because the pump dropped it or its action cleared it, there is
 * nothing left to show and [onClose] is called. So it is when the alert was answered somewhere else - on its
 * notification, on the watch or on another phone ([Alerts.alarmScreen]).
 *
 * This screen plays no sound. The notification list owns it, for an alert of a pump and for one of the app's own
 * alike: a second owner would mean two alarms for one condition, and a silence that stops only one of them.
 *
 * @param onClose the host closes itself - `finish()` on Android, dropping the overlay on iOS. Called when the user
 *   answers here and when the alert ends or is answered without this screen.
 */
@Composable
fun AlertScreen(
    alerts: Alerts,
    source: String,
    key: String,
    uel: UserEntryLogger,
    onClose: () -> Unit,
    badge: (@Composable () -> Unit)? = null
) {
    val active by alerts.active.collectAsState()
    val alert = active.firstOrNull { it.source == source && it.key == key }
    val acting by alerts.acting.collectAsState()

    LaunchedEffect(source, key) {
        combine(alerts.active, alerts.alarmScreen) { list, screen -> screen.takeIf { list.any { it.source == source && it.key == key } } }
            .collectLatest { screen ->
                if (screen == source to key) return@collectLatest
                // Another alarm has the screen. The host shows that one in a moment, which ends this effect. It does not when
                // it could not open it, as in the background: this screen must not stay up for an alarm that was answered
                if (screen != null) delay(NEXT_ALARM_MS)
                onClose()
            }
    }

    // The alert ended; the effect above is closing the host. Drawing a card with no content would only flash.
    if (alert == null) return

    val lasts = alert.lifetime == AlertLifetime.CONDITION
    val text = alert.text?.let { stringResource(it) }
    // Opened again from its card while it is silenced: the screen says until when, as the card does
    val silenced = alerts.silenceNote(source, key)
    val dismissesEverywhere = remember(alert) { alerts.dismissesEverywhere(source) }
    val silenceLengths = when {
        lasts         -> Alerts.silenceLengths(alert.kind)
        alert.canMute -> listOf(UiInteraction.MUTE_MINUTES)
        // Its own action is already the delay, as of the "time to eat" timer
        else          -> emptyList()
    }
    // The user entry has the alarm and the text of the button, so it tells which answer it was
    val dismissNote = answerNote(alert, dismissLabel(dismissesEverywhere))
    val silenceNotes = silenceLengths.associateWith { answerNote(alert, stringResource(CoreUiStrings.alarm_silence_for, durationText(it))) }
    val pauseNote = answerNote(alert, stringResource(UiStrings.alarm_pause_all_bg, durationText(Alerts.PAUSE_ALL_MINUTES)))

    ErrorScreen(
        title = stringResource(alert.title),
        status = when {
            silenced == null -> text ?: ""
            text == null     -> silenced
            else             -> stringResource(CoreUiStrings.alarm_card_silenced, text, silenced)
        },
        // A fault that lasts has none: it is silenced, or its cause is dealt with
        onDismiss = if (alert.canDismiss) {
            {
                uel.log(Action.ERROR_DIALOG_OK, Sources.Unknown, dismissNote)
                alerts.dismiss(source, key)
                onClose()
            }
        } else null,
        dismissesEverywhere = dismissesEverywhere,
        actionLabel = alert.action?.let { stringResource(it.label) },
        // The screen stays until the alert ends, so a failure of the action shows here.
        onAction = { alerts.act(source, key) },
        // A pump takes some seconds: the button is off until the action has ended
        actionRunning = (source to key) in acting,
        // One tap: silenced on this phone for that long, and closed (decided 2026-11-26)
        silenceLengths = silenceLengths,
        onSilenceFor = { minutes ->
            uel.log(if (lasts) Action.ERROR_DIALOG_MUTE else Action.ERROR_DIALOG_MUTE_5MIN, Sources.Unknown, silenceNotes[minutes])
            alerts.silence(source, key, minutes)
            onClose()
        },
        // All the BG alarms for a while, from the one that rings: a pause of this phone, never urgent low
        onPauseAll = if (lasts && alert.kind is BgAlert && !alert.kind.isProtected) {
            {
                uel.log(Action.ERROR_DIALOG_MUTE, Sources.Unknown, pauseNote)
                alerts.pause(BgAlert.PAUSABLE, Clock.System.now().toEpochMilliseconds() + Alerts.PAUSE_ALL_MINUTES * 60_000L)
                onClose()
            }
        } else null,
        pauseAllMinutes = Alerts.PAUSE_ALL_MINUTES,
        badge = badge
    )
}

/** The note of the user entry for an answer to [alert]: "Rising fast: Silence for 1 h". */
@Composable
private fun answerNote(alert: Alert, button: String): String = stringResource(InterfacesStrings.confirmation_line, stringResource(alert.title), button)
