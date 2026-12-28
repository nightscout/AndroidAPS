package app.aaps.ui.compose.overview.chips

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.GeneralColors
import app.aaps.core.ui.compose.LocalAapsScale
import app.aaps.core.ui.compose.icons.IcTarget
import app.aaps.core.ui.compose.icons.IcTtActivity
import app.aaps.core.ui.compose.icons.IcTtEatingSoon
import app.aaps.core.ui.compose.icons.IcTtHypo
import app.aaps.core.ui.compose.icons.IcTtManual
import app.aaps.core.ui.compose.navigation.label
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.ui.compose.stringResourceOrNull
import app.aaps.core.ui.compose.ttReasonColor
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.main.TempTargetChipState

/**
 * @see TempTargetChipActivePreview
 * @see TempTargetChipNonePreview
 */
@Composable
fun TempTargetChip(
    targetText: String,
    state: TempTargetChipState,
    progress: Float,
    reason: TT.Reason?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val iconColor = tempTargetIconColor(state, reason, AapsTheme.generalColors, neutral = MaterialTheme.colorScheme.onSurfaceVariant)
    val textColor = MaterialTheme.colorScheme.onSurfaceVariant
    // No fill: the icon colour tells a temp target and an adjusted target apart, and a temp target with
    // an end gets a shade for the time passed, see chipShade
    val haptic = LocalHapticFeedback.current

    // Why a temp target is running was carried only by which of the four icons was drawn, so
    // "eating soon" and "hypo" - which mean very different things - were announced identically.
    // Mirrors the wording TranslatorImpl already uses for the same enum, so nothing new to translate.
    // With no temp target the chip shows the profile target, and a target the loop has adjusted
    // differs only by colour - both read as "Temp target 5.5", the same as a real temp target.
    val reasonState = when (state) {
        TempTargetChipState.Active   -> stringResourceOrNull(reason.toDescription())
        TempTargetChipState.Adjusted -> stringResource(UiStrings.a11y_tt_adjusted)
        TempTargetChipState.None     -> stringResource(UiStrings.a11y_tt_none)
    }
    // No 48 dp minimum for the clickable Surface: with a least height instead of a fixed one it would
    // make the chip, and the rows beside BG, taller (same guard as the other chips)
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Surface(
            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() },
            enabled = enabled,
            shape = RoundedCornerShape(AapsSpacing.chipCornerRadius),
            color = Color.Transparent,
            modifier = modifier
                // A least height, not a fixed one: with a large font one line is taller than the chip
                .heightIn(min = AapsSpacing.chipHeight * LocalAapsScale.current)
                .then(
                    if (reasonState != null) Modifier.semantics { stateDescription = reasonState }
                    else Modifier
                )
        ) {
            // As wide as its content, so the temp basal can sit in the middle of the row beside it
            Box(modifier = Modifier.width(IntrinsicSize.Max).chipShade(progress), contentAlignment = Alignment.CenterStart) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = AapsSpacing.medium, vertical = AapsSpacing.small)
                ) {
                    Icon(
                        imageVector = tempTargetIcon(state, reason),
                        contentDescription = stringResourceOrNull(ElementType.TEMP_TARGET_MANAGEMENT.label()),
                        tint = iconColor,
                        modifier = Modifier.size(AapsSpacing.chipIconSize)
                    )
                    // One line, like the profile chip beside BG.
                    Text(
                        text = targetText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .padding(start = AapsSpacing.medium)
                    )
                }
            }
        }
    }
}

/**
 * The colour of the temp target icon: the reason's colour for a temp target, the adjusted colour for a target the loop
 * changed, else [neutral]. With the colour set as a parameter, so the AAPS widget uses the same rule.
 */
internal fun tempTargetIconColor(state: TempTargetChipState, reason: TT.Reason?, colors: GeneralColors, neutral: Color): Color = when (state) {
    TempTargetChipState.Active   -> reason.ttReasonColor(colors)
    TempTargetChipState.Adjusted -> colors.adjusted
    TempTargetChipState.None     -> neutral
}

/**
 * The temp target icon. With no temp target the chip shows the profile target, which is not a manual target, so
 * it gets the plain target and not the one with the pencil (#5336).
 */
internal fun tempTargetIcon(state: TempTargetChipState, reason: TT.Reason?): ImageVector =
    if (state == TempTargetChipState.Active) reason.toIcon() else IcTarget

/**
 * Why the temp target is running, in words. Same wording as `TranslatorImpl.translate(TT.Reason?)`,
 * which cannot be used here because it needs an injected Translator and this is a leaf composable.
 * Null for no reason at all, so nothing is announced rather than a bare "unknown".
 */
internal fun TT.Reason?.toDescription(): TextRef? = when (this) {
    TT.Reason.CUSTOM       -> CoreUiStrings.custom
    TT.Reason.HYPOGLYCEMIA -> CoreUiStrings.hypo
    TT.Reason.EATING_SOON  -> CoreUiStrings.eatingsoon
    TT.Reason.ACTIVITY     -> CoreUiStrings.activity
    TT.Reason.AUTOMATION   -> CoreUiStrings.automation
    TT.Reason.WEAR         -> CoreUiStrings.wear
    null                   -> null
}

private fun TT.Reason?.toIcon(): ImageVector = when (this) {
    TT.Reason.EATING_SOON  -> IcTtEatingSoon
    TT.Reason.ACTIVITY     -> IcTtActivity
    TT.Reason.HYPOGLYCEMIA -> IcTtHypo
    else                   -> IcTtManual // Custom, Automation, Wear, null
}
