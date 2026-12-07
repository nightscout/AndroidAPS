package app.aaps.ui.compose.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aaps.core.data.model.RM
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.overview.chips.CHIP_PROBLEM_FILL_ALPHA
import app.aaps.ui.compose.overview.chips.ProfileChip
import app.aaps.ui.compose.overview.chips.SceneBadge
import app.aaps.ui.compose.overview.chips.isNormal
import app.aaps.ui.compose.overview.chips.isProblem
import app.aaps.ui.compose.overview.chips.toColor
import app.aaps.ui.compose.overview.chips.toIcon

/**
 * The top line of the overview header: one pill with the profile, and before it the running mode as a tap
 * target of its own that opens the running mode.
 * - The normal closed loop: only the loop icon the app has always had, in the mode's colour, with SMB at its
 *   corner (see [SmbState]). Every user knows the icon, and it has the colour of the arrow at BG (see
 *   [RunningModeRing]), so it also says what that arrow is.
 * - Any other mode: its name in words, then its time left and the scene badge when a scene set it. A
 *   suspended or disconnected pump gets its name on a fill in the mode's colour.
 *
 * @param runningModeText the mode's name; an unknown mode shows "?" and is read as this text
 * @param runningModeRemaining the time left of a temporary mode, e.g. "25 min", or empty
 * @param profileMaxLines 2 where the pill has the whole width under BG, so a long name keeps its end
 */
@Composable
internal fun OverviewPill(
    runningMode: RM.Mode?,
    runningModeText: String,
    runningModeRemaining: String,
    runningModeSceneManaged: Boolean,
    smbState: SmbState,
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
                    if (runningMode != null && runningMode.isNormal()) {
                        LoopIconPart(
                            mode = runningMode,
                            text = runningModeText,
                            smbState = smbState,
                            sceneManaged = runningModeSceneManaged,
                            enabled = runningModeEnabled,
                            onClick = onRunningModeClick,
                            modifier = Modifier.fillMaxHeight()
                        )
                    } else {
                        ModePart(
                            mode = runningMode,
                            text = runningModeText,
                            remaining = runningModeRemaining,
                            sceneManaged = runningModeSceneManaged,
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

/**
 * The normal closed loop: the loop icon with SMB at its bottom right corner, and the scene badge when a scene
 * set the mode. No fill: the normal state stays calm. Read as the mode and SMB, e.g. "Closed Loop, SMB".
 */
@Composable
private fun LoopIconPart(
    mode: RM.Mode,
    text: String,
    smbState: SmbState,
    sceneManaged: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val color = mode.toColor()
    val haptic = LocalHapticFeedback.current
    val smbDescription = when (smbState) {
        SmbState.OFF     -> null
        SmbState.ON      -> stringResource(CoreUiStrings.smb_shortname)
        SmbState.BLOCKED -> stringResource(CoreUiStrings.smb_not_allowed_now)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
        modifier = modifier
            // Not clipped to the pill's round end, so the SMB triangle may stand out of the icon's corner
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = null,
                indication = ripple(bounded = false),
                onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() }
            )
            .padding(start = AapsSpacing.large, end = AapsSpacing.medium)
    ) {
        Box {
            Icon(imageVector = mode.toIcon(), contentDescription = text, tint = color, modifier = Modifier.size(AapsSpacing.chipIconSize))
            if (smbDescription != null) {
                // Said in words after the mode: as large as the triangle, as a node with no size is not read
                SmbMark(
                    blocked = smbState == SmbState.BLOCKED,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = AapsSpacing.small, y = AapsSpacing.extraSmall)
                        .semantics { contentDescription = smbDescription }
                )
            }
        }
        if (sceneManaged) SceneBadge()
    }
}

/** The small insulin triangle of SMB: filled when SMB runs, only its outline when it is on but not allowed now. */
@Composable
private fun SmbMark(blocked: Boolean, modifier: Modifier) {
    val color = ElementType.INSULIN.color()
    Canvas(modifier = modifier.size(SMB_MARK_SIZE)) {
        val outline = SMB_MARK_OUTLINE.toPx()
        // Inside its box also with the outline
        val inset = if (blocked) outline / 2 else 0f
        val path = Path().apply {
            moveTo(size.width / 2, inset)
            lineTo(size.width - inset, size.height - inset)
            lineTo(inset, size.height - inset)
            close()
        }
        if (blocked) drawPath(path, color, style = Stroke(width = outline, join = StrokeJoin.Round))
        else drawPath(path, color)
    }
}

/**
 * Any mode but the normal closed loop: its name, then its time left and the scene badge. A tap target of its
 * own that opens the running mode.
 */
@Composable
private fun ModePart(
    mode: RM.Mode?,
    text: String,
    remaining: String,
    sceneManaged: Boolean,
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.small),
            modifier = Modifier.padding(horizontal = AapsSpacing.extraLarge)
        ) {
            Text(
                text = if (mode == null) UNKNOWN_MODE else text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // A long name gives way, the time left stays whole
                modifier = Modifier
                    .weight(1f, fill = false)
                    .then(if (mode == null) Modifier.semantics { contentDescription = text } else Modifier)
            )
            if (remaining.isNotEmpty()) Text(text = remaining, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 1)
            if (sceneManaged) SceneBadge()
        }
    }
}

/** A long mode name leaves the profile at least this share of the pill. */
private const val MODE_PART_MAX_SHARE = 0.6f

/** The SMB triangle at the loop icon's corner, about 40 % of the icon, and its outline when SMB is not allowed now. */
private val SMB_MARK_SIZE = 10.dp
private val SMB_MARK_OUTLINE = 1.5.dp

/** What an unknown mode shows, as the old chip's question-mark icon did. */
private const val UNKNOWN_MODE = "?"
