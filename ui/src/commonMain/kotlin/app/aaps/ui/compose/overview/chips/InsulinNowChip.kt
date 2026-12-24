package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
 * The icon is a small IOB area with an arrow next to it. The direction comes from the insulin required of the last
 * loop run, not from the temp basal (see [insulinDirection]). AAPS counts IOB against the profile basal, so the
 * icon shows the direction in which the loop moves IOB:
 * - The loop adds insulin: the area rises and the arrow points up.
 * - The loop removes insulin: the area falls and the arrow points down.
 * - No change: the area is flat, an equals sign replaces the arrow, and the icon is faint.
 *
 * Thus the usual SMB with a temp basal of 0 % shows "0% +0.4 U" after the up arrow. The loop adds insulin by SMB,
 * not by the basal. The filled area makes the arrow different from the BG trend arrow.
 *
 * Earlier versions: a syringe with a small arrow badge, which was too small to see on a phone. Before that, a plus
 * or a minus in a circle, which showed the direction but not of what.
 *
 * The icon and the SMB use the colour of the IOB graph, so the full chip has one colour.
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
    val color = AapsTheme.generalColors.iobPrediction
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
                Icon(
                    imageVector = direction.icon(),
                    contentDescription = tempBasal,
                    tint = if (direction == InsulinDirection.NONE) color.copy(alpha = QUIET_ALPHA) else color,
                    modifier = Modifier.size(AapsSpacing.chipIconSize)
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
                        color = color,
                        maxLines = 1,
                        modifier = Modifier.padding(start = INSULIN_NOW_SMB_GAP)
                    )
                }
            }
        }
    }
}

/** What the icon means in words, for a screen reader. Exhaustive, so a new direction cannot go unspoken. */
internal fun InsulinDirection.toDescription(): TextRef = when (this) {
    InsulinDirection.MORE -> UiStrings.insulin_now_adds
    InsulinDirection.LESS -> UiStrings.insulin_now_removes
    InsulinDirection.NONE -> UiStrings.insulin_now_no_change
}

internal fun InsulinDirection.icon(): ImageVector = when (this) {
    InsulinDirection.MORE -> IobUp
    InsulinDirection.LESS -> IobDown
    InsulinDirection.NONE -> IobSteady
}

/**
 * Builds one icon in 24 units: a small IOB area on the left and the arrow on the right, both on the same base line.
 * The shapes have a fill, and the chip sets its colour.
 */
private fun iobIcon(name: String, shapes: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .path(fill = SolidColor(Color.Black), pathBuilder = shapes)
        .build()

/** The area rises to the right and the arrow points up. */
private val IobUp: ImageVector by lazy {
    iobIcon("IobUp") {
        moveTo(2f, 21f)
        lineTo(2f, 17f)
        curveTo(4.5f, 17f, 6.5f, 15f, 8.5f, 13.5f)
        curveTo(10f, 12.4f, 11.5f, 12f, 13f, 12f)
        lineTo(13f, 21f)
        close()
        moveTo(18.5f, 3f)
        lineTo(23f, 9f)
        lineTo(20f, 9f)
        lineTo(20f, 21f)
        lineTo(17f, 21f)
        lineTo(17f, 9f)
        lineTo(14f, 9f)
        close()
    }
}

/** The area falls to the right and the arrow points down. */
private val IobDown: ImageVector by lazy {
    iobIcon("IobDown") {
        moveTo(2f, 21f)
        lineTo(2f, 12f)
        curveTo(3.5f, 12f, 5f, 12.4f, 6.5f, 13.5f)
        curveTo(8.5f, 15f, 10.5f, 17f, 13f, 17f)
        lineTo(13f, 21f)
        close()
        moveTo(18.5f, 21f)
        lineTo(23f, 15f)
        lineTo(20f, 15f)
        lineTo(20f, 3f)
        lineTo(17f, 3f)
        lineTo(17f, 15f)
        lineTo(14f, 15f)
        close()
    }
}

/** The area is flat and an equals sign replaces the arrow. */
private val IobSteady: ImageVector by lazy {
    iobIcon("IobSteady") {
        moveTo(2f, 21f)
        lineTo(2f, 15f)
        lineTo(13f, 15f)
        lineTo(13f, 21f)
        close()
        equalsBar(top = 11f)
        equalsBar(top = 16f)
    }
}

/** One bar of the equals sign: 8 units long, 2.6 units high, with round ends. */
private fun PathBuilder.equalsBar(top: Float) {
    val radius = 1.3f
    moveTo(15f + radius, top)
    lineTo(23f - radius, top)
    arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 23f - radius, y1 = top + 2 * radius)
    lineTo(15f + radius, top + 2 * radius)
    arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 15f + radius, y1 = top)
    close()
}

/** The space between the temp basal and the SMB, a little less than after the icon. Also measured by `chipLinesWidth`. */
internal val INSULIN_NOW_SMB_GAP = 6.dp

/** The SMB a little bolder than the temp basal: it is insulin that went in. Also measured by `chipLinesWidth`. */
internal val INSULIN_NOW_SMB_WEIGHT = FontWeight.SemiBold

/** The alpha of the icon when there is no change. A faint icon shows that there is nothing to look at. */
internal const val QUIET_ALPHA = 0.55f
