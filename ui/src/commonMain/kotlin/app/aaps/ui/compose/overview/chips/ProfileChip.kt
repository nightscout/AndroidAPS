package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.core.ui.compose.navigation.label
import app.aaps.core.ui.compose.stringResourceOrNull

/**
 * @see ProfileChipPreview
 * @see ProfileChipModifiedPreview
 */
@Composable
fun ProfileChip(
    profileName: String,
    isModified: Boolean,
    progress: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sceneManaged: Boolean = false,
    isNoProfile: Boolean = false,
    enabled: Boolean = true,
    /** 2 where the chip has a whole row, so a long name keeps its end, often the percentage. */
    maxLines: Int = 1,
    /**
     * In the overview's pill, where the chip has the whole width: the icon and the name in the middle, and
     * a changed profile shows its name in the in-progress colour too, not only its icon.
     */
    inPill: Boolean = false
) {
    // No profile is a problem and keeps its fill. A changed profile (a percentage, a time shift, a
    // temporary profile) is a choice: the icon in the in-progress colour, the name in the normal text
    // colour (in the pill in the in-progress colour too), and a shade for the time passed when it has an
    // end, see chipShade
    val containerColor = if (isNoProfile) MaterialTheme.colorScheme.errorContainer else Color.Transparent
    val accentColor = when {
        isNoProfile -> MaterialTheme.colorScheme.onErrorContainer
        isModified  -> AapsTheme.generalColors.inProgress
        else        -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val contentColor = when {
        isNoProfile -> MaterialTheme.colorScheme.onErrorContainer
        inPill      -> accentColor
        else        -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val haptic = LocalHapticFeedback.current

    // No 48 dp minimum for the clickable Surface: with a least height instead of a fixed one it would
    // make the chip, and the rows beside BG, taller (same guard as the other chips)
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Surface(
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() },
            enabled = enabled,
            shape = RoundedCornerShape(AapsSpacing.chipCornerRadius),
            color = containerColor,
            modifier = modifier
                .fillMaxWidth()
                // A least height, not a fixed one: with a large font one line is taller than the chip
                .heightIn(min = AapsSpacing.chipHeight * LocalAapsScale.current)
        ) {
            Box(modifier = Modifier.fillMaxWidth().chipShade(progress), contentAlignment = Alignment.CenterStart) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (inPill) Arrangement.Center else Arrangement.Start,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AapsSpacing.medium, vertical = AapsSpacing.small)
                ) {
                    Icon(
                        imageVector = ElementType.PROFILE_MANAGEMENT.icon(),
                        contentDescription = stringResourceOrNull(ElementType.PROFILE_MANAGEMENT.label()),
                        tint = accentColor,
                        modifier = Modifier.size(AapsSpacing.chipIconSize)
                    )
                    // One line beside BG, where a second line made the header taller. The weight keeps the
                    // scene badge on the chip when the name is long.
                    Text(
                        text = profileName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentColor,
                        maxLines = maxLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .padding(start = AapsSpacing.medium)
                    )
                    if (sceneManaged) {
                        SceneBadge(modifier = Modifier.padding(start = AapsSpacing.small))
                    }
                }
            }
        }
    }
}
