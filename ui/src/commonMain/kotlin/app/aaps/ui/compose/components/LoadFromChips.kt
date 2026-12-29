package app.aaps.ui.compose.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.stringResource

/**
 * A caption and a row of chips. Each chip copies a known value into the field above it, as "Load peak from" in the
 * insulin editor and "Load target from" in the scene editor.
 *
 * A chip is an action, not a choice: it shows no selected state. After the copy the field can be changed, and nothing
 * on the screen says that it still follows the preset.
 *
 * @param title the caption
 * @param labels one label per chip
 * @param onClick gets the index of the tapped chip in [labels]
 * @param onInfo when not null, an info icon after the caption calls it
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LoadFromChips(
    title: String,
    labels: List<String>,
    onClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onInfo: (() -> Unit)? = null
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.small),
            modifier = Modifier.padding(vertical = AapsSpacing.small)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (onInfo != null) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = stringResource(CoreUiStrings.carousel_show_card),
                    modifier = Modifier
                        .size(16.dp)
                        .clickable(onClick = onInfo),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
            labels.forEachIndexed { index, label ->
                AssistChip(
                    onClick = { onClick(index) },
                    label = { Text(label) }
                )
            }
        }
    }
}
