package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.core.ui.compose.stringResource
import kotlin.math.ceil
import kotlin.math.max

/**
 * IOB and COB as big numbers, the values looked at first after BG. Beside BG they stand one above the
 * other ([stacked]) or side by side; under BG, on a narrow screen or with a large font, side by side.
 * Each is its small icon and name over the value, quieter than the number, and the unit is small too, so
 * the number is what is read (see [valueWithSmallUnit]). When the loop asks for carbs, the amount takes the
 * place of the COB icon and name, in the carbs colour and as high as the name, so the two values stay on one
 * line and nothing moves, see [cobNoteLook]. Carbs entered for a later time take the same place, in the COB
 * colour, "50 g later": the value stays COB now, as large as IOB. When both are there the request wins, it
 * is what to do now. When carbs absorbed slowly, so COB may be too high, "slow absorption" stands under the
 * COB number, always there and never in the place of the name, so it does not compete with the request: the
 * COB graph with its failover dots is optional, this is seen without it. A screen reader reads each as one:
 * "IOB, 1.20 U", "COB: 12 g slow absorption 50 g later 45 g required". A tap on IOB opens its details.
 */
@Composable
internal fun IobCobValues(
    iobUiState: IobUiState,
    cobUiState: CobUiState,
    onIobClick: () -> Unit,
    stacked: Boolean,
    modifier: Modifier = Modifier,
    size: ValueTextSize = valueTextSizes().first()
) {
    val haptic = LocalHapticFeedback.current
    val iobLabel = stringResource(CoreUiStrings.iob)
    val cobLabel = stringResource(CoreUiStrings.cob)
    // The height of the line with the icon and the name; the carbs asked for take the same
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val nameHeight = remember(measurer, size, iobLabel, density) {
        with(density) { max(AapsSpacing.smallIconSize.roundToPx(), measurer.measure(iobLabel, size.name, density = density).size.height).toDp() }
    }
    val valuesWidth = iobCobValuesWidth(size)
    // In the place of the COB name: the carbs asked for, else the carbs for later
    val request = carbsRequiredText(cobUiState.carbsReq)
    val noteText = request ?: carbsLaterText(cobUiState.futureCarbs)
    val noteColor = if (request != null) ElementType.CARBS.color() else ElementType.COB.color()
    val note = noteText?.let { CobNote(it, cobNoteLook(it, valuesWidth, nameHeight, size.name), noteColor) }
    // Under the COB number, in the look of the notes above it
    val caption = slowAbsorptionText(cobUiState.slowAbsorption)?.let { CobNote(it, cobNoteLook(it, valuesWidth, nameHeight, size.name), ElementType.COB.color()) }
    // The same for both, so the values stay on one line
    val labelHeight = maxOf(nameHeight, note?.look?.height ?: nameHeight)
    // The name is not shown then, so it is read with the rest
    val cobDescription = if (note != null) stringResource(InterfacesStrings.confirmation_line, cobLabel, cobUiState.spokenText()) else null
    val iob: @Composable (Modifier) -> Unit = { valueModifier ->
        BigValue(
            label = iobLabel,
            icon = ElementType.INSULIN.icon(),
            iconColor = ElementType.INSULIN.color(),
            value = iobUiState.text,
            size = size,
            labelHeight = labelHeight,
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onIobClick() },
            modifier = valueModifier
        )
    }
    val cob: @Composable (Modifier) -> Unit = { valueModifier ->
        BigValue(
            label = cobLabel,
            icon = ElementType.COB.icon(),
            iconColor = ElementType.COB.color(),
            value = cobUiState.text,
            size = size,
            labelHeight = labelHeight,
            note = note,
            caption = caption,
            description = cobDescription,
            modifier = valueModifier
        )
    }
    if (stacked) {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.small),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            iob(Modifier.fillMaxWidth())
            cob(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
        ) {
            iob(Modifier.weight(1f))
            cob(Modifier.weight(1f))
        }
    }
}

/** "45 g required", or null when no carbs are asked for. */
@Composable
internal fun carbsRequiredText(carbsReq: Int): String? =
    if (carbsReq > 0) stringResource(CoreUiStrings.carbs_required_amount, stringResource(InterfacesStrings.format_carbs, carbsReq)) else null

/** "50 g later", or null when no carbs are entered for a later time. */
@Composable
internal fun carbsLaterText(futureCarbs: Int): String? =
    if (futureCarbs > 0) stringResource(CoreUiStrings.carbs_later_amount, stringResource(InterfacesStrings.format_carbs, futureCarbs)) else null

/** "slow absorption", or null when carbs do not absorb slowly. */
@Composable
internal fun slowAbsorptionText(slowAbsorption: Boolean): String? =
    if (slowAbsorption) stringResource(CoreUiStrings.cob_slow_absorption) else null

/** COB with the carbs for later as one value, "16 g (50 g)", where there is no place for them apart, as in the dialogs. */
@Composable
internal fun CobUiState.textWithFutureCarbs(): String =
    if (futureCarbs > 0) stringResource(CoreUiStrings.cob_with_future_carbs, text, stringResource(InterfacesStrings.format_carbs, futureCarbs))
    else text

/**
 * COB with the slow absorption, the carbs for later and the carbs asked for, in one line: "12 g slow absorption
 * 50 g later 45 g required". For a description read aloud, as the graphs have.
 */
@Composable
internal fun CobUiState.spokenText(): String =
    listOfNotNull(slowAbsorptionText(slowAbsorption), carbsLaterText(futureCarbs), carbsRequiredText(carbsReq))
        .fold(text) { line, part -> stringResource(CoreUiStrings.value_with_unit, line, part) }

/**
 * The width the values need beside BG, at this font: the widest of the wide but usual values ("-9.99 U",
 * "100 g") and the names with their icons. The texts in the place of the COB name ("100 g required",
 * "100 g later") and the one under the COB number ("slow absorption") take the size that fits, down to two
 * lines at the smallest one, see [cobNoteLook], so only their amount and their longest word at that size have
 * to fit. Only the font decides, never the live
 * values, so the header does not change while it is looked at. CompactHeaderFitTest checks that this stays in
 * step with [IobCobValues].
 */
@Composable
internal fun iobCobValuesWidth(size: ValueTextSize = valueTextSizes().first()): Dp {
    val measurer = rememberTextMeasurer()
    val noteStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium)
    val iob = stringResource(InterfacesStrings.format_insulin_units, EXAMPLE_IOB)
    val cob = stringResource(InterfacesStrings.format_carbs, EXAMPLE_COB)
    val notes = listOf(
        stringResource(CoreUiStrings.carbs_required_amount, cob),
        stringResource(CoreUiStrings.carbs_later_amount, cob),
        stringResource(CoreUiStrings.cob_slow_absorption)
    )
    val iobLabel = stringResource(CoreUiStrings.iob)
    val cobLabel = stringResource(CoreUiStrings.cob)
    val density = LocalDensity.current
    return remember(measurer, size, noteStyle, iob, cob, notes, iobLabel, cobLabel, density) {
        fun width(text: String, style: TextStyle) = measurer.measure(text, style, density = density).size.width
        // As shown: the number big, the unit small. The line itself, not the text's own width: with two sizes in one
        // line that is a pixel or two more than the line needs, and the values would go under BG a few dp too early.
        fun valueWidth(text: String) = measurer.measure(valueWithSmallUnit(text, size.unit.toSpanStyle()), size.value, density = density)
            .let { ceil(it.getLineRight(0) - it.getLineLeft(0)).toInt() }
        // The longest word of the notes, the narrowest they can be without breaking a word. Only measured, the
        // text shown is the whole string. A language without spaces keeps the whole line, on the safe side.
        val noteWord = notes.flatMap { it.split(' ') }.maxOf { width(it, noteStyle) }
        val widest = maxOf(
            valueWidth(iob),
            valueWidth(cob),
            // The amount stays in one line: "100 / g" would be broken
            width(cob, noteStyle),
            noteWord,
            with(density) { (AapsSpacing.smallIconSize + AapsSpacing.small).roundToPx() } + maxOf(width(iobLabel, size.name), width(cobLabel, size.name))
        )
        // One pixel more than measured: the place beside BG is rounded to whole pixels, and a value one
        // pixel short of its width breaks into two lines
        with(density) { (widest + 1).toDp() }
    }
}

/** The text of the IOB and COB values at one size: the big number, its small unit, and the name over it. */
@Immutable
internal data class ValueTextSize(val value: TextStyle, val unit: TextStyle, val name: TextStyle)

/**
 * The sizes of the IOB and COB values, from the smallest: the number at 28 or 32 sp. The name (14 sp, with a
 * 16 dp icon) and the unit (as the chip texts) stay the same, quieter than the number. Not 36 sp: with the
 * small unit it would fit, but testers found the numbers too big already; a larger system font makes them
 * larger anyway. The smallest is what the switch under BG is built on ([iobCobValuesWidth]); the larger one
 * is used where it fits, see [largestValueSize]. Shown and measured with the same styles, so the two cannot differ.
 */
@Composable
internal fun valueTextSizes(): List<ValueTextSize> =
    with(MaterialTheme.typography) {
        listOf(
            ValueTextSize(headlineMedium.copy(fontWeight = FontWeight.Bold), bodyMedium, labelLarge),
            ValueTextSize(headlineLarge.copy(fontWeight = FontWeight.Bold), bodyMedium, labelLarge)
        )
    }

/**
 * [value] with its unit small: the number, from its sign or first digit to its last digit, keeps the big
 * style; the rest - the unit and the space before it, wherever the translation puts them - gets [unit].
 * Only styled: the text stays exactly as the translation made it.
 */
internal fun valueWithSmallUnit(value: String, unit: SpanStyle): AnnotatedString {
    val number = numberRange(value) ?: return AnnotatedString(value)
    val end = number.last + 1
    return buildAnnotatedString {
        append(value)
        if (number.first > 0) addStyle(unit, 0, number.first)
        if (end < value.length) addStyle(unit, end, value.length)
    }
}

/**
 * Where the number is in [value]: from its sign or first digit to its last digit. Null when there is no digit.
 * Used by [valueWithSmallUnit] and by the AAPS widget, which shows the unit small in the same way.
 */
internal fun numberRange(value: String): IntRange? {
    val firstDigit = value.indexOfFirst { it.isDigit() }
    if (firstDigit < 0) return null
    val start = if (firstDigit > 0 && value[firstDigit - 1] in SIGNS) firstDigit - 1 else firstDigit
    return start..value.indexOfLast { it.isDigit() }
}

/** A sign right before the number belongs to it: a negative IOB keeps its minus big. */
private const val SIGNS = "-−+"

/**
 * The largest of [valueTextSizes] at which the values fit in [available], one above the other or, with
 * [sideBySide], next to each other. The smallest when none fits: then the header puts them under BG anyway.
 */
@Composable
internal fun largestValueSize(available: Dp, sideBySide: Boolean): ValueTextSize {
    val sizes = valueTextSizes()
    // Each measured every time, so the composition stays the same whichever one fits
    val needed = sizes.map { size -> iobCobValuesWidth(size).let { if (sideBySide) it * 2 + AapsSpacing.medium else it } }
    return sizes.indices.lastOrNull { needed[it] <= available }?.let { sizes[it] } ?: sizes.first()
}

/**
 * Wide but usual values. With its minus: a negative IOB is usual, after a time with less basal, and it must
 * not get a smaller number than a positive one. IOB of 10 U or more gets a smaller number, see [BigValue].
 */
private const val EXAMPLE_IOB = -9.99
private const val EXAMPLE_COB = 100

/** How finely a value too wide for its place is made smaller. */
private val VALUE_SIZE_STEP = 1.sp

/**
 * [max] whenever the text fits at it, else as large as fits from [min] up. [TextAutoSize.StepBased] alone can
 * miss its top size: it counts the steps in pixels, and with some fonts (1.15) the last step falls a hair above
 * [max] and is not tried, so a value that fits was drawn a step smaller (seen in CompactHeaderFitTest).
 */
private data class FullSizeFirst(val min: TextUnit, val max: TextUnit) : TextAutoSize {

    private val steps = TextAutoSize.StepBased(minFontSize = min, maxFontSize = max, stepSize = VALUE_SIZE_STEP)

    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val full = performLayout(constraints, text, max)
        // As StepBased checks a text that is clipped, so both agree on what fits
        if (!full.didOverflowWidth && !full.didOverflowHeight) return max
        return with(steps) { getFontSize(constraints, text) }
    }
}

/** How a text in the place of the COB name is shown: the style, one or two lines, and how high. */
@Immutable
internal data class NoteLook(val style: TextStyle, val maxLines: Int, val height: Dp)

/** A text with the COB value: in the place of its icon and name (carbs asked for, carbs for later) or under the number (slow absorption). */
@Immutable
private data class CobNote(val text: String, val look: NoteLook, val color: Color)

/**
 * A text in the place of the COB icon and name and as high as them ([labelHeight]), the carbs asked for or
 * the carbs for later, and in the same look the slow absorption under the COB number: at the largest size the theme has at which [text] fits [width] in one line - 16 sp, a
 * step above the name, then 14 and 12 sp, all in the name's line ([nameStyle]) - and else in two lines at
 * 11 sp, which are higher than the name (then both names get that height). Only sizes the screen uses
 * elsewhere, so a long translation gets smaller and not cut, and no new short word is needed. [width] is the
 * place the values are given by the font ([iobCobValuesWidth]), not the live one, so the size changes only
 * with the amount and the language.
 */
@Composable
internal fun cobNoteLook(text: String, width: Dp, labelHeight: Dp, nameStyle: TextStyle): NoteLook {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val typography = MaterialTheme.typography
    return remember(text, width, labelHeight, nameStyle, typography, density, measurer) {
        with(density) {
            val available = width.roundToPx()
            listOf(typography.titleMedium, typography.labelLarge, typography.labelMedium)
                .map { it.copy(fontWeight = FontWeight.Medium, lineHeight = nameStyle.lineHeight) }
                // Wide enough, and not higher than the name: with a large font a smaller style can have a higher line
                .firstNotNullOfOrNull { style ->
                    val size = measurer.measure(text, style, softWrap = false, maxLines = 1, density = density).size
                    if (size.width <= available && size.height <= labelHeight.roundToPx()) NoteLook(style, maxLines = 1, height = size.height.toDp())
                    else null
                }
                // Two lines: with a large font they are higher than the name, then the names of both values get
                // that height, so the values stay on one line
                ?: typography.labelSmall.copy(fontWeight = FontWeight.Medium).let { style ->
                    val size = measurer.measure(text, style, maxLines = 2, constraints = Constraints(maxWidth = available), density = density).size
                    NoteLook(style, maxLines = 2, height = size.height.toDp())
                }
        }
    }
}

/**
 * A value: the icon and the name on top, the value big under them. With a [note] (the carbs asked for or
 * the carbs for later) that takes the place of the icon and the name, at the same height, and [description]
 * is read for all. A [caption] (slow absorption) goes under the value. Side by side the values stay on one
 * line, because it is below them; only the place under the values grows.
 */
@Composable
private fun BigValue(
    label: String,
    icon: ImageVector,
    iconColor: Color,
    value: String,
    size: ValueTextSize,
    labelHeight: Dp,
    modifier: Modifier,
    note: CobNote? = null,
    caption: CobNote? = null,
    description: String? = null,
    onClick: (() -> Unit)? = null
) {
    val content: @Composable () -> Unit = {
        // No padding at the sides: the values are centred, the place around them is room enough
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = AapsSpacing.extraSmall)
        ) {
            if (note == null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(labelHeight)) {
                    Icon(
                        imageVector = icon,
                        // Decorative: the name beside it says the same
                        contentDescription = null,
                        tint = iconColor,
                        modifier = Modifier.size(AapsSpacing.smallIconSize)
                    )
                    Text(
                        text = label,
                        style = size.name,
                        // The name in the colour IOB and COB have in the graphs; the number stays plain, so BG stays
                        // the one big number in colour
                        color = iconColor,
                        modifier = Modifier.padding(start = AapsSpacing.small)
                    )
                }
            } else {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.height(labelHeight)) {
                    Text(
                        text = note.text,
                        style = note.look.style,
                        color = note.color,
                        textAlign = TextAlign.Center,
                        maxLines = note.look.maxLines
                    )
                }
            }
            // Always one line: the place is made for the usual values ([iobCobValuesWidth]), and a wider one,
            // IOB above 10 U, gets a smaller number rather than its unit on a second line. Never smaller than the
            // unit; if even that is too wide, the unit is what is not shown, never a part of the number.
            Text(
                text = valueWithSmallUnit(value, size.unit.toSpanStyle().copy(color = MaterialTheme.colorScheme.onSurfaceVariant)),
                style = size.value,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                autoSize = FullSizeFirst(min = size.unit.fontSize, max = size.value.fontSize)
            )
            caption?.let {
                Text(
                    text = it.text,
                    style = it.look.style,
                    color = it.color,
                    textAlign = TextAlign.Center,
                    maxLines = it.look.maxLines
                )
            }
        }
    }
    val shape = MaterialTheme.shapes.medium
    if (onClick != null) Surface(onClick = onClick, shape = shape, color = Color.Transparent, modifier = modifier, content = content)
    // Without a click it does not merge on its own. A description makes the whole one sentence, read once.
    else Surface(
        shape = shape,
        color = Color.Transparent,
        modifier = modifier.semantics(mergeDescendants = true) { if (description != null) contentDescription = description },
        content = content
    )
}
