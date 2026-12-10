package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.navigation.color
import app.aaps.core.ui.compose.navigation.label
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.ui.compose.stringResourceOrNull
import app.aaps.ui.UiStrings

/** Which way the last loop run moves insulin against the profile, see [InsulinNowChip]. */
enum class InsulinDirection { MORE, LESS, NONE }

/**
 * What [InsulinNowChip] shows.
 *
 * @param rateText the temp basal as a share of the profile basal, "100%" with none running
 * @param smbText the SMB the last loop run gave, with its unit ("0.40 U"), or empty
 */
@Immutable
data class InsulinNowUiState(
    val direction: InsulinDirection = InsulinDirection.NONE,
    val rateText: String = "",
    val smbText: String = ""
)

/**
 * Which way the loop moves insulin now. The loop's insulin required says only "more": the algorithm sets it when
 * the loop wants more insulin than the profile gives and leaves it at 0 otherwise, never below. So more comes from
 * it or from an SMB of the last loop run, also when the temp basal is 0 % at the same time; otherwise the temp
 * basal tells: below the profile less, above it more, none no change.
 *
 * @param insulinReq the last loop run's insulin required, null when there is no recent run or it has none
 */
internal fun insulinDirection(insulinReq: Double?, smbGiven: Boolean, tbr: TbrState): InsulinDirection = when {
    smbGiven || (insulinReq ?: 0.0) > 0.0 -> InsulinDirection.MORE
    tbr == TbrState.LOW                  -> InsulinDirection.LESS
    tbr == TbrState.HIGH                 -> InsulinDirection.MORE
    else                                 -> InsulinDirection.NONE
}

/**
 * What the loop does with insulin now: a sign, the temp basal running and the SMB the last loop run gave.
 *
 * The sign comes from the last loop run's insulin required, not from the temp basal: plus when the loop wants
 * more insulin, minus when it wants less, a faint equals sign when it wants no change. So the common SMB with a
 * temp basal of 0 % reads "⊕ 0% +0.4 U": the loop adds insulin, by SMB and not by the basal. Plus and minus say
 * adding and removing at first sight; no arrows, as the sensitivity and the BG trend use them.
 *
 * No fill and no time shade (see chipShade): the loop sets a new temp basal every few minutes, so its time
 * left says little, and it is in the dialog the chip opens. A value the loop reports, like the sensitivity, not
 * something the user set that runs out, like the temp target.
 *
 * @param rateText the temp basal as a share of the profile basal, "100%" with none running
 * @param smbText the SMB the last loop run gave, with its unit ("0.4 U"), or empty
 *
 * @see InsulinNowChipMorePreview
 * @see InsulinNowChipSmbPreview
 * @see InsulinNowChipNonePreview
 */
@Composable
internal fun InsulinNowChip(
    direction: InsulinDirection,
    rateText: String,
    smbText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val color = AapsTheme.elementColors.tempBasal
    val haptic = LocalHapticFeedback.current
    val directionText = stringResource(direction.toDescription())
    val tempBasal = stringResourceOrNull(ElementType.TEMP_BASAL.label())
    // Disable the clickable Surface's 48dp minimum interactive size, as the other chips do
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Surface(
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() },
            shape = RoundedCornerShape(AapsSpacing.chipCornerRadius),
            color = Color.Transparent,
            modifier = modifier
                // A least height, not a fixed one: with a large font the text is taller than the chip
                .heightIn(min = AapsSpacing.chipHeight * LocalAapsScale.current)
                .semantics { stateDescription = directionText }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = AapsSpacing.medium)
            ) {
                InsulinSign(
                    direction = direction,
                    color = color,
                    modifier = Modifier
                        .size(AapsSpacing.chipIconSize)
                        .then(if (tempBasal != null) Modifier.semantics { contentDescription = tempBasal } else Modifier)
                )
                Text(
                    text = rateText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(start = AapsSpacing.small)
                )
                if (smbText.isNotEmpty()) {
                    Text(
                        text = stringResource(UiStrings.insulin_now_smb_given, smbText),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = INSULIN_NOW_SMB_WEIGHT,
                        color = ElementType.INSULIN.color(),
                        maxLines = 1,
                        modifier = Modifier.padding(start = INSULIN_NOW_SMB_GAP)
                    )
                }
            }
        }
    }
}

/**
 * The sign in a soft circle of the temp basal colour: plus, minus, or a faint equals sign. Drawn in 24 units,
 * the size of a chip icon.
 */
@Composable
private fun InsulinSign(direction: InsulinDirection, color: Color, modifier: Modifier) {
    val quiet = direction == InsulinDirection.NONE
    Canvas(modifier = modifier) {
        val unit = size.minDimension / SIGN_UNITS
        drawCircle(color = color.copy(alpha = color.alpha * if (quiet) QUIET_CIRCLE_ALPHA else CIRCLE_ALPHA), radius = CIRCLE_RADIUS * unit)
        val glyph = color.copy(alpha = color.alpha * if (quiet) QUIET_GLYPH_ALPHA else 1f)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(glyph, Offset(x1 * unit, y1 * unit), Offset(x2 * unit, y2 * unit), strokeWidth = GLYPH_WIDTH * unit, cap = StrokeCap.Round)
        when (direction) {
            InsulinDirection.MORE -> {
                line(12f, 6.5f, 12f, 17.5f)
                line(6.5f, 12f, 17.5f, 12f)
            }

            InsulinDirection.LESS -> line(6.5f, 12f, 17.5f, 12f)

            InsulinDirection.NONE -> {
                line(7.5f, 9.5f, 16.5f, 9.5f)
                line(7.5f, 14.5f, 16.5f, 14.5f)
            }
        }
    }
}

/** What the sign means in words, for a screen reader. Exhaustive, so a new direction cannot go unspoken. */
private fun InsulinDirection.toDescription(): TextRef = when (this) {
    InsulinDirection.MORE -> UiStrings.insulin_now_adds
    InsulinDirection.LESS -> UiStrings.insulin_now_removes
    InsulinDirection.NONE -> UiStrings.insulin_now_no_change
}

/** The space between the temp basal and the SMB, a little less than after the icon. Also measured by `chipLinesWidth`. */
internal val INSULIN_NOW_SMB_GAP = 6.dp

/** The SMB a little bolder than the temp basal: it is insulin that went in. Also measured by `chipLinesWidth`. */
internal val INSULIN_NOW_SMB_WEIGHT = FontWeight.SemiBold

/** The sign's drawing: 24 units across, the circle and the glyph in them. */
private const val SIGN_UNITS = 24f
private const val CIRCLE_RADIUS = 11f
private const val GLYPH_WIDTH = 2.6f

/** The circle soft, and fainter still with the equals sign, which is nothing to look at. */
private const val CIRCLE_ALPHA = 0.24f
private const val QUIET_CIRCLE_ALPHA = 0.10f
private const val QUIET_GLYPH_ALPHA = 0.55f
