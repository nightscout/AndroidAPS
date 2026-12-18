package app.aaps.core.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/**
 * The most that labels in a fixed place grow with the system font: the labels of the bottom bar and
 * the axis labels of the graphs. At the largest system font (2.0) the bar labels broke inside the
 * word ("Treatm / ents") and the graph axis lost most of its steps. 1.3 is a large font that still
 * fits there.
 */
const val LABEL_MAX_FONT_SCALE = 1.3f

/**
 * Shows [content] with the system font scale limited to [maxFontScale]. Use it only for text that has a
 * fixed place and must stay on one line or keep its scale; any other text should grow with the font. A
 * system font at or below the limit is left exactly as it is.
 */
@Composable
fun LimitFontScale(maxFontScale: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    if (density.fontScale <= maxFontScale) content()
    else CompositionLocalProvider(LocalDensity provides Density(density.density, maxFontScale), content = content)
}
