package app.aaps.ui.compose.notificationsSheet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsPaused
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgeDefaults
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings

/**
 * The bell of the overview, with the number of cards in [notifications]. It has the colour of the most urgent card that the
 * user has not silenced. While every card is silenced it is quiet: a neutral colour and the paused bell. A silenced alert
 * keeps its card, so a bell that stayed red looked as if the silence did nothing (a tester, 2026-12-24).
 */
@Composable
fun NotificationFab(
    notifications: List<AapsNotification>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = notifications.isNotEmpty(),
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = modifier
    ) {
        val waiting = notifications.filterNot { it.alertCard?.silenced == true }
        val silenced = notifications.isNotEmpty() && waiting.isEmpty()
        val highestLevel = waiting.minByOrNull { it.level.ordinal }?.level
        val containerColor =
            if (silenced) MaterialTheme.colorScheme.surfaceVariant
            else highestLevel?.toColor() ?: AapsTheme.generalColors.notificationInfo
        val contentColor =
            if (silenced) MaterialTheme.colorScheme.onSurfaceVariant
            else AapsTheme.generalColors.onNotification
        // A screen reader heard only "3, button": the bell had no name and the urgency was only the
        // colour. Now "Notifications: 3, button", plus "critical" / "warning" when one needs attention,
        // or "silenced" when none does because the user silenced them all.
        val spoken = stringResource(UiStrings.a11y_notifications, notifications.size)
        val urgency =
            if (silenced) stringResource(UiStrings.a11y_notifications_silenced)
            else highestLevel?.toDescription()?.let { stringResource(it) }

        FloatingActionButton(
            onClick = onClick,
            containerColor = containerColor,
            contentColor = contentColor,
            modifier = if (urgency != null) Modifier.semantics { stateDescription = urgency } else Modifier,
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = 6.dp,
                pressedElevation = 12.dp,
                focusedElevation = 8.dp,
                hoveredElevation = 8.dp
            )
        ) {
            BadgedBox(
                badge = {
                    // Red by default, which a quiet bell must not be
                    Badge(
                        containerColor = if (silenced) MaterialTheme.colorScheme.surface else BadgeDefaults.containerColor,
                        contentColor = if (silenced) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onError
                    ) {
                        // The count is part of the spoken name below.
                        Text(text = notifications.size.toString(), modifier = Modifier.clearAndSetSemantics { })
                    }
                }
            ) {
                Icon(
                    imageVector = if (silenced) Icons.Default.NotificationsPaused else Icons.Default.Notifications,
                    contentDescription = spoken
                )
            }
        }
    }
}
