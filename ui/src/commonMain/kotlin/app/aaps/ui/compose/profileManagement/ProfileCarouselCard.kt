package app.aaps.ui.compose.profileManagement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.PS
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalDateUtil
import app.aaps.core.ui.compose.formatMinutesAsDuration
import app.aaps.core.ui.compose.navigation.icon
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import kotlinx.coroutines.delay

/**
 * Card displayed in the carousel for a single profile.
 */
@Composable
internal fun ProfileCarouselCard(
    profileName: String,
    basalSum: Double,
    isActive: Boolean,
    hasErrors: Boolean,
    pumpIncompatible: Boolean,
    activeProfileSwitch: EPS?,
    nextProfileName: String?,
    formatBasalSum: (Double) -> String,
    modifier: Modifier = Modifier,
    /** The switch in force when it has a duration, for the progress: the EPS has no duration. Null when permanent. */
    temporarySwitch: PS? = null
) {
    val dateUtil = LocalDateUtil.current
    // Check if active profile has modifications (percentage, timeshift, or duration)
    val isModified = activeProfileSwitch?.let { eps ->
        eps.originalPercentage != 100 || eps.originalTimeshift != 0L || temporarySwitch != null
    } ?: false

    // Calculate progress and remaining time for temporary profiles with auto-update
    val hasDuration = temporarySwitch != null
    var progress by remember { mutableFloatStateOf(0f) }
    var remainingMs by remember { mutableLongStateOf(0L) }

    // Auto-update progress every 30 seconds
    LaunchedEffect(isActive, temporarySwitch?.timestamp, temporarySwitch?.duration) {
        if (isActive && temporarySwitch != null) {
            while (true) {
                val now = dateUtil.now()
                val elapsed = now - temporarySwitch.timestamp
                val remaining = temporarySwitch.duration - elapsed
                progress = if (remaining > 0) {
                    (elapsed.toFloat() / temporarySwitch.duration.toFloat()).coerceIn(0f, 1f)
                } else 1f
                remainingMs = remaining.coerceAtLeast(0L)
                delay(30_000L) // Update every 30 seconds
            }
        } else {
            progress = 0f
            remainingMs = 0L
        }
    }

    val containerColor = when {
        hasErrors              -> MaterialTheme.colorScheme.errorContainer
        pumpIncompatible       -> MaterialTheme.colorScheme.tertiaryContainer
        isActive && isModified -> AapsTheme.generalColors.inProgress
        isActive               -> MaterialTheme.colorScheme.primaryContainer
        else                   -> MaterialTheme.colorScheme.surfaceVariant
    }

    val contentColor = when {
        hasErrors              -> MaterialTheme.colorScheme.onErrorContainer
        pumpIncompatible       -> MaterialTheme.colorScheme.onTertiaryContainer
        isActive && isModified -> AapsTheme.generalColors.onInProgress
        isActive               -> MaterialTheme.colorScheme.onPrimaryContainer
        else                   -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = modifier.fillMaxSize(),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isActive) 8.dp else 2.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Profile icon in top left corner
            Icon(
                imageVector = ElementType.PROFILE_MANAGEMENT.icon(),
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .size(24.dp),
                tint = contentColor.copy(alpha = 0.6f)
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                // Profile name. The card has a fixed height: the name takes what the other lines leave,
                // so with a large font it loses lines and the sum and the active state stay visible.
                Text(
                    text = profileName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f, fill = false)
                )

                Spacer(modifier = Modifier.height(4.dp))

                // Basal sum
                Text(
                    text = "∑ ${formatBasalSum(basalSum)}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = contentColor
                )

                // Error indicator (red, blocking) takes priority; otherwise a non-blocking amber
                // "won't run on this pump" hint — the profile is valid and syncs, but its basal
                // can't be delivered by the current pump.
                if (hasErrors) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(CoreUiStrings.invalid),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                } else if (pumpIncompatible) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(CoreUiStrings.profile_pump_incompatible_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Active indicator and percentage/timeshift
                if (isActive && !hasErrors && !pumpIncompatible) {
                    Spacer(modifier = Modifier.height(4.dp))

                    // Show "ACTIVE -> Next: profile" when there's a next profile, otherwise just "ACTIVE"
                    val activeText = if (hasDuration && nextProfileName != null) {
                        // Same "now → next" form as a scene that starts another one
                        stringResource(CoreUiStrings.scene_summary_with_chain, stringResource(UiStrings.active_profile_indicator), nextProfileName)
                    } else {
                        stringResource(UiStrings.active_profile_indicator)
                    }
                    Text(
                        text = activeText,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isModified) contentColor else AapsTheme.generalColors.activeInsulinText,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    // Percentage, timeshift and remaining time for active profile
                    activeProfileSwitch?.let { eps ->
                        val timeshiftHours = T.msecs(eps.originalTimeshift).hours().toInt()
                        val timeshift = stringResource(
                            CoreUiStrings.value_with_unit,
                            if (timeshiftHours > 0) "+$timeshiftHours" else "$timeshiftHours",
                            stringResource(InterfacesStrings.shorthour)
                        )
                        val percentage = stringResource(CoreUiStrings.units_format_percent, eps.originalPercentage)
                        val changes = when {
                            eps.originalPercentage != 100 && timeshiftHours != 0 -> stringResource(CoreUiStrings.value_with_unit, percentage, timeshift)
                            eps.originalPercentage != 100                        -> percentage
                            timeshiftHours != 0                                  -> timeshift
                            else                                                 -> ""
                        }
                        // Whole minutes, rounded down like the Overview chip, so both show the same number
                        val remainingText = if (remainingMs > 0L) formatMinutesAsDuration(T.msecs(remainingMs).mins().toInt()) else null
                        val details = when {
                            remainingText != null && changes.isNotEmpty() -> stringResource(CoreUiStrings.value_with_remaining_time, changes, remainingText)
                            remainingText != null                         -> remainingText
                            else                                          -> changes
                        }
                        if (details.isNotEmpty()) {
                            Text(
                                text = details,
                                style = MaterialTheme.typography.bodySmall,
                                color = contentColor
                            )
                        }
                    }
                }
            }

            // Progress indicator for temporary profiles at bottom
            if (isActive && hasDuration && progress < 1f) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .height(4.dp),
                    color = contentColor,
                    trackColor = contentColor.copy(alpha = 0.3f)
                )
            }
        }
    }
}
