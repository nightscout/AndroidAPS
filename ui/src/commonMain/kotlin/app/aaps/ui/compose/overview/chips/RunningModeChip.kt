package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aaps.core.data.model.RM
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.icons.IcLoopClosed
import app.aaps.core.ui.compose.icons.IcLoopDisabled
import app.aaps.core.ui.compose.icons.IcLoopDisconnected
import app.aaps.core.ui.compose.icons.IcLoopLgs
import app.aaps.core.ui.compose.icons.IcLoopOpen
import app.aaps.core.ui.compose.icons.IcLoopPaused
import app.aaps.core.ui.compose.icons.IcLoopPausedDst
import app.aaps.core.ui.compose.icons.IcLoopPausedPump
import app.aaps.core.ui.compose.icons.IcLoopSuperbolus
import app.aaps.core.ui.compose.icons.IcQuestion
import app.aaps.core.ui.compose.loopColor
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.overview.graphs.TriangleShape

/**
 * @see RunningModeChipClosedLoopPreview
 * @see RunningModeChipSuspendedPreview
 * @see RunningModeChipClosedLoopSmbPreview
 * @see RunningModeChipOpenLoopSmbPreview
 */
/**
 * [mode] is null when no running mode is known for now - a client that has never synced a permanent
 * record, or a database that has just been reset. That is drawn as a question mark rather than as
 * [RM.Mode.DISABLED_LOOP], which would tell the user the loop is off when nothing of the sort is
 * known.
 */
@Composable
fun RunningModeChip(
    mode: RM.Mode?,
    text: String,
    progress: Float,
    modifier: Modifier = Modifier,
    remaining: String = "",
    sceneManaged: Boolean = false,
    smbEnabled: Boolean = false,
    enabled: Boolean = true,
    /**
     * Shows [text], the mode's name, after the icon, and lets the chip take the width it is given. For
     * the compact overview, where the chip has a whole row: a word reads better than an icon alone at a
     * large font, and the whole row is the tap target.
     */
    showText: Boolean = false,
    onClick: () -> Unit = {}
) {
    val iconColor = mode?.toColor() ?: MaterialTheme.colorScheme.onSurfaceVariant
    // A suspended or disconnected pump is a problem and gets a fill. Another temporary mode (super
    // bolus) only its icon. A mode with an end gets a shade for the time passed, over the fill too, see chipShade
    val isProblem = mode == RM.Mode.DISCONNECTED_PUMP || mode == RM.Mode.SUSPENDED_BY_PUMP ||
        mode == RM.Mode.SUSPENDED_BY_USER || mode == RM.Mode.SUSPENDED_BY_DST
    val containerColor = if (isProblem) iconColor.copy(alpha = CHIP_PROBLEM_FILL_ALPHA) else Color.Transparent

    val haptic = LocalHapticFeedback.current

    // Disable the clickable Surface's 48dp minimum interactive size so this content-width chip
    // isn't padded to 48dp and centered, which would inset it ~6dp from the column's left edge
    // (same guard IobChip uses).
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Surface(
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() },
            enabled = enabled,
            shape = RoundedCornerShape(AapsSpacing.chipCornerRadius),
            color = containerColor,
            modifier = modifier
                // A least height, not a fixed one: with a large font the time left is taller than the chip
                .heightIn(min = AapsSpacing.chipHeight * LocalAapsScale.current)
        ) {
            Box(
                modifier = Modifier
                    .then(if (showText) Modifier.fillMaxWidth() else Modifier.width(IntrinsicSize.Max))
                    .chipShade(progress),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(start = AapsSpacing.medium, end = AapsSpacing.small, top = AapsSpacing.small, bottom = AapsSpacing.small)
                ) {
                    Box(modifier = Modifier.size(AapsSpacing.chipIconSize)) {
                        Icon(
                            imageVector = mode?.toIcon() ?: IcQuestion,
                            // With the name shown, the icon would only say it a second time
                            contentDescription = if (showText) null else text,
                            tint = iconColor,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (smbEnabled) {
                            // Only a small drawn triangle; named so the chip reads "Closed Loop, SMB".
                            val smbLabel = stringResource(CoreUiStrings.smb_shortname)
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .offset(x = 4.dp, y = 4.dp)
                                    .size(13.dp)
                                    .background(AapsTheme.elementColors.insulin, TriangleShape)
                                    .semantics { contentDescription = smbLabel }
                            )
                        }
                    }
                    if (showText) {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .padding(start = AapsSpacing.medium)
                        )
                    }
                    if (remaining.isNotEmpty()) {
                        Text(
                            text = remaining,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = AapsSpacing.small)
                        )
                    }
                    if (sceneManaged) {
                        SceneBadge(modifier = Modifier.padding(start = AapsSpacing.small))
                    }
                }
            }
        }
    }
}

/**
 * Extension to get theme color for RM.Mode.
 * Thin composable wrapper around the shared [loopColor] mapping.
 */
@Composable
internal fun RM.Mode.toColor(): Color = loopColor(AapsTheme.generalColors)

/**
 * Extension to get Compose icon for RM.Mode
 */
internal fun RM.Mode.toIcon(): ImageVector = when (this) {
    RM.Mode.CLOSED_LOOP       -> IcLoopClosed
    RM.Mode.CLOSED_LOOP_LGS   -> IcLoopLgs
    RM.Mode.OPEN_LOOP         -> IcLoopOpen
    RM.Mode.DISABLED_LOOP     -> IcLoopDisabled
    RM.Mode.SUPER_BOLUS       -> IcLoopSuperbolus
    RM.Mode.DISCONNECTED_PUMP -> IcLoopDisconnected
    RM.Mode.SUSPENDED_BY_PUMP -> IcLoopPausedPump
    RM.Mode.SUSPENDED_BY_DST  -> IcLoopPausedDst
    RM.Mode.SUSPENDED_BY_USER -> IcLoopPaused

    RM.Mode.RESUME            -> IcLoopClosed
}
