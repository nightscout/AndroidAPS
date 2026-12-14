package app.aaps.plugins.dexcomg7.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.statusLevelToColor
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Strings

/**
 * A block of related information, with its own surface.
 *
 * The original screens were a flat run of `Text` lines, so "which sensor does this line describe?"
 * had no visual answer once there were two sensors on screen. A card gives each subject a boundary.
 *
 * @param accent true for the card that describes the sensor currently feeding the loop, so it can
 *   be told apart from the pre-soak sensor without reading either heading.
 */
@Composable
fun CgmCard(
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    tone: CgmCardTone = CgmCardTone.Neutral,
    content: @Composable ColumnScope.() -> Unit,
) {
    val container = when {
        tone == CgmCardTone.Warning -> MaterialTheme.colorScheme.errorContainer
        accent                          -> MaterialTheme.colorScheme.secondaryContainer
        else                            -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    ElevatedCard(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = container),
    ) {
        Column(
            modifier = Modifier.padding(AapsSpacing.extraLarge),
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
            content = content,
        )
    }
}

/** Whether a card carries ordinary information or something the user has to act on. */
enum class CgmCardTone { Neutral, Warning }

/**
 * Card heading: an uppercase label on the left, room for a state chip on the right.
 */
@Composable
fun CgmCardHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        trailing()
    }
}

/**
 * Long help text, folded away until asked for.
 *
 * The start screen carried five permanently expanded help blocks — about two screens of scrolling
 * before the first control. They are worth reading once and in the way once the user knows the
 * flow, so they keep their place but start closed. [tone] lets a warning stay recognisable while
 * closed (a warning sign before the title), because an unread warning that looks like ordinary help
 * is not a warning.
 */
@Composable
fun CgmHelpCard(
    title: String,
    modifier: Modifier = Modifier,
    tone: CgmCardTone = CgmCardTone.Neutral,
    expandedByDefault: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by remember { mutableStateOf(expandedByDefault) }
    CgmCard(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A warning is marked with a sign, not with red text: the sign is also read out by a
            // screen reader, and the title stays as easy to read as the others.
            if (tone == CgmCardTone.Warning) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = stringResource(CoreUiStrings.warning),
                    tint = statusLevelToColor(StatusLevel.WARNING),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = stringResource(
                    if (expanded) DexcomG7Strings.cgm_help_collapse else DexcomG7Strings.cgm_help_expand,
                ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
                content = content,
            )
        }
    }
}

