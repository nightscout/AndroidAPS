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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.rememberVectorPainter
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
import app.aaps.core.ui.compose.icons.IcBolus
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
 * What the loop does with insulin now: an icon, the temp basal running and the SMB the last loop run gave.
 *
 * The icon comes from the last loop run's insulin required, not from the temp basal: a syringe with a small
 * arrow up when the loop wants more insulin, down when it wants less, and a faint syringe with no arrow when it
 * wants no change. So the common SMB with a temp basal of 0 % reads "0% +0.4 U" after a syringe with the arrow
 * up: the loop adds insulin, by SMB and not by the basal. The arrow sits on the syringe, so it reads as more or
 * less insulin and not as the BG trend or the sensitivity, which use arrows too. Plus and minus in a circle,
 * used before, said adding and removing but not of what.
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
                InsulinIcon(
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
 * The syringe in the temp basal colour, with a small arrow in a round badge at its free top right corner: up when
 * the loop adds insulin, down when it removes it. With no change the syringe is faint and has no badge. Drawn in
 * 24 units, the size of a chip icon.
 */
@Composable
private fun InsulinIcon(direction: InsulinDirection, color: Color, modifier: Modifier) {
    val syringe = rememberVectorPainter(IcBolus)
    val arrow = remember(direction) { if (direction == InsulinDirection.NONE) null else badgeArrow(down = direction == InsulinDirection.LESS) }
    // The arrow dark on a light badge, light on a dark one
    val arrowColor = if (color.luminance() > 0.5f) Color.Black else Color.White
    // Offscreen, so the gap around the badge can clear the syringe under it, whatever the background is
    Canvas(modifier = modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        with(syringe) { draw(size, alpha = if (arrow == null) QUIET_ALPHA else 1f, colorFilter = ColorFilter.tint(color)) }
        if (arrow == null) return@Canvas
        val unit = size.minDimension / ICON_UNITS
        val badge = Offset(BADGE_X * unit, BADGE_Y * unit)
        drawCircle(color = Color.Black, radius = (BADGE_RADIUS + BADGE_GAP) * unit, center = badge, blendMode = BlendMode.Clear)
        drawCircle(color = color, radius = BADGE_RADIUS * unit, center = badge)
        translate(badge.x, badge.y) {
            scale(unit, pivot = Offset.Zero) { drawPath(arrow, arrowColor) }
        }
    }
}

/** The badge's arrow around the badge centre, in 24 units: 6 high, the head 5.2 wide, the shaft 1.8 wide. */
private fun badgeArrow(down: Boolean): Path {
    val y = if (down) -1f else 1f
    return Path().apply {
        moveTo(0f, -3f * y)
        lineTo(-2.6f, -0.2f * y)
        lineTo(-0.9f, -0.2f * y)
        lineTo(-0.9f, 3f * y)
        lineTo(0.9f, 3f * y)
        lineTo(0.9f, -0.2f * y)
        lineTo(2.6f, -0.2f * y)
        close()
    }
}

/** What the icon means in words, for a screen reader. Exhaustive, so a new direction cannot go unspoken. */
private fun InsulinDirection.toDescription(): TextRef = when (this) {
    InsulinDirection.MORE -> UiStrings.insulin_now_adds
    InsulinDirection.LESS -> UiStrings.insulin_now_removes
    InsulinDirection.NONE -> UiStrings.insulin_now_no_change
}

/** The space between the temp basal and the SMB, a little less than after the icon. Also measured by `chipLinesWidth`. */
internal val INSULIN_NOW_SMB_GAP = 6.dp

/** The SMB a little bolder than the temp basal: it is insulin that went in. Also measured by `chipLinesWidth`. */
internal val INSULIN_NOW_SMB_WEIGHT = FontWeight.SemiBold

/** The icon's drawing: 24 units across, as the syringe, and the badge in the corner the syringe leaves free. */
private const val ICON_UNITS = 24f
private const val BADGE_X = 18.8f
private const val BADGE_Y = 5.2f
private const val BADGE_RADIUS = 5f

/** The empty ring between the badge and the syringe, so the two do not run into each other. */
private const val BADGE_GAP = 1.1f

/** The syringe faint with no change, which is nothing to look at. */
private const val QUIET_ALPHA = 0.55f
