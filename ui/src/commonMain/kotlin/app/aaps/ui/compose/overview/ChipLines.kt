package app.aaps.ui.compose.overview

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.compose.overview.chips.ISF_ARROW_SIZE

/**
 * The temp target ([first]), the temp basal ([second]) and the sensitivity ([third]) beside BG, in two
 * lines that stay two lines: the header must not grow or shrink while it is looked at. Each line is
 * centred and at least as high as a chip, so a missing chip does not change the height either. Where the
 * chips go is [chipLinesArrangement]. [first] may be missing and [third] may draw nothing.
 */
@Composable
internal fun ChipLines(
    gap: Dp,
    second: @Composable () -> Unit,
    third: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    first: (@Composable () -> Unit)? = null
) {
    val lineHeight = AapsSpacing.chipHeight * LocalAapsScale.current
    Layout(contents = listOf(first ?: {}, second, third), modifier = modifier) { (firstParts, secondParts, thirdParts), constraints ->
        val a = firstParts.firstOrNull()
        val b = secondParts.first()
        val c = thirdParts.firstOrNull()
        val space = gap.roundToPx()
        val firstWidth = a?.maxIntrinsicWidth(Constraints.Infinity)
        val secondWidth = b.maxIntrinsicWidth(Constraints.Infinity)
        val thirdWidth = c?.maxIntrinsicWidth(Constraints.Infinity)
        val width =
            if (constraints.hasBoundedWidth) constraints.maxWidth
            else maxOf((firstWidth ?: 0) + space + secondWidth, thirdWidth ?: 0)
        val arrangement = chipLinesArrangement(width, space, firstWidth, secondWidth, thirdWidth)
        val loose = Constraints(maxWidth = width)
        val secondChip = b.measure(loose)
        val firstChip = a?.measure(
            if (arrangement == ChipLinesArrangement.FIRST_SHORTENED) Constraints(maxWidth = (width - space - secondChip.width).coerceAtLeast(0))
            else loose
        )
        val thirdChip = c?.measure(loose)
        val (top, bottom) =
            if (arrangement == ChipLinesArrangement.SECOND_DOWN) listOfNotNull(firstChip) to listOfNotNull(secondChip, thirdChip)
            else listOfNotNull(firstChip, secondChip) to listOfNotNull(thirdChip)
        val least = lineHeight.roundToPx()
        val topHeight = maxOf(least, top.maxOfOrNull { it.height } ?: 0)
        val bottomHeight = maxOf(least, bottom.maxOfOrNull { it.height } ?: 0)
        layout(width, topHeight + space + bottomHeight) {
            // Placed in reading order, which a screen reader follows
            fun placeLine(line: List<Placeable>, y: Int, height: Int) {
                var x = (width - line.sumOf { it.width } - space * (line.size - 1)) / 2
                for (chip in line) {
                    chip.place(x, y + (height - chip.height) / 2)
                    x += chip.width + space
                }
            }
            placeLine(top, 0, topHeight)
            placeLine(bottom, topHeight + space, bottomHeight)
        }
    }
}

/** Where the chips of [ChipLines] go. */
internal enum class ChipLinesArrangement {

    /** The temp target and the temp basal in the first line, the sensitivity in the second: the usual case */
    TOGETHER,

    /** A long temp target alone in the first line, the temp basal beside the sensitivity in the second */
    SECOND_DOWN,

    /** Both in the first line and the temp target shortened with "…", when the second line has no room either */
    FIRST_SHORTENED
}

/**
 * Where the chips of [ChipLines] go in a line of [width], with [space] between them; the widths are what
 * the chips would like, [first] and [third] null when missing. All in pixels.
 */
internal fun chipLinesArrangement(width: Int, space: Int, first: Int?, second: Int, third: Int?): ChipLinesArrangement = when {
    first == null || first + space + second <= width     -> ChipLinesArrangement.TOGETHER
    second + (third?.let { space + it } ?: 0) <= width -> ChipLinesArrangement.SECOND_DOWN
    else                                                -> ChipLinesArrangement.FIRST_SHORTENED
}

/**
 * The width [ChipLines] needs at this font for usual texts: a temp target with its time left ("10.0 (30')")
 * beside a temp basal of three digits ("200%"), and the sensitivity with its percent and the ISF going from
 * one value to another. Only the font decides, never the live chips, so the header does not change while it
 * is looked at; a longer live text moves a chip, see [chipLinesArrangement]. Measured as the chips are built:
 * ChipLinesTest checks that this stays in step with them.
 */
@Composable
internal fun chipLinesWidth(): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium
    val density = LocalDensity.current
    val tempTarget = stringResource(InterfacesStrings.value_with_detail, EXAMPLE_TARGET, stringResource(InterfacesStrings.time_frame_minutes, EXAMPLE_TARGET_MINUTES))
    val tempBasal = stringResource(CoreUiStrings.formatPercent, EXAMPLE_TBR_PERCENT)
    val autosens = stringResource(CoreUiStrings.formatPercent, EXAMPLE_AUTOSENS_PERCENT)
    return remember(measurer, style, density, tempTarget, tempBasal, autosens) {
        with(density) {
            fun text(value: String) = measurer.measure(value, style, softWrap = false, maxLines = 1, density = density).size.width
            val icon = AapsSpacing.chipIconSize.roundToPx()
            val small = AapsSpacing.small.roundToPx()
            val medium = AapsSpacing.medium.roundToPx()
            // As TempTargetChip: padding, icon, gap, text, padding
            val tempTargetChip = medium + icon + medium + text(tempTarget) + medium
            // As TbrChip
            val tempBasalChip = medium + icon + small + text(tempBasal) + medium
            // As SensitivityChip with both its texts
            val sensitivityChip = medium + icon + medium + text(autosens) + medium + text(EXAMPLE_ISF_FROM) + ISF_ARROW_SIZE.roundToPx() + text(EXAMPLE_ISF_TO) + medium
            // One pixel more than measured, as the place is rounded to whole pixels
            (maxOf(tempTargetChip + small + tempBasalChip, sensitivityChip) + 1).toDp()
        }
    }
}

/** Usual chip texts, only measured: a temp target as for sport with half an hour left, a high temp basal, ISF values. */
private const val EXAMPLE_TARGET = "10.0"
private const val EXAMPLE_TARGET_MINUTES = 30
private const val EXAMPLE_TBR_PERCENT = 200.0
private const val EXAMPLE_AUTOSENS_PERCENT = 100.0
private const val EXAMPLE_ISF_FROM = "10.5"
private const val EXAMPLE_ISF_TO = "12.6"
