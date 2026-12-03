package app.aaps.ui.compose.overview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import app.aaps.core.data.model.RM
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.ui.compose.overview.chips.CHIP_PROBLEM_FILL_ALPHA
import app.aaps.ui.compose.overview.chips.ProfileChip
import app.aaps.ui.compose.overview.chips.isNormal
import app.aaps.ui.compose.overview.chips.isProblem
import app.aaps.ui.compose.overview.chips.toColor

/**
 * The top line of the overview header: one pill with the profile, and before it the running mode in
 * words when the mode is not the normal closed loop. The normal mode is only the arrow at BG, see
 * [RunningModeRing]. A suspended or disconnected pump gets its name on a fill in the mode's colour.
 *
 * @param runningModeText the mode's name; an unknown mode shows "?" and is read as this text
 * @param profileMaxLines 2 where the pill has the whole width under BG, so a long name keeps its end
 */
@Composable
internal fun OverviewPill(
    runningMode: RM.Mode?,
    runningModeText: String,
    runningModeEnabled: Boolean,
    onRunningModeClick: () -> Unit,
    profileName: String,
    isProfileModified: Boolean,
    profileProgress: Float,
    profileSceneManaged: Boolean,
    isNoProfile: Boolean,
    onProfileClick: () -> Unit,
    modifier: Modifier = Modifier,
    profileMaxLines: Int = 1
) {
    val showMode = runningMode == null || !runningMode.isNormal()
    // As high as the other chips: the clickable mode part would otherwise ask for Material's 48 dp
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Surface(
            shape = RoundedCornerShape(percent = 50),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = modifier.fillMaxWidth()
        ) {
            BoxWithConstraints {
                val modeMaxWidth = maxWidth * MODE_PART_MAX_SHARE
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AapsSpacing.chipHeight * LocalAapsScale.current)
                        .height(IntrinsicSize.Min)
                ) {
                    if (showMode) {
                        ModePart(
                            mode = runningMode,
                            text = runningModeText,
                            enabled = runningModeEnabled,
                            onClick = onRunningModeClick,
                            modifier = Modifier
                                .widthIn(max = modeMaxWidth)
                                .fillMaxHeight()
                        )
                    }
                    ProfileChip(
                        profileName = profileName,
                        isModified = isProfileModified,
                        progress = profileProgress,
                        onClick = onProfileClick,
                        sceneManaged = profileSceneManaged,
                        isNoProfile = isNoProfile,
                        maxLines = profileMaxLines,
                        inPill = true,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = AapsSpacing.small)
                    )
                }
            }
        }
    }
}

/** The running mode's name, a tap target of its own that opens the running mode. */
@Composable
private fun ModePart(
    mode: RM.Mode?,
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val color = mode?.toColor() ?: MaterialTheme.colorScheme.onSurfaceVariant
    val fill = if (mode?.isProblem() == true) color.copy(alpha = CHIP_PROBLEM_FILL_ALPHA) else MaterialTheme.colorScheme.surfaceContainerHigh
    val haptic = LocalHapticFeedback.current
    Surface(
        onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() },
        enabled = enabled,
        shape = RoundedCornerShape(percent = 50),
        color = fill,
        modifier = modifier
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = AapsSpacing.extraLarge)) {
            Text(
                text = if (mode == null) UNKNOWN_MODE else text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (mode == null) Modifier.semantics { contentDescription = text } else Modifier
            )
        }
    }
}

/** A long mode name leaves the profile at least this share of the pill. */
private const val MODE_PART_MAX_SHARE = 0.6f

/** What an unknown mode shows, as the old chip's question-mark icon did. */
private const val UNKNOWN_MODE = "?"
