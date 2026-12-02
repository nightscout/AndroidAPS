package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.core.ui.compose.stringResource

/**
 * IOB and COB as two big tiles side by side, for the compact overview (see `isCompactHeader`). The same
 * values and the same tap as [IobCobChipsRow], only bigger: at a large font they are the numbers
 * checked first after BG. A value is never scrolled or cut here; a COB that asks for carbs takes a
 * second line and the tiles grow.
 */
@Composable
internal fun IobCobTiles(
    iobUiState: IobUiState,
    cobUiState: CobUiState,
    onIobChipClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    // Both tiles as high as the higher one
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
    ) {
        ValueTile(
            label = stringResource(CoreUiStrings.iob),
            icon = ElementType.INSULIN.icon(),
            iconColor = ElementType.INSULIN.color(),
            value = iobUiState.text,
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onIobChipClick() },
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        )
        ValueTile(
            label = stringResource(CoreUiStrings.cob),
            icon = ElementType.COB.icon(),
            iconColor = ElementType.COB.color(),
            value = cobUiState.text,
            iconModifier = Modifier.blinkWhileCarbsRequired(cobUiState.carbsReq),
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        )
    }
}

/** A tile: the icon and the name on top, the value big under them. A screen reader reads it as one: "IOB, 1.95 U". */
@Composable
private fun ValueTile(
    label: String,
    icon: ImageVector,
    iconColor: Color,
    value: String,
    modifier: Modifier,
    iconModifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier.padding(AapsSpacing.medium),
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.small)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    // Decorative: the name beside it says the same
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier
                        .size(AapsSpacing.chipIconSize)
                        .then(iconModifier)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = AapsSpacing.medium)
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
    val shape = MaterialTheme.shapes.medium
    val color = MaterialTheme.colorScheme.surfaceContainer
    if (onClick != null) Surface(onClick = onClick, shape = shape, color = color, modifier = modifier, content = content)
    // Without a click it does not merge on its own
    else Surface(shape = shape, color = color, modifier = modifier.semantics(mergeDescendants = true) {}, content = content)
}
