package app.aaps.ui.compose.overview

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsCard
import app.aaps.core.ui.compose.LocalClientRole
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.dialogs.OkDialog
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.preference.PreferenceSheetContent
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.compose.statusLevelToColor
import app.aaps.core.ui.compose.statusLevelToDescription
import app.aaps.core.ui.compose.stringResource
import app.aaps.core.ui.compose.stringResourceOrNull
import app.aaps.ui.UiStrings
import app.aaps.ui.compose.overview.statusLights.StatusItem
import app.aaps.ui.compose.overview.statusLights.StatusSectionContent

/**
 * @see OverviewStatusSectionCollapsedPreview
 * @see OverviewStatusSectionExpandedPreview
 * @see OverviewStatusSectionCgmRowsPreview
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewStatusSection(
    sensorStatus: StatusItem?,
    insulinStatus: StatusItem?,
    cannulaStatus: StatusItem?,
    batteryStatus: StatusItem?,
    // Only set while a CGM source reports a warm-up, or a second sensor that warms up next to the one
    // in use. Null for every other source, so nothing changes for them.
    warmUpStatus: StatusItem? = null,
    secondSensorStatus: StatusItem? = null,
    // The second sensor is ready, so its row offers the Switch button. False until then, so the
    // button is missing rather than shown and refused.
    canPromoteSecondSensor: Boolean = false,
    // Switches the loop to the second sensor, after the user has confirmed it.
    onPromoteSecondSensor: () -> Unit = {},
    // Result of the last switch, shown in a dialog until the user closes it.
    promotionMessage: String? = null,
    onDismissPromotionMessage: () -> Unit = {},
    showFill: Boolean,
    showPumpBatteryChange: Boolean,
    // The pump driver opens its own patch change. Then the Patch row's button starts it, in place of the Fill dialog.
    showPatchChange: Boolean = false,
    // The status-row action buttons (fill / sensor insert / battery change) open mutating screens — hidden on an
    // unpaired client (null callback drops just the button; the status row's age/level stays visible). Same gate as nav/Manage/chips.
    commandsAllowed: Boolean = true,
    onNavigate: (NavigationRequest) -> Unit,
    statusLightsDef: PreferenceSubScreenDef,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOfNotNull(cannulaStatus, insulinStatus, sensorStatus, warmUpStatus, secondSensorStatus, batteryStatus)
    if (items.isEmpty()) return
    val compactItems = items.filter { it.compactAge || (it.compactLevel && it.level != null) }

    var showSettingsSheet by rememberSaveable { mutableStateOf(false) }
    var showPromoteDialog by rememberSaveable { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    AapsCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (expanded) {
                    Text(
                        text = stringResource(CoreUiStrings.status),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onExpandedChange(false) }
                    )
                    IconButton(
                        onClick = { showSettingsSheet = true },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = stringResource(UiStrings.status_lights_settings),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Icon(
                        imageVector = Icons.Filled.ExpandLess,
                        contentDescription = stringResource(CoreUiStrings.collapse),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { onExpandedChange(false) }
                    )
                } else {
                    // The ages are short, so all of them fit on one line on most screens. The line
                    // wraps where they do not.
                    CompactStatusItems(
                        items = compactItems,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onExpandedChange(true) }
                    )
                    Icon(
                        imageVector = Icons.Filled.ExpandMore,
                        contentDescription = stringResource(CoreUiStrings.expand),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { onExpandedChange(true) }
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Each button also needs this phone's role to allow what it opens (the master would refuse it).
                    val role = LocalClientRole.current
                    StatusSectionContent(
                        sensorStatus = sensorStatus,
                        insulinStatus = insulinStatus,
                        cannulaStatus = cannulaStatus,
                        batteryStatus = batteryStatus,
                        warmUpStatus = warmUpStatus,
                        secondSensorStatus = secondSensorStatus,
                        onSensorInsertClick = if (commandsAllowed && role.allows(ElementType.SENSOR_INSERT.role)) {
                            { onNavigate(NavigationRequest.Element(ElementType.SENSOR_INSERT)) }
                        } else null,
                        onFillClick = if (showPatchChange && commandsAllowed && role.allows(ElementType.PATCH_CHANGE.role)) {
                            { onNavigate(NavigationRequest.Element(ElementType.PATCH_CHANGE)) }
                        } else if (showFill && commandsAllowed && role.allows(ElementType.CANNULA_CHANGE.role)) {
                            { onNavigate(NavigationRequest.Element(ElementType.CANNULA_CHANGE)) }
                        } else null,
                        onInsulinChangeClick = if (showFill && commandsAllowed && role.allows(ElementType.FILL.role)) {
                            { onNavigate(NavigationRequest.Element(ElementType.FILL)) }
                        } else null,
                        onBatteryChangeClick = if (showPumpBatteryChange && commandsAllowed && role.allows(ElementType.BATTERY_CHANGE.role)) {
                            { onNavigate(NavigationRequest.Element(ElementType.BATTERY_CHANGE)) }
                        } else null,
                        onPromoteSecondSensorClick = if (canPromoteSecondSensor && commandsAllowed) {
                            { showPromoteDialog = true }
                        } else null
                    )
                }
            }
        }
    }

    // The switch changes where the loop gets its glucose from, so it is confirmed first. The result is
    // shown in a dialog and not in a message that goes away by itself: a refusal has a reason to read.
    if (showPromoteDialog) {
        OkCancelDialog(
            title = stringResource(UiStrings.overview_second_sensor_label),
            message = stringResource(UiStrings.overview_second_sensor_switch_confirm),
            onConfirm = {
                showPromoteDialog = false
                // Called even if the sensor stopped being ready while the dialog was open: the source
                // checks its own rules again, and a refusal is then shown with its reason.
                onPromoteSecondSensor()
            },
            onDismiss = { showPromoteDialog = false }
        )
    }

    promotionMessage?.let { message ->
        OkDialog(
            title = stringResource(UiStrings.overview_second_sensor_label),
            message = message,
            onDismiss = onDismissPromotionMessage
        )
    }

    if (showSettingsSheet) {
        StatusLightsSettingsBottomSheet(
            settingsDef = statusLightsDef,
            onDismiss = { showSettingsSheet = false },
            sheetState = sheetState
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatusLightsSettingsBottomSheet(
    settingsDef: PreferenceSubScreenDef,
    onDismiss: () -> Unit,
    sheetState: SheetState
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        StatusLightsSettingsContent(settingsDef = settingsDef)
    }
}

@Composable
internal fun StatusLightsSettingsContent(settingsDef: PreferenceSubScreenDef) {
    // Multiple group subscreens → one expandable card each (collapsed by default), matching the
    // main Settings screen's look. Shared renderer; groups are the SSOT in BuiltInSearchables.
    // It scrolls itself, so the title goes in its header rather than a scrolling column around it.
    PreferenceSheetContent(
        settingsDef = settingsDef,
        modifier = Modifier.padding(bottom = 24.dp),
        header = {
            Text(
                text = stringResource(CoreUiStrings.statuslights),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
            )
        }
    )
}

@Composable
private fun CompactStatusItems(items: List<StatusItem>, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        items.forEach { item ->
            CompactStatusItem(item = item)
        }
    }
}

@Composable
private fun CompactStatusItem(item: StatusItem) {
    val showAge = item.compactAge
    val showLevel = item.compactLevel && item.level != null
    if (!showAge && !showLevel) return

    val ageColor = statusLevelToColor(item.ageStatus)
    val levelColor = if (item.level != null) statusLevelToColor(item.levelStatus) else ageColor

    // Severity is carried only by the colour of the spans inside the text below, so an overdue
    // cannula or a nearly empty reservoir looked urgent and read as ordinary. This chip shows two
    // values at once, so it speaks the worse of the two - saying both would be a mouthful on a chip
    // whose whole job is to be glanceable.
    val worstStatus = when {
        item.ageStatus == StatusLevel.CRITICAL ||
            (showLevel && item.levelStatus == StatusLevel.CRITICAL) -> StatusLevel.CRITICAL

        item.ageStatus == StatusLevel.WARNING ||
            (showLevel && item.levelStatus == StatusLevel.WARNING)  -> StatusLevel.WARNING

        else                                                        -> StatusLevel.NORMAL
    }
    val severity = stringResourceOrNull(statusLevelToDescription(worstStatus))

    Row(
        verticalAlignment = Alignment.CenterVertically,
        // Merged so the icon's name, the values and the severity are one item. The description adds
        // only the severity, because on a merging node it sits before the children rather than
        // replacing them: "Critical, Cannula, 3d5h 50%".
        modifier = if (severity != null) {
            Modifier.semantics(mergeDescendants = true) { contentDescription = severity }
        } else {
            Modifier.semantics(mergeDescendants = true) { }
        }
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = item.label,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(2.dp))
        Text(
            text = buildAnnotatedString {
                if (showAge) {
                    withStyle(SpanStyle(color = ageColor)) {
                        append(item.compactText ?: item.age)
                    }
                }
                if (showLevel) {
                    withStyle(SpanStyle(color = levelColor)) {
                        if (showAge) append(" ")
                        append(item.level)
                    }
                }
            },
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
