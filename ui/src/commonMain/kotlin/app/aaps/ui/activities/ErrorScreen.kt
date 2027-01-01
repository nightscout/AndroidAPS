package app.aaps.ui.activities

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.preference.SyncBadge
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings

/**
 * Modal-style screen rendered over a scrim when an urgent alarm fires. Displays the alarm title/status and its
 * actions, each saying what it does. Two answers, and each closes the screen in one tap (decided 2026-12-17): Dismiss, the
 * alarm goes away, a BG alarm on every paired phone; and Silence, one button per length, quiet on this phone for that
 * long. It was Silence with an "On every phone" to tick, and Mute 5 min. A fault that lasts has no Dismiss, and a BG alarm
 * has "Pause all BG alarms" too (decided 2026-11-26).
 *
 * Only answers to this alarm, nothing that changes a setting (decided 2026-11-27). "Silence this kind on this phone"
 * was here: a lasting change, one tap in a hurry away, and not clear next to the silence buttons. The alert settings
 * have it. "Silence all BG alarms" is "Pause all BG alarms" now, the word of the BG alarms screen: "silence" is for
 * this alarm only.
 *
 * Shared code, because iOS needs the same screen: `ErrorActivity` hosts it on Android, and the Compose host of the
 * iOS app shows it for a pump alert through [AlertScreen]. Nothing in here is platform specific any more; the one
 * thing that was - the app icon, which is a drawable id on Android - comes in as [badge] instead.
 *
 * It owns no audio. Every alarm is a card in the notification list and that list is the only sound owner, so this
 * screen is a view of the ringing card. It used to take an `onStart` callback for the host to begin playback with,
 * which was the second alarm path - see `_docs/PUMP_DESIGN.md`, section 8.
 *
 * @see ErrorScreenPreview
 * @see ErrorScreenShortPreview
 */
@Composable
fun ErrorScreen(
    title: String,
    status: String,
    /** Dismiss: the alarm goes away. Null: no such button, for a fault that lasts. */
    onDismiss: (() -> Unit)? = null,
    /** Dismiss is for every paired phone: its button says so, and has the phone badge. */
    dismissesEverywhere: Boolean = false,
    /** A pump alert's own step, for example "clear the alarm on the patch", shown first. Null: no such button. */
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    /**
     * The step runs: its button cannot be pressed, and a small ring in front of its label shows that work is going
     * on. A pump takes some seconds for a step.
     */
    actionRunning: Boolean = false,
    /**
     * The lengths its silence may have, in minutes: one button each, and one tap silences for that long and closes
     * ([onSilenceFor], decided 2026-11-26: it was a row to pick from, then a button). Empty for an alarm whose own action is
     * already the delay - the "time to eat" timer, where "+5 min" moves the timer instead.
     */
    silenceLengths: List<Int> = emptyList(),
    onSilenceFor: (minutes: Int) -> Unit = {},
    /** "Pause all BG alarms" for [pauseAllMinutes], on a BG alarm the user may silence. Null: no such button. */
    onPauseAll: (() -> Unit)? = null,
    pauseAllMinutes: Int = 0,
    /**
     * Drawn small over the error icon, to say which AAPS this is. Android passes its flavour launcher icon, which is
     * a drawable id and so cannot be a parameter of shared code. Null: no badge, which is what iOS shows.
     */
    badge: (@Composable () -> Unit)? = null
) {
    // Semi-transparent background
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(enabled = false) { }
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f)),
        contentAlignment = Alignment.Center
    ) {
        // Dialog-style card
        Card(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Error icon with app icon badge
                Box(
                    contentAlignment = Alignment.Center
                ) {
                    // Main error icon
                    Icon(
                        imageVector = Icons.Filled.Error,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(48.dp)
                    )
                    // App icon badge in bottom-right corner
                    if (badge != null) Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(24.dp)
                            .background(
                                color = MaterialTheme.colorScheme.surface,
                                shape = CircleShape
                            )
                            .padding(2.dp)
                    ) {
                        badge()
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Title
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Status message
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(24.dp))

                // A pump alert's own step: the button that acts on the alarm, not only on the sound
                if (actionLabel != null) {
                    Button(
                        onClick = onAction,
                        enabled = !actionRunning,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (actionRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(AapsSpacing.smallIconSize),
                                strokeWidth = AapsSpacing.extraSmall,
                                color = LocalContentColor.current
                            )
                            Spacer(modifier = Modifier.width(AapsSpacing.medium))
                        }
                        Text(actionLabel)
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                }

                if (onDismiss != null) Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(dismissLabel(dismissesEverywhere), textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false))
                    // The text says it already
                    EveryPhoneBadge(dismissesEverywhere, description = null)
                }

                if (silenceLengths.isNotEmpty()) {
                    // Below Dismiss the buttons are quieter: there the first answer is the filled one
                    val prominent = onDismiss == null
                    if (onDismiss != null) Spacer(modifier = Modifier.height(12.dp))
                    if (silenceLengths.size == 1) {
                        val minutes = silenceLengths.first()
                        SilenceButton(
                            text = stringResource(CoreUiStrings.alarm_silence_for, durationText(minutes)),
                            prominent = prominent,
                            onClick = { onSilenceFor(minutes) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            text = stringResource(CoreUiStrings.alarm_silence_for_label),
                            style = MaterialTheme.typography.labelLarge,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(AapsSpacing.medium))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            silenceLengths.forEach { minutes ->
                                SilenceButton(durationText(minutes), prominent, onClick = { onSilenceFor(minutes) }, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                // Leave me alone for a while: all the BG alarms, never urgent low
                if (onPauseAll != null) {
                    Spacer(modifier = Modifier.height(AapsSpacing.medium))
                    OutlinedButton(onClick = onPauseAll, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(UiStrings.alarm_pause_all_bg, durationText(pauseAllMinutes)), textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

/**
 * One tap: silenced for that long, and the screen closes. At night that is all there is to do.
 *
 * Three of them share a row: with the usual 24 dp at each side "15 min" did not fit on a phone 360 dp wide, and the button
 * said "15" (2026-12-17). Where it does not fit with less, as with a large font, it goes on in a second line, never cut.
 */
@Composable
private fun SilenceButton(text: String, prominent: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val padding = PaddingValues(AapsSpacing.medium)
    if (prominent) Button(onClick = onClick, contentPadding = padding, modifier = modifier) { Text(text, textAlign = TextAlign.Center) }
    else FilledTonalButton(onClick = onClick, contentPadding = padding, modifier = modifier) { Text(text, textAlign = TextAlign.Center) }
}

/**
 * The phone badge after the label of a button that acts on every paired phone, as the settings have it after the name of one
 * that is shared (the user's idea, 2026-12-17). Dismiss is for every phone only on a BG alarm, so the button says which it is.
 */
@Composable
internal fun EveryPhoneBadge(visible: Boolean, description: TextRef? = UiStrings.alarm_button_every_phone) =
    SyncBadge(visible, Modifier.padding(start = AapsSpacing.medium), description = description, tint = LocalContentColor.current)

/**
 * The text of Dismiss on the alarm screen. In words where it is for every phone (2026-12-31): at night the badge alone did not
 * tell it from the silence buttons below, which are for this phone.
 */
@Composable
internal fun dismissLabel(everyPhone: Boolean): String =
    stringResource(if (everyPhone) UiStrings.alarm_dismiss_every_phone else CoreUiStrings.dismiss)

/** A length of a silence or a pause as the user reads it: "15 min", or "2 h" from a full hour on. */
@Composable
internal fun durationText(minutes: Int): String =
    if (minutes >= 60 && minutes % 60 == 0) stringResource(CoreUiStrings.format_hours_only, minutes / 60)
    else stringResource(CoreUiStrings.format_mins, minutes)
