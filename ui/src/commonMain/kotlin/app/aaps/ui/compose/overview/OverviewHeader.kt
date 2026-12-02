package app.aaps.ui.compose.overview

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.stringResource
import kotlinx.coroutines.launch

/**
 * Whether BG and the chips go one under the other ("compact") instead of side by side.
 *
 * Beside BG the chips get the width the circle leaves. When the IOB and COB chips do not fit there with
 * their icons ([iobCobChipsWidth]), the row starts to drop things: the icons go, and the profile name is
 * cut. Then the chips move under BG and get the whole width. Found in a 316 dp window at the normal
 * font, where the side-by-side header showed "Prazdni…" and IOB and COB without icons.
 *
 * Only the width and the font decide, never the live values: the layout must not jump while it is
 * looked at, when IOB grows or a long profile name appears.
 *
 * @param headerWidth the width BG and the chips share
 * @param bgSize the size of the BG circle, which does not grow with the font
 * @param chipsWidth what the IOB and COB chips need side by side, see [iobCobChipsWidth]
 */
internal fun isCompactHeader(headerWidth: Dp, bgSize: Dp, chipsWidth: Dp): Boolean =
    headerWidth - bgSize - HEADER_PADDING < chipsWidth

/** [isCompactHeader] for this window: the BG circle of the theme, and the chips at this font. */
@Composable
internal fun isCompactHeader(headerWidth: Dp): Boolean =
    isCompactHeader(headerWidth, AapsSpacing.bgCircleSize * LocalAapsScale.current, iobCobChipsWidth())

/**
 * The width the IOB and COB chips need side by side with their icons, for wide example values ("9.99 U",
 * "100 g"), at this font. The texts are measured with the chips' own style, so this holds for any font
 * scale, for the slower growth of large text from Android 14, for the phone's font and for the larger
 * tablet text. The rest is what each chip adds around its text, as in `IobChip` and `CobChip`, and the
 * gap between them as in [app.aaps.ui.compose.overview.chips.IobCobChipsRow]. CompactHeaderFitTest
 * checks the two stay in step.
 */
@Composable
internal fun iobCobChipsWidth(): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium
    val iob = stringResource(InterfacesStrings.format_insulin_units, EXAMPLE_IOB)
    val cob = stringResource(InterfacesStrings.format_carbs, EXAMPLE_COB)
    val density = LocalDensity.current
    return remember(measurer, style, iob, cob, density) {
        val texts = measurer.measure(iob, style, density = density).size.width + measurer.measure(cob, style, density = density).size.width
        with(density) { texts.toDp() } + IOB_COB_CHIPS_FIXED_WIDTH
    }
}

/** The paddings around BG and the chips in a header row: both sides and the gap between them. */
internal val HEADER_PADDING = 24.dp

/**
 * What the IOB and COB chips add to their texts: in each, the padding on both sides, the icon and the
 * gap before the text; and the gap between the two chips.
 */
private val IOB_COB_CHIPS_FIXED_WIDTH = (AapsSpacing.medium * 3 + AapsSpacing.chipIconSize) * 2 + AapsSpacing.small

/** Wide but usual values: IOB above 10 U or COB above 100 g lose their icons, as they did before. */
private const val EXAMPLE_IOB = 9.99
private const val EXAMPLE_COB = 100

/**
 * BG and the chips: side by side, or in [compact] one under the other, see [isCompactHeader].
 *
 * @param bg the BG circle
 * @param chips the chips, told whether they are compact, with the modifier for their place
 * @param sideBySideAlignment where BG sits beside the chips: at the top on a phone, in the middle on a tablet
 */
@Composable
internal fun OverviewHeader(
    compact: Boolean,
    bg: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    sideBySideAlignment: Alignment.Vertical = Alignment.Top,
    chips: @Composable (compact: Boolean, modifier: Modifier) -> Unit
) {
    if (compact) {
        Column(
            modifier = modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
        ) {
            bg()
            chips(true, Modifier.fillMaxWidth())
        }
    } else {
        Row(modifier = modifier, verticalAlignment = sideBySideAlignment) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { bg() }
            chips(false, Modifier.weight(1f).padding(start = AapsSpacing.medium))
        }
    }
}

/**
 * Scrolls back to the top when the overview comes into view again: after the app was in the
 * background, or after another screen. Only for a scroll that can take BG out of view, so BG is always
 * the first thing seen. Where only the graphs scroll, their place is kept.
 */
@Composable
internal fun ScrollToTopOnStart(scrollState: ScrollState, enabled: Boolean) {
    val scope = rememberCoroutineScope()
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (enabled) scope.launch { scrollState.scrollTo(0) }
    }
}
