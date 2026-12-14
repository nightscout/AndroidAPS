package app.aaps.plugins.dexcomg7.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.aaps.core.ui.compose.AapsSpacing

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
