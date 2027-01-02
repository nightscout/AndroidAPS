package app.aaps.pump.tandem.mobi.ui.actions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.tandem.common.test.PreviewAAPSLogger
import app.aaps.pump.tandem.common.test.PreviewResourceHelper
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.driver.LocalTandemDataStore
import app.aaps.pump.tandem.mobi.ui.util.DottedDivider
import app.aaps.pump.tandem.mobi.ui.util.Line2
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpGlobalsRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpGlobalsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpGlobalsResponse.AnnunciationEnum

import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableIntStateOf
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.preference.PreviewPreferences
import app.aaps.pump.tandem.common.keys.TandemIntNonPreferenceKey
import com.jwoglom.pumpx2.pump.messages.request.control.SetPumpAlertSnoozeRequest

import com.jwoglom.pumpx2.pump.messages.request.control.SetPumpSoundsRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetPumpSoundsRequest.ChangeBitmask


@Composable
fun SoundConfiguration(innerPadding: PaddingValues = PaddingValues(),
                       sendPumpCommands: (List<Message>) -> Boolean,
                       aapsLogger: AAPSLogger,
                       preferences: Preferences,
                       resourceHelper: ResourceHelper
             ) {

    val pumpGlobalsResponse by LocalTandemDataStore.current
        .pumpGlobalResponse
        .observeAsState()

    val setPumpSoundsResponse by LocalTandemDataStore.current
        .setPumpSoundsResponse
        .observeAsState()

    val setPumpAlertSnoozeResponse by LocalTandemDataStore.current
        .setPumpAlertSnoozeResponse
        .observeAsState()

    var savePending by remember { mutableStateOf(false) }
    var originalSettings by remember { mutableStateOf<SoundSettings?>(null) }
    var soundSettings by remember { mutableStateOf<SoundSettings?>(null) }
    var originalSnooze by remember { mutableIntStateOf( preferences.getIfExists(TandemIntNonPreferenceKey.AlertSnooze) ?: -1  ) }
    var snoozeEnabled by remember { mutableStateOf(originalSnooze > 0) }
    var snoozeDuration by remember { mutableIntStateOf(if (originalSnooze == 20) 20 else 10) }
    var snoozeEdited by remember { mutableStateOf(false) }
    var snoozeSavePending by remember { mutableStateOf(false) }

    val hasSoundChanges = soundSettings != null && soundSettings != originalSettings
    val updatedSnooze = if (snoozeEnabled) snoozeDuration else 0
    val hasSnoozeChanges = snoozeEdited && updatedSnooze != originalSnooze
    val hasChanges = hasSoundChanges || hasSnoozeChanges
    val isSavePending = savePending || snoozeSavePending


    LaunchedEffect(Unit) {
        aapsLogger.info(LTag.PUMPCOMM, "Get PumpGlobalsRequest on Start")
        sendPumpCommands(listOf(PumpGlobalsRequest()))
    }


    LaunchedEffect(pumpGlobalsResponse) {
        pumpGlobalsResponse?.let { response ->

            aapsLogger.error(LTag.PUMPCOMM, "Pump Globals Response: $response")

            val settings = response.toSoundSettings()

            if (settings == null) {
                aapsLogger.error(LTag.PUMPCOMM, "Invalid pump sound settings")
            } else {
                originalSettings = settings
                soundSettings = settings
                savePending = false
            }
        }
    }


    LaunchedEffect(setPumpSoundsResponse) {
        if (savePending && setPumpSoundsResponse?.isStatusOK == false) {
            savePending = false
        }
    }


    LaunchedEffect(setPumpAlertSnoozeResponse) {
        val response = setPumpAlertSnoozeResponse

        if (snoozeSavePending && response != null) {
            if (response.isStatusOK) {

                originalSnooze = preferences.getIfExists(
                    TandemIntNonPreferenceKey.AlertSnooze
                ) ?: -1

                // originalSnooze = preferences.get(
                //     TandemIntNonPreferenceKey.AlertSnooze
                // )

                snoozeEnabled = originalSnooze > 0

                if (originalSnooze > 0) {
                    snoozeDuration = originalSnooze
                }

                snoozeEdited = false
            }

            snoozeSavePending = false
        }
    }


    // LazyColumn(
    //     contentPadding = innerPadding,
    //     verticalArrangement = Arrangement.spacedBy(0.dp),
    //     modifier = Modifier
    //         .fillMaxSize()
    //         .padding(horizontal = 0.dp),
    //     content = {
    //
    //         item {
    //             SoundConfigurationRow(
    //                 label = resourceHelper.gs(R.string.sc_type_general),
    //                 value = soundSettings?.general,
    //                 onValueChange = { newValue ->
    //                     soundSettings = soundSettings?.copy(general = newValue)
    //                 }
    //             )
    //         }
    //
    //         item {
    //             SoundConfigurationRow(
    //                 label = resourceHelper.gs(R.string.sc_type_quick_bolus),
    //                 value = soundSettings?.quickBolus,
    //                 onValueChange = { newValue ->
    //                     soundSettings = soundSettings?.copy(quickBolus = newValue)
    //                 }
    //             )
    //         }
    //
    //         item {
    //             SoundConfigurationRow(
    //                 label = resourceHelper.gs(R.string.sc_type_reminder),
    //                 value = soundSettings?.reminder,
    //                 onValueChange = { newValue ->
    //                     soundSettings = soundSettings?.copy(reminder = newValue)
    //                 }
    //             )
    //         }
    //
    //         item {
    //             SoundConfigurationRow(
    //                 label = resourceHelper.gs(R.string.sc_type_alert),
    //                 value = soundSettings?.alert,
    //                 onValueChange = { newValue ->
    //                     soundSettings = soundSettings?.copy(alert = newValue)
    //                 }
    //             )
    //         }
    //
    //         item {
    //             SoundConfigurationRow(
    //                 label = resourceHelper.gs(R.string.sc_type_alarm),
    //                 value = soundSettings?.alarm,
    //                 onValueChange = { newValue ->
    //                     soundSettings = soundSettings?.copy(alarm = newValue)
    //                 }
    //             )
    //         }
    //
    //         item {
    //             Line2(text2 = "\n")
    //         }
    //
    //
    //         item {
    //             Row(
    //                 modifier = Modifier
    //                     .fillMaxWidth()
    //                     .padding(horizontal = 16.dp, vertical = 8.dp),
    //                 verticalAlignment = Alignment.CenterVertically
    //             ) {
    //                 Column(modifier = Modifier.weight(1f)) {
    //                     Text("Alert Snooze", fontSize = 18.sp)
    //
    //                     Text(
    //                         "Allow snoozing alert via triple-press on pump button",
    //                         fontSize = 12.sp
    //                     )
    //                 }
    //
    //                 Switch(
    //                     checked = snoozeEnabled,
    //                     enabled = !isSavePending,
    //                     onCheckedChange = {
    //                         snoozeEnabled = it
    //                         snoozeEdited = true
    //                     }
    //                 )
    //             }
    //         }
    //
    //
    //         item {
    //             var expanded by remember {
    //                 mutableStateOf(false)
    //             }
    //
    //             Row(
    //                 modifier = Modifier
    //                     .fillMaxWidth()
    //                     .padding(horizontal = 16.dp, vertical = 8.dp),
    //                 verticalAlignment = Alignment.CenterVertically
    //             ) {
    //                 Text(
    //                     text = "Snooze Duration",
    //                     fontSize = 18.sp,
    //                     modifier = Modifier.weight(1f)
    //                 )
    //
    //                 Box {
    //                     Text(
    //                         text = "$snoozeDuration min",
    //                         fontSize = 18.sp,
    //                         modifier = Modifier.clickable(
    //                             enabled = snoozeEnabled && !isSavePending
    //                         ) {
    //                             expanded = true
    //                         },
    //                         color = if (snoozeEnabled) {
    //                             MaterialTheme.colorScheme.onSurface
    //                         } else {
    //                             Color.Gray
    //                         }
    //                     )
    //
    //                     DropdownMenu(
    //                         expanded = expanded,
    //                         onDismissRequest = { expanded = false }
    //                     ) {
    //                         listOf(10, 20).forEach { duration ->
    //                             DropdownMenuItem(
    //                                 text = { Text("$duration min") },
    //                                 onClick = {
    //                                     snoozeDuration = duration
    //                                     snoozeEdited = true
    //                                     expanded = false
    //                                 }
    //                             )
    //                         }
    //                     }
    //                 }
    //             }
    //         }
    //
    //
    //         item {
    //             Text(
    //                 text = if (originalSnooze == -1) {
    //                     "Current pump snooze configuration is unknown."
    //                 } else {
    //                     "Showing last saved snooze configuration. " +
    //                         "Current pump settings cannot be read."
    //                 },
    //                 fontSize = 12.sp,
    //                 color = Color.Gray,
    //                 modifier = Modifier.padding(horizontal = 16.dp)
    //             )
    //         }
    //
    //
    //         // item {
    //         //     Spacer(modifier = Modifier.height(25.dp))
    //         //
    //         //     Button(
    //         //         enabled = hasChanges && !isSavePending,
    //         //         onClick = {
    //         //             if (hasSoundChanges) {
    //         //                 val original = originalSettings
    //         //                 val updated = soundSettings
    //         //
    //         //                 if (original != null && updated != null) {
    //         //                     val request = buildSetPumpSoundsRequest(
    //         //                         original,
    //         //                         updated,
    //         //                         originalCgmAlertA = 0,
    //         //                         originalCgmAlertB = 0
    //         //                     )
    //         //
    //         //                     request?.let {
    //         //                         savePending = sendPumpCommands(listOf(it))
    //         //                     }
    //         //                 }
    //         //             }
    //         //
    //         //             if (hasSnoozeChanges) {
    //         //                 val request = SetPumpAlertSnoozeRequest(
    //         //                     snoozeEnabled,
    //         //                     updatedSnooze
    //         //                 )
    //         //
    //         //                 snoozeSavePending = sendPumpCommands(listOf(request))
    //         //             }
    //         //         }
    //         //     ) {
    //         //         Text(resourceHelper.gs(R.string.sr_save))
    //         //     }
    //         // }
    //         //
    //         //
    //
    //
    //
    //     }
    // )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
    ) {
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(0.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {

            item {
                SoundConfigurationRow(
                    label = resourceHelper.gs(R.string.sc_type_general),
                    value = soundSettings?.general,
                    onValueChange = { newValue ->
                        soundSettings = soundSettings?.copy(general = newValue)
                    }
                )
            }

            item {
                SoundConfigurationRow(
                    label = resourceHelper.gs(R.string.sc_type_quick_bolus),
                    value = soundSettings?.quickBolus,
                    onValueChange = { newValue ->
                        soundSettings = soundSettings?.copy(quickBolus = newValue)
                    }
                )
            }

            item {
                SoundConfigurationRow(
                    label = resourceHelper.gs(R.string.sc_type_reminder),
                    value = soundSettings?.reminder,
                    onValueChange = { newValue ->
                        soundSettings = soundSettings?.copy(reminder = newValue)
                    }
                )
            }

            item {
                SoundConfigurationRow(
                    label = resourceHelper.gs(R.string.sc_type_alert),
                    value = soundSettings?.alert,
                    onValueChange = { newValue ->
                        soundSettings = soundSettings?.copy(alert = newValue)
                    }
                )
            }

            item {
                SoundConfigurationRow(
                    label = resourceHelper.gs(R.string.sc_type_alarm),
                    value = soundSettings?.alarm,
                    onValueChange = { newValue ->
                        soundSettings = soundSettings?.copy(alarm = newValue)
                    }
                )
            }

            item {
                Line2(text2 = "\n")
            }


            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(resourceHelper.gs(R.string.sc_alert_snooze), fontSize = 18.sp)
                        Text(resourceHelper.gs(R.string.sc_alert_snooze_desc), fontSize = 12.sp)
                    }

                    Switch(
                        checked = snoozeEnabled,
                        enabled = !isSavePending,
                        onCheckedChange = {
                            snoozeEnabled = it
                            snoozeEdited = true
                        }
                    )
                }
            }


            item {
                var expanded by remember {
                    mutableStateOf(false)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = resourceHelper.gs(R.string.sc_snooze_duration),
                        fontSize = 18.sp,
                        modifier = Modifier.weight(1f)
                    )

                    Box {
                        Text(
                            text = resourceHelper.gs(R.string.sc_duration_min, snoozeDuration),
                            fontSize = 18.sp,
                            modifier = Modifier.clickable(
                                enabled = snoozeEnabled && !isSavePending
                            ) {
                                expanded = true
                            },
                            color = if (snoozeEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                Color.Gray
                            }
                        )

                        DropdownMenu(
                            expanded = expanded,
                            onDismissRequest = { expanded = false }
                        ) {
                            listOf(10, 20).forEach { duration ->
                                DropdownMenuItem(
                                    text = { Text(resourceHelper.gs(R.string.sc_duration_min, duration)) },
                                    onClick = {
                                        snoozeDuration = duration
                                        snoozeEdited = true
                                        expanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            }


            item {
                Text(
                    text = if (originalSnooze == -1) {
                        resourceHelper.gs(R.string.sc_config_unknown)
                    } else {
                        resourceHelper.gs(R.string.sc_showing_last_saved)
                    },
                    fontSize = 12.sp,
                    color = Color.Gray,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }


        Button(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            enabled = hasChanges && !isSavePending,
            onClick = {

                    if (hasSoundChanges) {
                        val original = originalSettings
                        val updated = soundSettings

                        if (original != null && updated != null) {
                            val request = buildSetPumpSoundsRequest(
                                original,
                                updated
                            )

                            request?.let {
                                savePending = sendPumpCommands(listOf(it))
                            }
                        }
                    }

                    if (hasSnoozeChanges) {
                        val request = SetPumpAlertSnoozeRequest(
                            snoozeEnabled,
                            updatedSnooze
                        )

                        snoozeSavePending = sendPumpCommands(listOf(request))
                    }

            }
        ) {
            Text(resourceHelper.gs(R.string.sr_save))
        }
    }

}


private fun buildSetPumpSoundsRequest(
    original: SoundSettings,
    updated: SoundSettings
): SetPumpSoundsRequest? {
    val changes = mutableListOf<ChangeBitmask>()

    if (original.general != updated.general)
        changes.add(ChangeBitmask.GENERAL)

    if (original.quickBolus != updated.quickBolus)
        changes.add(ChangeBitmask.QUICK_BOLUS)

    if (original.reminder != updated.reminder)
        changes.add(ChangeBitmask.REMINDER)

    if (original.alert != updated.alert)
        changes.add(ChangeBitmask.ALERT)

    if (original.alarm != updated.alarm)
        changes.add(ChangeBitmask.ALARM)

    if (changes.isEmpty()) return null

    return SetPumpSoundsRequest(
        updated.quickBolus.id(),
        updated.general.id(),
        updated.reminder.id(),
        updated.alert.id(),
        updated.alarm.id(),
        0,
        0,
        ChangeBitmask.toBitmask(*changes.toTypedArray())
    )
}


@Composable
fun SoundConfigurationRow(
    label: String,
    value: AnnunciationEnum?,
    onValueChange: (AnnunciationEnum) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .padding(horizontal = 20.dp)
            .then(modifier),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, fontSize = 18.sp)

        Box {
            Text(
                text = value?.name?.replace("_", " ") ?: "Loading...",
                modifier = Modifier.clickable(enabled = value != null) {
                    expanded = true
                },
                fontSize = 18.sp
            )

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                AnnunciationEnum.values().forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(option.name.replace("_", " "))
                        },
                        onClick = {
                            onValueChange(option)
                            expanded = false
                        }
                    )
                }
            }
        }
    }

    DottedDivider(dotRadius = 1.dp, spaceBetween = 6.dp)
}

data class SoundSettings(
    val general: AnnunciationEnum,
    val quickBolus: AnnunciationEnum,
    val reminder: AnnunciationEnum,
    val alert: AnnunciationEnum,
    val alarm: AnnunciationEnum,
)


fun PumpGlobalsResponse.toSoundSettings(): SoundSettings? {
    return SoundSettings(
        // Mobi reports the General sound setting through bolusAnnun, not buttonAnnun
        general = bolusAnnun ?: return null,
        quickBolus = quickBolusAnnun ?: return null,
        reminder = reminderAnnun ?: return null,
        alert = alertAnnun ?: return null,
        alarm = alarmAnnun ?: return null
    )
}


@Preview(showBackground = true)
@Composable
private fun DefaultPreview_SoundConfiguration() {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.White,
        ) {
            setUpPreviewState(LocalTandemDataStore.current)
            val soundConfig = PumpGlobalsResponse(0, 0, 0, 0, 0, 3, 3, 0, 1, 2, 3, 3)
            LocalTandemDataStore.current.pumpGlobalResponse.value = soundConfig
            SoundConfiguration(
                innerPadding = PaddingValues(),
                sendPumpCommands = { _ -> true },
                preferences = PreviewPreferences,
                resourceHelper = PreviewResourceHelper(),
                aapsLogger = PreviewAAPSLogger()
            )
        }
    }
}
