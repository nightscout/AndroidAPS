package app.aaps.ui.compose.overview.chips

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.core.ui.compose.stringResource

/**
 * IOB and COB as big numbers, the values looked at first after BG. Beside BG they stand one above the
 * other ([stacked]); under BG, on a narrow screen or with a large font, side by side. Each is its icon
 * and name over the value. When the loop asks for carbs, the amount is a small line under the COB value
 * and the COB icon blinks. A screen reader reads each as one: "IOB, 1.20 U", "COB, 12 g, 45 g required".
 * A tap on IOB opens its details.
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
    val iob: @Composable (Modifier) -> Unit = { valueModifier ->
        BigValue(
            label = stringResource(CoreUiStrings.iob),
            icon = ElementType.INSULIN.icon(),
            iconColor = ElementType.INSULIN.color(),
            value = iobUiState.text,
            size = size,
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onIobClick() },
            modifier = valueModifier
        )
    }
    val cob: @Composable (Modifier) -> Unit = { valueModifier ->
        BigValue(
            label = stringResource(CoreUiStrings.cob),
            icon = ElementType.COB.icon(),
            iconColor = ElementType.COB.color(),
            value = cobUiState.text,
            size = size,
            note = carbsRequiredText(cobUiState.carbsReq),
            iconModifier = Modifier.blinkWhileCarbsRequired(cobUiState.carbsReq),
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
 * "100 g") and the names with their icons. The line for carbs asked for ("100 g required") may take two
 * lines, so only its amount and its longest word have to fit. Only the font decides, never the live
 * values, so the header does not change while it is looked at. CompactHeaderFitTest checks that this
 * stays in step with [IobCobValues].
 */
@Composable
internal fun iobCobValuesWidth(size: ValueTextSize = valueTextSizes().first()): Dp {
    val measurer = rememberTextMeasurer()
    val noteStyle = MaterialTheme.typography.labelMedium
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

/** A value: the icon and the name on top, the value big under them, and an optional small line under that. */
@Composable
private fun BigValue(
    label: String,
    icon: ImageVector,
    iconColor: Color,
    value: String,
    size: ValueTextSize,
    modifier: Modifier,
    note: String? = null,
    iconModifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val content: @Composable () -> Unit = {
        // No padding at the sides: the values are centred, the place around them is room enough
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = AapsSpacing.extraSmall)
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
                    style = size.name,
                    // The name in the colour IOB and COB have in the graphs; the number stays plain, so BG stays
                    // the one big number in colour
                    color = iconColor,
                    modifier = Modifier.padding(start = AapsSpacing.small)
                )
            }
            Text(
                text = value,
                style = size.value,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            if (note != null) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelMedium,
                    color = ElementType.CARBS.color(),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
    val shape = MaterialTheme.shapes.medium
    if (onClick != null) Surface(onClick = onClick, shape = shape, color = Color.Transparent, modifier = modifier, content = content)
    // Without a click it does not merge on its own
    else Surface(shape = shape, color = Color.Transparent, modifier = modifier.semantics(mergeDescendants = true) {}, content = content)
}

/**
 * Blinks while carbs are required: the attention cue on the COB icon. Nothing when no carbs are required.
 */
@Composable
internal fun Modifier.blinkWhileCarbsRequired(carbsReq: Int): Modifier =
    if (carbsReq > 0) {
        val infiniteTransition = rememberInfiniteTransition(label = "cobBlink")
        val alphaState = infiniteTransition.animateFloat(
            initialValue = 1f,
            targetValue = 0.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 800),
                repeatMode = RepeatMode.Reverse
            ),
            label = "cobAlpha"
        )
        this.graphicsLayer { alpha = alphaState.value }
    } else {
        this
    }
