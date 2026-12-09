package app.aaps.ui.compose.overview

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.overview.chips.INSULIN_NOW_SMB_GAP
import app.aaps.ui.compose.overview.chips.INSULIN_NOW_SMB_WEIGHT
import app.aaps.ui.compose.overview.chips.SENSITIVITY_CHIP_PADDING
import app.aaps.ui.compose.overview.chips.sensitivityText

/**
 * What the loop does with insulin ([insulinNow]), the temp target ([tempTarget]) and the sensitivity
 * ([sensitivity]) beside BG, in two lines that stay two lines and keep their order: the header must not grow,
 * shrink or move while it is looked at. Insulin now has the first line alone, as it matters most and can grow
 * ("+0.4 U") without moving anything; the temp target and the sensitivity share the second. Each line is
 * centred and at least as high as a chip, so a missing chip does not change the height either.
 *
 * When the temp target and the sensitivity do not fit side by side, the temp target first drops its time left
 * ([tempTargetShort], its shade still shows the time), then its text ends with "…", see [tempTargetFit]. It never
 * moves. [tempTarget] may be missing.
 */
@Composable
internal fun ChipLines(
    gap: Dp,
    insulinNow: @Composable () -> Unit,
    sensitivity: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    tempTarget: (@Composable () -> Unit)? = null,
    tempTargetShort: (@Composable () -> Unit)? = null
) {
    val lineHeight = AapsSpacing.chipHeight * LocalAapsScale.current
    Layout(
        contents = listOf(insulinNow, tempTarget ?: {}, tempTargetShort ?: {}, sensitivity),
        modifier = modifier
    ) { (nowParts, wholeParts, shortParts, sensitivityParts), constraints ->
        val now = nowParts.first()
        val whole = wholeParts.firstOrNull()
        val short = shortParts.firstOrNull() ?: whole
        val sens = sensitivityParts.firstOrNull()
        val space = gap.roundToPx()
        val nowWidth = now.maxIntrinsicWidth(Constraints.Infinity)
        val wholeWidth = whole?.maxIntrinsicWidth(Constraints.Infinity)
        val shortWidth = short?.maxIntrinsicWidth(Constraints.Infinity)
        val sensWidth = sens?.maxIntrinsicWidth(Constraints.Infinity)
        val width =
            if (constraints.hasBoundedWidth) constraints.maxWidth
            else maxOf(nowWidth, (wholeWidth ?: 0) + (if (wholeWidth != null && sensWidth != null) space else 0) + (sensWidth ?: 0))
        val loose = Constraints(maxWidth = width)
        val nowChip = now.measure(loose)
        val sensChip = sens?.measure(loose)
        val fit = tempTargetFit(width, space, wholeWidth, shortWidth, sensWidth)
        val shortConstraints =
            if (fit == TempTargetFit.SHORTENED) Constraints(maxWidth = (width - space - (sensChip?.width ?: 0)).coerceAtLeast(0))
            else loose
        // Every chip asked for its width above is measured, also the form that is not shown. A chip asked but not
        // measured waits for a measure of its own; the temp target chip asks its content for a width in that measure,
        // which asks these lines again, and the two went on forever: the master hung with a temp target running and
        // the time left not fitting (2026-12-09). Without a short form, whole and short are the same chip, measured once.
        val wholeChip = if (whole !== short) whole?.measure(loose) else null
        val shortChip = short?.measure(shortConstraints)
        val tempTargetChip = if (fit == TempTargetFit.WHOLE && whole !== short) wholeChip else shortChip
        val top = listOf(nowChip)
        val bottom = listOfNotNull(tempTargetChip, sensChip)
        val least = lineHeight.roundToPx()
        val topHeight = maxOf(least, nowChip.height)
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

/** How the temp target of [ChipLines] fits beside the sensitivity. */
internal enum class TempTargetFit {

    /** With its time left: the usual case */
    WHOLE,

    /** Only the target: its shade still shows the time left */
    WITHOUT_TIME,

    /** Only the target, and that shortened with "…", when even that has no room */
    SHORTENED
}

/**
 * How the temp target fits in a line of [width] beside the sensitivity, with [space] between them; the widths
 * are what the chips would like: the temp target [whole] and [withoutTime], null when there is none, the
 * [sensitivity] null when it is missing. All in pixels.
 */
internal fun tempTargetFit(width: Int, space: Int, whole: Int?, withoutTime: Int?, sensitivity: Int?): TempTargetFit {
    val beside = sensitivity?.let { space + it } ?: 0
    return when {
        whole == null || whole + beside <= width              -> TempTargetFit.WHOLE
        withoutTime != null && withoutTime + beside <= width -> TempTargetFit.WITHOUT_TIME
        else                                                 -> TempTargetFit.SHORTENED
    }
}

/**
 * The width [ChipLines] needs at this font for usual texts: insulin now with a temp basal of three digits and
 * an SMB ("200% +0.4 U"), and a temp target without its time left ("10.0", as it shows when the line is tight)
 * beside a sensitivity of a few percent ("Resistant +5%"). Only the font and the language decide, never the
 * live chips, so the header does not change while it is looked at. Measured as the chips are built:
 * ChipLinesTest checks that this stays in step with them.
 */
@Composable
internal fun chipLinesWidth(): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium
    val smbStyle = style.copy(fontWeight = INSULIN_NOW_SMB_WEIGHT)
    val density = LocalDensity.current
    val tempBasal = stringResource(CoreUiStrings.formatPercent, EXAMPLE_TBR_PERCENT)
    val smb = stringResource(UiStrings.insulin_now_smb_given, stringResource(InterfacesStrings.format_insulin_units, EXAMPLE_SMB))
    val sensitivity = sensitivityText(EXAMPLE_AUTOSENS_RATIO, isEnabled = true, hasData = true)
    return remember(measurer, style, smbStyle, density, tempBasal, smb, sensitivity) {
        with(density) {
            fun text(value: String, textStyle: TextStyle = style) =
                measurer.measure(value, textStyle, softWrap = false, maxLines = 1, density = density).size.width
            val icon = AapsSpacing.chipIconSize.roundToPx()
            val small = AapsSpacing.small.roundToPx()
            val medium = AapsSpacing.medium.roundToPx()
            // As InsulinNowChip: padding, sign, gap, percent, gap, SMB, padding
            val insulinNowChip = medium + icon + small + text(tempBasal) + INSULIN_NOW_SMB_GAP.roundToPx() + text(smb, smbStyle) + medium
            // As TempTargetChip: padding, icon, gap, text, padding
            val tempTargetChip = medium + icon + medium + text(EXAMPLE_TARGET) + medium
            // As SensitivityChip
            val sensitivityChip = SENSITIVITY_CHIP_PADDING.roundToPx() * 2 + icon + medium + text(sensitivity)
            // One pixel more than measured, as the place is rounded to whole pixels
            (maxOf(insulinNowChip, tempTargetChip + small + sensitivityChip) + 1).toDp()
        }
    }
}

/** Usual chip texts, only measured: a high temp basal with a small SMB, a temp target as for sport, autosens a little up. */
private const val EXAMPLE_TBR_PERCENT = 200.0
private const val EXAMPLE_SMB = 0.4
private const val EXAMPLE_TARGET = "10.0"
private const val EXAMPLE_AUTOSENS_RATIO = 1.05
