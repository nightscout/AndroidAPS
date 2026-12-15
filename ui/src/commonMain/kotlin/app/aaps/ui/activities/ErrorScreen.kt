package app.aaps.ui.activities

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings

/**
 * Modal-style screen rendered over a scrim when an urgent alarm fires. Displays the alarm title/status and its
 * actions, each saying what it does. An alert that lasts until its cause is gone has one button per silence length,
 * each silencing and closing in one tap, and a BG alarm "On every phone" and "Pause all BG alarms" (decided
 * 2026-11-26). An alarm that ends when it is answered has Mute 5 min (+5 min for the "time to eat" timer) and Silence,
 * and both close the screen (decided 2026-11-27: Silence and "Silence and close" had come to do the same, as silence
 * ends such an alarm, and Mute 5 min left the screen open over an alarm that comes back with its screen anyway).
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
    /** Silence, of an alarm that ends when it is answered: it is over, and the screen closes. */
    onSilence: () -> Unit,
    /** Mute 5 min: quiet now, it rings again in five minutes, and the screen closes. */
    onMute5Min: () -> Unit,
    /**
     * Whether "Mute 5 min" is offered. False for an alarm whose own action is already the delay - the "time to eat"
     * timer, where "+5 min" moves the timer instead.
     */
    showMute5Min: Boolean = true,
    /** A pump alert's own step, for example "clear the alarm on the patch", shown first. Null: no such button. */
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    /**
     * The step runs: its button cannot be pressed, and a small ring in front of its label shows that work is going
     * on. A pump takes some seconds for a step.
     */
    actionRunning: Boolean = false,
    /**
     * An alert that lasts until its cause is gone: the lengths its silence may have, one button each, and one tap
     * silences for that long and closes ([onSilenceFor], decided 2026-11-26: it was a row to pick from, then a
     * button). Null: the buttons of an alarm that ends when it is answered, Mute 5 min and the two Silence buttons.
     */
    silenceLengths: List<Int>? = null,
    onSilenceFor: (minutes: Int) -> Unit = {},
    /**
     * "On every phone" of a BG alarm (`_docs/ALARMS.md`, step 2f), ticked or not: the silence buttons then silence it
     * on the other phones too. Null: not offered, as for an alarm of this phone only or with no link.
     */
    silenceEverywhere: Boolean? = null,
    onSilenceEverywhere: (Boolean) -> Unit = {},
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

                if (silenceLengths != null) {
                    // One tap: silenced for that long, and the screen closes. At night that is all there is to do.
                    Text(
                        text = stringResource(CoreUiStrings.alarm_silence_for_label),
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(AapsSpacing.medium))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        silenceLengths.forEach { minutes ->
                            Button(onClick = { onSilenceFor(minutes) }, modifier = Modifier.weight(1f)) {
                                Text(durationText(minutes), maxLines = 1)
                            }
                        }
                    }
                    // For the buttons above: the same answer for every phone, here at once, then for the others
                    // The padding is inside the tap area: away from the buttons, and easy to hit
                    if (silenceEverywhere != null) Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium, Alignment.CenterHorizontally),
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(value = silenceEverywhere, role = Role.Checkbox, onValueChange = onSilenceEverywhere)
                            .padding(vertical = AapsSpacing.large)
                    ) {
                        Checkbox(checked = silenceEverywhere, onCheckedChange = null)
                        Text(stringResource(UiStrings.alarm_silence_on_every_phone))
                    }
                    // Leave me alone for a while: all the BG alarms, never urgent low
                    if (onPauseAll != null) {
                        Spacer(modifier = Modifier.height(AapsSpacing.medium))
                        OutlinedButton(onClick = onPauseAll, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(UiStrings.alarm_pause_all_bg, durationText(pauseAllMinutes)), textAlign = TextAlign.Center)
                        }
                    }
                } else {
                    // Mute 5 min: the alarm goes quiet and comes back in five minutes, with this screen
                    if (showMute5Min) {
                        Button(
                            onClick = onMute5Min,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(CoreUiStrings.mute5min))
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    // Silence: the alarm is over
                    Button(
                        onClick = onSilence,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(CoreUiStrings.alarm_silence))
                    }
                }
            }
        }
    }
}

/** A length of a silence or a pause as the user reads it: "15 min", or "2 h" from a full hour on. */
@Composable
internal fun durationText(minutes: Int): String =
    if (minutes >= 60 && minutes % 60 == 0) stringResource(CoreUiStrings.format_hours_only, minutes / 60)
    else stringResource(CoreUiStrings.format_mins, minutes)
