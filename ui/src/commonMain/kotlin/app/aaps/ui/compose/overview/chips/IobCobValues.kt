package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.core.ui.compose.stringResource
import kotlin.math.max

/**
 * IOB and COB as big numbers, the values looked at first after BG. Beside BG they stand one above the
 * other ([stacked]) or side by side; under BG, on a narrow screen or with a large font, side by side.
 * Each is its icon and name over the value. When the loop asks for carbs, the amount takes the place of
 * the COB icon and name, in the carbs colour and as high as the name, so the two values stay on one line
 * and nothing moves, see [carbsRequestLook]. A screen reader reads each as one: "IOB, 1.20 U",
 * "COB: 12 g 45 g required". A tap on IOB opens its details.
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
        with(density) { max(AapsSpacing.chipIconSize.roundToPx(), measurer.measure(iobLabel, size.name, density = density).size.height).toDp() }
    }
    val request = carbsRequiredText(cobUiState.carbsReq)
    val requestLook = request?.let { carbsRequestLook(it, iobCobValuesWidth(size), nameHeight, size.name) }
    // The same for both, so the values stay on one line
    val labelHeight = maxOf(nameHeight, requestLook?.height ?: nameHeight)
    val cobDescription = if (request != null) stringResource(InterfacesStrings.confirmation_line, cobLabel, cobUiState.spokenText()) else null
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
            request = if (request != null && requestLook != null) request to requestLook else null,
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

/** COB with the carbs asked for, in one line: "12 g 45 g required". For a description read aloud, as the graphs have. */
@Composable
internal fun CobUiState.spokenText(): String =
    carbsRequiredText(carbsReq)?.let { stringResource(CoreUiStrings.value_with_unit, text, it) } ?: text

/**
 * The width the values need beside BG, at this font: the widest of the wide but usual values ("9.99 U",
 * "100 g") and the names with their icons. The carbs asked for ("100 g required") take the size that fits,
 * down to two lines at the smallest one, see [carbsRequestLook], so only their amount and their longest
 * word at that size have to fit. Only the font decides, never the live values, so the header does not
 * change while it is looked at. CompactHeaderFitTest checks that this stays in step with [IobCobValues].
 */
@Composable
internal fun iobCobValuesWidth(size: ValueTextSize = valueTextSizes().first()): Dp {
    val measurer = rememberTextMeasurer()
    val noteStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium)
    val iob = stringResource(InterfacesStrings.format_insulin_units, EXAMPLE_IOB)
    val cob = stringResource(InterfacesStrings.format_carbs, EXAMPLE_COB)
    val note = stringResource(CoreUiStrings.carbs_required_amount, cob)
    val iobLabel = stringResource(CoreUiStrings.iob)
    val cobLabel = stringResource(CoreUiStrings.cob)
    val density = LocalDensity.current
    return remember(measurer, size, noteStyle, iob, cob, note, iobLabel, cobLabel, density) {
        fun width(text: String, style: TextStyle) = measurer.measure(text, style, density = density).size.width
        // The longest word of the note, the narrowest it can be without breaking a word. Only measured, the
        // text shown is the whole string. A language without spaces keeps the whole line, on the safe side.
        val noteWord = note.split(' ').maxOf { width(it, noteStyle) }
        val widest = maxOf(
            width(iob, size.value),
            width(cob, size.value),
            // The amount stays in one line: "100 / g" would be broken
            width(cob, noteStyle),
            noteWord,
            with(density) { (AapsSpacing.chipIconSize + AapsSpacing.small).roundToPx() } + maxOf(width(iobLabel, size.name), width(cobLabel, size.name))
        )
        // One pixel more than measured: the place beside BG is rounded to whole pixels, and a value one
        // pixel short of its width breaks into two lines
        with(density) { (widest + 1).toDp() }
    }
}

/** The text of the IOB and COB values at one size: the big number, and the name over it. */
@Immutable
internal data class ValueTextSize(val value: TextStyle, val name: TextStyle)

/**
 * The sizes of the IOB and COB values, from the smallest: the number at 28, 32 or 36 sp, the name at 14 sp
 * with the smallest and 16 sp with the others, but never smaller than its icon beside it. The icon does not
 * shrink with a small font, the name would. The smallest is what the switch under BG is built on
 * ([iobCobValuesWidth]); a larger one is used where it fits, see [largestValueSize]. Not larger than these,
 * so BG stays the biggest number. Shown and measured with the same styles, so the two cannot differ.
 */
@Composable
internal fun valueTextSizes(): List<ValueTextSize> {
    val iconSize = with(LocalDensity.current) { AapsSpacing.chipIconSize.toSp() }
    fun TextStyle.atLeastIcon(): TextStyle =
        if (fontSize.value >= iconSize.value) this else copy(fontSize = iconSize, lineHeight = iconSize * NAME_LINE_HEIGHT)
    return with(MaterialTheme.typography) {
        listOf(
            ValueTextSize(headlineMedium.copy(fontWeight = FontWeight.Bold), labelLarge.atLeastIcon()),
            ValueTextSize(headlineLarge.copy(fontWeight = FontWeight.Bold), titleMedium.atLeastIcon()),
            ValueTextSize(displaySmall.copy(fontWeight = FontWeight.Bold), titleMedium.atLeastIcon())
        )
    }
}

/** The line of a name made as large as its icon: a little higher than the letters, as the theme's lines are. */
private const val NAME_LINE_HEIGHT = 1.2f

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

/** Wide but usual values: IOB above 10 U or COB above 100 g may need the layout under BG, as before. */
private const val EXAMPLE_IOB = 9.99
private const val EXAMPLE_COB = 100

/** How the carbs asked for are shown in the place of the COB name: the style, one or two lines, and how high. */
@Immutable
internal data class RequestLook(val style: TextStyle, val maxLines: Int, val height: Dp)

/**
 * The carbs asked for, in the place of the COB icon and name and as high as them ([labelHeight]): at the
 * largest size the theme has at which [text] fits [width] in one line - the name's own size ([nameStyle]),
 * then 16, 14 and 12 sp - and else in two lines at 11 sp, which with a large font are a little higher than
 * the name (then both names get that height). Only sizes the screen uses elsewhere, so a long translation
 * gets smaller and not cut, and no new short word is needed. [width] is the place the values are given by
 * the font ([iobCobValuesWidth]), not the live one, so the size changes only with the amount and the language.
 */
@Composable
internal fun carbsRequestLook(text: String, width: Dp, labelHeight: Dp, nameStyle: TextStyle): RequestLook {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val typography = MaterialTheme.typography
    return remember(text, width, labelHeight, nameStyle, typography, density, measurer) {
        with(density) {
            val available = width.roundToPx()
            listOf(nameStyle, typography.titleMedium, typography.labelLarge, typography.labelMedium)
                .map { it.copy(fontWeight = FontWeight.Medium) }
                // Wide enough, and not higher than the name: with a large font a smaller style can have a higher line
                .firstNotNullOfOrNull { style ->
                    val size = measurer.measure(text, style, softWrap = false, maxLines = 1, density = density).size
                    if (size.width <= available && size.height <= labelHeight.roundToPx()) RequestLook(style, maxLines = 1, height = size.height.toDp())
                    else null
                }
                // Two lines: with a large font they are higher than the name, then the names of both values get
                // that height, so the values stay on one line
                ?: typography.labelSmall.copy(fontWeight = FontWeight.Medium).let { style ->
                    val size = measurer.measure(text, style, maxLines = 2, constraints = Constraints(maxWidth = available), density = density).size
                    RequestLook(style, maxLines = 2, height = size.height.toDp())
                }
        }
    }
}

/**
 * A value: the icon and the name on top, the value big under them. With a [request] (the carbs asked for)
 * that takes the place of the icon and the name, at the same height, and [description] is read for all.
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
    request: Pair<String, RequestLook>? = null,
    description: String? = null,
    onClick: (() -> Unit)? = null
) {
    val content: @Composable () -> Unit = {
        // No padding at the sides: the values are centred, the place around them is room enough
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = AapsSpacing.extraSmall)
        ) {
            if (request == null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(labelHeight)) {
                    Icon(
                        imageVector = icon,
                        // Decorative: the name beside it says the same
                        contentDescription = null,
                        tint = iconColor,
                        modifier = Modifier.size(AapsSpacing.chipIconSize)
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
                val (text, look) = request
                Box(contentAlignment = Alignment.Center, modifier = Modifier.height(labelHeight)) {
                    Text(
                        text = text,
                        style = look.style,
                        color = ElementType.CARBS.color(),
                        textAlign = TextAlign.Center,
                        maxLines = look.maxLines
                    )
                }
            }
            Text(
                text = value,
                style = size.value,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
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
