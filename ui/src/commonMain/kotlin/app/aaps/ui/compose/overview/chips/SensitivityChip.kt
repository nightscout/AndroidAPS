package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.icons.IcAs
import app.aaps.core.ui.compose.icons.IcAsX
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.navigation.label
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.ui.compose.stringResourceOrNull
import app.aaps.ui.UiStrings
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The sensitivity in words, from the autosens ratio only: "Resistant +5%" when insulin works weaker than the
 * profile expects, "Sensitive −10%" when it works stronger. Plus and minus mean more or less insulin, as in
 * [InsulinNowChip]. "Normal" when it is less than [NORMAL_PERCENT] % away from 100 %, "Off" when autosens is
 * off or has no result; then the icon is faint. Always shown, so nothing moves.
 *
 * The ISF values are not here but in its dialog: with Dynamic ISF the ISF in use also changes with BG, which
 * is not resistance. The icon is the neutral one, as the words already say which way it goes; switched off it
 * is the icon with the X.
 *
 * @see SensitivityChipAbovePreview
 * @see SensitivityChipBelowDisabledPreview
 * @see SensitivityChipNormalPreview
 */
@Composable
internal fun SensitivityChip(
    state: SensitivityUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val text = sensitivityText(state.ratio, isEnabled = state.isEnabled, hasData = state.hasData)
    val iconColor = ElementType.SENSITIVITY.color().let { if (state.isQuiet()) it.copy(alpha = it.alpha * QUIET_ICON_ALPHA) else it }
    // Off is in the words now; the state is still said, as before, for a screen reader that knew it
    val autosensOff = stringResource(CoreUiStrings.autosens_state_off)
    Surface(
        shape = RoundedCornerShape(AapsSpacing.chipCornerRadius),
        // A value, not a state: no fill, the icon carries the colour. See chipShade
        color = Color.Transparent,
        modifier = modifier
            .heightIn(min = AapsSpacing.chipHeight)
            .clickable(onClick = onClick)
            .then(
                if (!state.isEnabled) Modifier.semantics { stateDescription = autosensOff }
                else Modifier
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            // No fill, so less room at the sides is enough
            modifier = Modifier.padding(horizontal = SENSITIVITY_CHIP_PADDING, vertical = AapsSpacing.small)
        ) {
            Icon(
                imageVector = if (state.isEnabled) IcAs else IcAsX,
                contentDescription = stringResourceOrNull(ElementType.SENSITIVITY.label()),
                tint = iconColor,
                modifier = Modifier.size(AapsSpacing.chipIconSize)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(start = AapsSpacing.medium)
            )
        }
    }
}

/**
 * The words of [SensitivityChip] for an autosens [ratio]: above 1 the profile's insulin is too weak (resistant,
 * more insulin), below 1 too strong (sensitive, less insulin), as whole percent.
 */
@Composable
internal fun sensitivityText(ratio: Double, isEnabled: Boolean, hasData: Boolean): String =
    sensitivityWords(ratio, isEnabled, hasData).let { (words, percent) -> if (percent == null) stringResource(words) else stringResource(words, percent) }

/**
 * The rule of [sensitivityText] without Compose, for the AAPS widget: the string and its percent, if it has one.
 */
internal fun sensitivityWords(ratio: Double, isEnabled: Boolean, hasData: Boolean): Pair<TextRef, Int?> {
    val percent = sensitivityPercent(ratio)
    return when {
        !isEnabled || !hasData       -> UiStrings.sensitivity_off to null
        abs(percent) < NORMAL_PERCENT -> UiStrings.sensitivity_normal to null
        percent > 0                  -> UiStrings.sensitivity_resistant to percent
        else                         -> UiStrings.sensitivity_sensitive to -percent
    }
}

/** Off, no result or Normal: the icon is faint, as nothing asks for a look. */
internal fun SensitivityUiState.isQuiet(): Boolean = !isEnabled || !hasData || isNormalSensitivity(ratio)

/**
 * What the words of [SensitivityChip] mean, in one plain sentence for its dialog. "About", as autosens changes
 * both the basal and the ISF by the ratio.
 */
@Composable
internal fun sensitivitySummary(ratio: Double, isEnabled: Boolean, hasData: Boolean): String {
    val percent = sensitivityPercent(ratio)
    return when {
        !isEnabled                   -> stringResource(UiStrings.sensitivity_summary_off)
        !hasData                     -> stringResource(UiStrings.sensitivity_summary_no_result)
        abs(percent) < NORMAL_PERCENT -> stringResource(UiStrings.sensitivity_summary_normal)
        percent > 0                  -> stringResource(UiStrings.sensitivity_summary_resistant, percent)
        else                         -> stringResource(UiStrings.sensitivity_summary_sensitive, -percent)
    }
}

/** How far the autosens [ratio] is from 100 %, in whole percent: +5 for 1.05, -10 for 0.9. */
internal fun sensitivityPercent(ratio: Double): Int = ((ratio - 1.0) * 100).roundToInt()

/** Less than [NORMAL_PERCENT] % away from 100 %: shown as Normal. */
internal fun isNormalSensitivity(ratio: Double): Boolean = abs(sensitivityPercent(ratio)) < NORMAL_PERCENT

/** Up to this many percent away from 100 % is Normal: a few percent are noise, not a change to watch. */
private const val NORMAL_PERCENT = 5

/** The icon of a quiet state (Normal, Off): there, but not asking for a look. */
internal const val QUIET_ICON_ALPHA = 0.5f

/** The sensitivity chip has no fill, so this is enough at its sides. Also measured by `chipLinesWidth`. */
internal val SENSITIVITY_CHIP_PADDING = 4.dp
