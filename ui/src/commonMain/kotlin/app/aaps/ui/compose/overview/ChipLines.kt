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
import app.aaps.ui.compose.overview.chips.InsulinNowUiState
import app.aaps.ui.compose.overview.chips.SENSITIVITY_CHIP_PADDING
import app.aaps.ui.compose.overview.chips.SensitivityUiState
import app.aaps.ui.compose.overview.chips.sensitivityText

/**
 * What the loop does with insulin ([insulinNow]), the temp target ([tempTarget]) and the sensitivity
 * ([sensitivity]) beside BG, in two lines that stay two lines and keep their order: the header must not grow,
 * shrink or move while it is looked at. Insulin now has the first line alone, as it matters most and can grow
 * ("+0.4 U") without moving anything; the temp target and the sensitivity share the second. Each line is
 * centred and at least as high as a chip, so a missing chip does not change the height either.
 *
 * Every chip is as wide as its text: nothing is shortened. The header puts the chips here only when they fit
 * (see [chipLinesWidth]), else in a row under BG. [tempTarget] may be missing.
 */
@Composable
internal fun ChipLines(
    gap: Dp,
    insulinNow: @Composable () -> Unit,
    sensitivity: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    tempTarget: (@Composable () -> Unit)? = null
) {
    val lineHeight = AapsSpacing.chipHeight * LocalAapsScale.current
    Layout(
        contents = listOf(insulinNow, tempTarget ?: {}, sensitivity),
        modifier = modifier
    ) { (nowParts, tempTargetParts, sensitivityParts), constraints ->
        val space = gap.roundToPx()
        // Each chip measured once, as wide as it likes: no width is given that could shorten its text
        val free = Constraints()
        val nowChip = nowParts.first().measure(free)
        val top = listOf(nowChip)
        val bottom = listOfNotNull(tempTargetParts.firstOrNull()?.measure(free), sensitivityParts.firstOrNull()?.measure(free))
        val width =
            if (constraints.hasBoundedWidth) constraints.maxWidth
            else maxOf(nowChip.width, bottom.sumOf { it.width } + space * (bottom.size - 1).coerceAtLeast(0))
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

/**
 * The width [ChipLines] needs at this font for the chips shown now, but never less than for usual texts:
 * insulin now with a temp basal of three digits and an SMB ("200% +0.4 U"), a temp target as for sport
 * ("10.0"), and, while autosens is on, a sensitivity of two digits ("Resistant +33%"), the wider of resistant
 * and sensitive.
 *
 * So the width changes only with a text longer than these, like a target range ("100 - 120") or a temp
 * target with its time left. A sensitivity that is on always counts with two digits, as autosens moves between
 * +9 % and +10 % from one loop run to the next and the header would change each time. With autosens off the
 * chip shows one fixed word ("Off"), which no loop run changes, so only that word counts: on a narrow phone the
 * chips then fit beside BG. When the width does not fit beside BG, the header puts the chips in a row under BG,
 * see [headerLayout]. Measured as the chips are built: ChipLinesTest checks that this stays in step with them.
 *
 * @param tempTargetText the temp target chip's text, with its time left; empty when there is no chip
 */
@Composable
internal fun chipLinesWidth(insulinNow: InsulinNowUiState, tempTargetText: String, sensitivity: SensitivityUiState): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium
    val smbStyle = style.copy(fontWeight = INSULIN_NOW_SMB_WEIGHT)
    val density = LocalDensity.current
    val exampleTempBasal = stringResource(CoreUiStrings.formatPercent, EXAMPLE_TBR_PERCENT)
    val exampleSmb = stringResource(UiStrings.insulin_now_smb_given, stringResource(InterfacesStrings.format_insulin_units, EXAMPLE_SMB))
    // As the chip shows it: nothing without an SMB
    val smb = if (insulinNow.smbText.isEmpty()) "" else stringResource(UiStrings.insulin_now_smb_given, insulinNow.smbText)
    val resistantExample = sensitivityText(EXAMPLE_RESISTANT_RATIO, isEnabled = true, hasData = true)
    val sensitiveExample = sensitivityText(EXAMPLE_SENSITIVE_RATIO, isEnabled = true, hasData = true)
    val sensitivityShown = sensitivityText(sensitivity.ratio, isEnabled = sensitivity.isEnabled, hasData = sensitivity.hasData)
    // The examples count while autosens is on, also before its first result: that result comes by itself.
    // Off is a setting, so its word stays until the user changes the setting.
    val sensitivityTexts = if (sensitivity.isEnabled) listOf(resistantExample, sensitiveExample, sensitivityShown) else listOf(sensitivityShown)
    return remember(measurer, style, smbStyle, density, exampleTempBasal, exampleSmb, insulinNow.rateText, smb, tempTargetText, sensitivityTexts) {
        with(density) {
            fun text(value: String, textStyle: TextStyle = style) =
                if (value.isEmpty()) 0 else measurer.measure(value, textStyle, softWrap = false, maxLines = 1, density = density).size.width
            val icon = AapsSpacing.chipIconSize.roundToPx()
            val small = AapsSpacing.small.roundToPx()
            val medium = AapsSpacing.medium.roundToPx()
            // As InsulinNowChip: padding, icon, gap, percent, gap, SMB, padding
            fun insulinNowChip(tempBasal: String, smbGiven: String) =
                medium + icon + small + text(tempBasal) + (if (smbGiven.isEmpty()) 0 else INSULIN_NOW_SMB_GAP.roundToPx() + text(smbGiven, smbStyle)) + medium
            val nowChip = maxOf(insulinNowChip(exampleTempBasal, exampleSmb), insulinNowChip(insulinNow.rateText, smb))
            // As TempTargetChip: padding, icon, gap, text, padding
            val tempTargetChip = medium + icon + medium + maxOf(text(EXAMPLE_TARGET), text(tempTargetText)) + medium
            // As SensitivityChip
            val sensitivityChip = SENSITIVITY_CHIP_PADDING.roundToPx() * 2 + icon + medium + sensitivityTexts.maxOf { text(it) }
            // One pixel more than measured, as the place is rounded to whole pixels
            (maxOf(nowChip, tempTargetChip + small + sensitivityChip) + 1).toDp()
        }
    }
}

/** Usual chip texts, only measured: a high temp basal with a small SMB, a temp target as for sport, autosens 33 % up or down. */
private const val EXAMPLE_TBR_PERCENT = 200.0
private const val EXAMPLE_SMB = 0.4
private const val EXAMPLE_TARGET = "10.0"
private const val EXAMPLE_RESISTANT_RATIO = 1.33
private const val EXAMPLE_SENSITIVE_RATIO = 0.67
