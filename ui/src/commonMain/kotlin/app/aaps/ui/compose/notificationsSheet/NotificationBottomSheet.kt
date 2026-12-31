package app.aaps.ui.compose.notificationsSheet

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.NotificationsPaused
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.NotificationCategory
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsListItem
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalDateUtil
import app.aaps.core.ui.compose.icons.IcCgmInsert
import app.aaps.core.ui.compose.icons.IcLoopClosed
import app.aaps.core.ui.compose.icons.IcPluginAutomation
import app.aaps.core.ui.compose.icons.IcPluginMaintenance
import app.aaps.core.ui.compose.icons.IcPluginNsClient
import app.aaps.core.ui.compose.icons.IcPluginVirtualPump
import app.aaps.core.ui.compose.icons.IcProfile
import app.aaps.core.ui.compose.rememberFullSheetState
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.ui.compose.stringResourceOrNull
import app.aaps.ui.UiStrings
import app.aaps.ui.activities.EveryPhoneBadge

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationBottomSheet(
    notifications: List<AapsNotification>,
    onDismissSheet: () -> Unit,
    onDismissNotification: (AapsNotification) -> Unit,
    onNotificationActionClick: (AapsNotification) -> Unit,
    /** How many kinds of alert are silent or off on this phone, so a choice is not forgotten (`_docs/ALARMS.md`). */
    silentAlertKinds: Int = 0,
    /**
     * Until when (epoch ms) the BG alarms are paused on this phone, or null. Its own line: counted with the silent ones,
     * a pause of 7 kinds read as 7 changed settings (2026-11-27).
     */
    bgAlarmsPausedUntil: Long? = null,
    /** Ends that pause now: the Resume on its line, so undoing a pause is one tap. Null: no button. */
    onResumeBgAlarms: (() -> Unit)? = null,
    /** Opens the list of alert kinds. Null where the platform has no alerts: then the lines are not shown. */
    onOpenAlertKinds: (() -> Unit)? = null
) {
    val dateUtil = LocalDateUtil.current
    val sheetState = rememberFullSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismissSheet,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        LazyColumn {
            item {
                Text(
                    text = stringResource(CoreUiStrings.notification),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                )
            }

            if (silentAlertKinds > 0 && onOpenAlertKinds != null) {
                item(key = "alert_kinds") {
                    ListItem(
                        headlineContent = { Text(stringResource(UiStrings.alert_kinds_silent_or_off, silentAlertKinds)) },
                        leadingContent = { Icon(Icons.Filled.NotificationsOff, contentDescription = null) },
                        modifier = Modifier.clickable {
                            onDismissSheet()
                            onOpenAlertKinds()
                        }
                    )
                }
            }

            if (bgAlarmsPausedUntil != null && onOpenAlertKinds != null) {
                item(key = "bg_alarms_paused") {
                    ListItem(
                        // Two lines, so the time is never split next to Resume ("…until 10:04" / "PM" on a phone, 2026-11-27)
                        overlineContent = { Text(stringResource(InterfacesStrings.alert_kinds_group_bg)) },
                        headlineContent = { Text(stringResource(UiStrings.bg_alarm_paused_until, dateUtil.timeString(bgAlarmsPausedUntil))) },
                        leadingContent = { Icon(Icons.Filled.NotificationsPaused, contentDescription = null) },
                        trailingContent = onResumeBgAlarms?.let { resume ->
                            { TextButton(onClick = resume) { Text(stringResource(UiStrings.bg_alarm_resume)) } }
                        },
                        modifier = Modifier.clickable {
                            onDismissSheet()
                            onOpenAlertKinds()
                        }
                    )
                }
            }

            items(
                items = notifications,
                key = { "${it.id.name}_${it.instanceKey}" }
            ) { notification ->
                Box(modifier = Modifier.animateItem()) {
                    NotificationItem(
                        notification = notification,
                        // An alert is answered, and a BG alarm goes on every phone then; any other card is only removed
                        onDismiss = notification.alertCard?.onDismiss ?: { onDismissNotification(notification) },
                        onActionClick = {
                            onNotificationActionClick(notification)
                            onDismissNotification(notification)
                        },
                        // The alarm screen is in its place, not on top of it
                        onOpen = notification.alertCard?.onOpen?.let { open ->
                            {
                                onDismissSheet()
                                open()
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun NotificationItem(
    notification: AapsNotification,
    onDismiss: () -> Unit,
    onActionClick: () -> Unit,
    /** A tap on the card, or null: it is not for tapping. */
    onOpen: (() -> Unit)?
) {
    val dateUtil = LocalDateUtil.current
    val levelColor = notification.level.toColor()
    val categoryIcon = notification.id.category.toIcon()

    // How urgent a notification is was carried only by the tint of the leading icon, whose
    // description was null - so an alarm-tier message and a routine one were announced identically,
    // on a sheet that opens by itself whenever something important arrives. Colour does not even
    // separate the top two: URGENT and IMPORTANT share notificationUrgent.
    val levelState = stringResourceOrNull(notification.level.toDescription())

    Column {
        AapsListItem(
            leadingContent = {
                Icon(
                    imageVector = categoryIcon,
                    contentDescription = null,
                    tint = levelColor
                )
            },
            headlineContent = {
                Text(text = notification.text)
            },
            supportingContent = {
                Text(text = dateUtil.timeString(notification.date))
            },
            modifier = Modifier
                .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
                .then(if (levelState != null) Modifier.semantics { stateDescription = levelState } else Modifier)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 48.dp, end = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (notification.actions.isNotEmpty()) {
                notification.actions.forEach { action ->
                    ActionButton(text = action.buttonText, enabled = action.enabled) {
                        action.action()
                        onActionClick()
                    }
                }
            } else {
                val everywhere = remember(notification) { notification.alertCard?.dismissesEverywhere?.invoke() ?: false }
                ActionButton(text = CoreUiStrings.dismiss, everyPhone = everywhere, onClick = onDismiss)
            }
        }
    }
}

/**
 * One button of a notification. Up to three share the row, so each gets a third of it: the default 24 dp
 * at each side left a long label ("Odložit o 15 min") about 50 dp and broke it into three lines. A label
 * that still wraps has its lines centred, as a one-line label is.
 *
 * Not [enabled] is a button whose step is running (`NotificationAction.enabled`): it cannot be pressed, and a small
 * ring in front of its label shows that work is going on. A pump takes some seconds for a step, and with no sign of
 * it the button was pressed a second time.
 *
 * [everyPhone]: it acts on every paired phone, so it has the phone badge.
 */
@Composable
private fun RowScope.ActionButton(text: TextRef, enabled: Boolean = true, everyPhone: Boolean = false, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = AapsSpacing.medium, vertical = AapsSpacing.medium),
        modifier = Modifier.weight(1f)
    ) {
        if (!enabled) {
            CircularProgressIndicator(
                modifier = Modifier.size(AapsSpacing.smallIconSize),
                strokeWidth = AapsSpacing.extraSmall,
                color = LocalContentColor.current
            )
            Spacer(Modifier.width(AapsSpacing.medium))
        }
        Text(text = stringResource(text), textAlign = TextAlign.Center)
        EveryPhoneBadge(everyPhone)
    }
}

/**
 * How urgent a notification is, in words, for a screen reader. Kept beside [toColor] because the
 * colour was the only place this lived.
 *
 * Only the two tiers that ask for attention get a word. Saying "normal" on every routine entry would
 * make the ordinary case the noisiest thing in the list, which is the opposite of the point - the
 * same reason [app.aaps.core.ui.compose.statusLevelToDescription] stays quiet for NORMAL.
 */
fun NotificationLevel.toDescription(): TextRef? = when (this) {
    NotificationLevel.URGENT       -> CoreUiStrings.critical
    NotificationLevel.IMPORTANT    -> CoreUiStrings.warning
    NotificationLevel.NORMAL,
    NotificationLevel.LOW,
    NotificationLevel.INFO,
    NotificationLevel.ANNOUNCEMENT -> null
}

@Composable
fun NotificationLevel.toColor(): Color = when (this) {
    NotificationLevel.URGENT       -> AapsTheme.generalColors.notificationUrgent
    NotificationLevel.IMPORTANT    -> AapsTheme.generalColors.notificationUrgent
    NotificationLevel.NORMAL       -> AapsTheme.generalColors.notificationNormal
    NotificationLevel.LOW          -> AapsTheme.generalColors.notificationLow
    NotificationLevel.INFO         -> AapsTheme.generalColors.notificationInfo
    NotificationLevel.ANNOUNCEMENT -> AapsTheme.generalColors.notificationAnnouncement
}

fun NotificationCategory.toIcon(): ImageVector = when (this) {
    NotificationCategory.PUMP       -> IcPluginVirtualPump
    NotificationCategory.PROFILE    -> IcProfile
    NotificationCategory.CGM        -> IcCgmInsert
    NotificationCategory.LOOP       -> IcLoopClosed
    NotificationCategory.SYNC       -> IcPluginNsClient
    NotificationCategory.SYSTEM     -> IcPluginMaintenance
    NotificationCategory.AUTOMATION -> IcPluginAutomation
    NotificationCategory.GENERAL    -> Icons.Default.Notifications
}
