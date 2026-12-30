package app.aaps.core.ui.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape

/**
 * A row of a list: an icon, a title with an optional text below it, and a control at the end.
 *
 * The rows of AAPS have more space than Material's own [ListItem] gives now: 16 dp between the icon, the text and the
 * control, square corners, and the full touch size for a switch or a button in the row. The new Material row makes
 * those smaller, because it counts the space around them as a part of the touch area.
 *
 * In a row with a title only, the icon and the control are in the middle, also when the title has more lines. With a
 * text below the title, Material decides: a high row has them next to the first line.
 */
@Composable
fun AapsListItem(
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    supportingContent: @Composable (() -> Unit)? = null,
    leadingContent: @Composable (() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null,
    colors: ListItemColors = ListItemDefaults.colors()
) {
    val touchSize = LocalMinimumInteractiveComponentSize.current
    ListItem(
        modifier = modifier,
        leadingContent = leadingContent?.let { content ->
            {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides touchSize) {
                    Box(Modifier.padding(end = AapsSpacing.small)) { content() }
                }
            }
        },
        trailingContent = trailingContent?.let { content ->
            {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides touchSize) {
                    Box(Modifier.padding(start = AapsSpacing.small)) { content() }
                }
            }
        },
        supportingContent = supportingContent,
        verticalAlignment = if (supportingContent == null) Alignment.CenterVertically else ListItemDefaults.verticalAlignment(),
        shapes = ListItemDefaults.shapes(shape = RectangleShape),
        colors = colors,
        contentPadding = PaddingValues(horizontal = AapsSpacing.extraLarge, vertical = AapsSpacing.medium),
        content = headlineContent
    )
}
