@file:OptIn(ExperimentalMaterial3Api::class)

package app.aaps.pump.tandem.mobi.ui.actions.cartridge

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.pump.StepProgressIndicator
import app.aaps.core.ui.compose.siteRotation.SiteLocationPicker
import app.aaps.pump.tandem.common.defs.PumpRunningState
import app.aaps.pump.tandem.common.test.PreviewAAPSLogger
import app.aaps.pump.tandem.common.test.PreviewResourceHelper
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.comm.ui.CoreCartridgeActionsModelInterface
import app.aaps.pump.tandem.common.comm.ui.CoreCartridgeActionsModelTest
import app.aaps.pump.tandem.common.comm.ui.thatCanBeDismissed
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.core.ui.R as Rco
import app.aaps.pump.tandem.common.driver.LocalTandemDataStore
import app.aaps.pump.tandem.mobi.ui.actions.setUpPreviewState

import app.aaps.pump.tandem.mobi.ui.util.intervalOf
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.control.EnterFillTubingModeRequest
import com.jwoglom.pumpx2.pump.messages.request.control.ExitFillTubingModeRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlarmStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlertStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LoadStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.controlStream.ExitFillTubingModeStateStreamResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * At the moment we still have Site Selection available here, although it is disabled. There was some talk when to do this
 * site selection, so I will leave it inside for now and this can be easily removed at later time. It is controlled by
 * displaySiteStep in LaunchedEffect(Unit)
 */
@Composable
fun FillTubingScreen(
    innerPadding: PaddingValues = PaddingValues(),
    sendPumpCommands: (List<Message>) -> Boolean,
    resourceHelper: ResourceHelper,
    aapsLogger: AAPSLogger,
    navigateBack: () -> Unit,
    refreshMainAppData: (RefreshData) -> Unit,
    showHeader: Boolean = true,
    onStepChanged: (Int) -> Unit,
    coreCartridgeActionsModel: CoreCartridgeActionsModelInterface
) {
    val ds = LocalTandemDataStore.current
    //@Suppress("PropertyName")
    val TAG = LTag.PUMP

    val refreshScope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(true) }
    var willRestartFill by remember { mutableStateOf(false) }
    var showCancelDialog by remember { mutableStateOf(false) }
    var hasDisplayedFlow by remember { mutableStateOf(false) }
    var isStartingFillTubing by remember { mutableStateOf(false) }
    var isCompletingFillTubing by remember { mutableStateOf(false) }
    var showDisconnectConfirmDialog by remember { mutableStateOf(false) }

    var isInSiteSelectionMode by remember { mutableStateOf(false) }

    val siteLocation by coreCartridgeActionsModel.siteLocation.collectAsStateWithLifecycle()
    val siteArrow by coreCartridgeActionsModel.siteArrow.collectAsStateWithLifecycle()

    var displaySiteStep by remember { mutableStateOf(false) }


    fun refresh() = refreshScope.launch {
        aapsLogger.info(TAG, "reloading FillTubingScreen with force")
        refreshing = true
        sendPumpCommands(fillTubingScreenCommands)
        withContext(Dispatchers.IO) { Thread.sleep(250) }
        refreshing = false
    }

    LaunchedEffect(intervalOf(60)) {
        aapsLogger.info(TAG, "reloading FillTubingScreen from interval")
        refresh()
    }

    LaunchedEffect(Unit) {
        aapsLogger.info(TAG, "Initial alert/alarm poll on FillTubingScreen")
        sendPumpCommands(listOf(AlertStatusRequest(), AlarmStatusRequest()))
        displaySiteStep = false // coreCartridgeActionsModel.showSiteLocationStep
    }

    LaunchedEffect(intervalOf(10)) {
        aapsLogger.info(TAG, "Periodic alert/alarm poll on FillTubingScreen")
        sendPumpCommands(listOf(AlertStatusRequest(), AlarmStatusRequest()))
    }

    val pumpRunningState = ds.pumpRunningState.observeAsState()
    val inFillTubingMode = ds.inFillTubingMode.observeAsState()
    val fillTubingState = ds.fillTubingState.observeAsState()
    val exitFillTubingState = ds.exitFillTubingState.observeAsState()

    val notificationBundle = ds.notificationBundle.observeAsState()
    val notifications: List<Any> = notificationBundle.value?.thatCanBeDismissed() ?: emptyList()

    val isInActiveMode = inFillTubingMode.value == true || exitFillTubingState.value != null
    val hasActiveNotifications = notifications.isNotEmpty()


    fun requestCancelOrBack() {
        if (isInActiveMode) {
            showCancelDialog = true
        } else {
            navigateBack()
        }
    }

    BackHandler { requestCancelOrBack() }

    if (showCancelDialog) {
        AlertDialog(
            onDismissRequest = { showCancelDialog = false },
            title = { Text(resourceHelper.gs(R.string.ft_cancel_confirm_title)) },
            text = { Text(resourceHelper.gs(R.string.ft_cancel_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showCancelDialog = false
                    refreshScope.launch {
                        sendPumpCommands(listOf(ExitFillTubingModeRequest()))
                        navigateBack()
                    }
                }) { Text(resourceHelper.gs(R.string.common_cancel)) }
            },
            dismissButton = {
                TextButton(onClick = { showCancelDialog = false }) {
                    Text(resourceHelper.gs(R.string.common_continue))
                }
            }
        )
    }

    if (showDisconnectConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDisconnectConfirmDialog = false },
            icon = { Icon(Icons.Filled.Warning, contentDescription = null) },
            text = {
                Text(
                    text = resourceHelper.gs(R.string.ft_disconnect_confirm_title),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDisconnectConfirmDialog = false
                    isStartingFillTubing = true
                    sendPumpCommands(listOf(EnterFillTubingModeRequest()))
                    refreshScope.launch {
                        repeat(5) {
                            if (inFillTubingMode.value == true) return@repeat
                            withContext(Dispatchers.IO) { Thread.sleep(1000) }
                        }
                        isStartingFillTubing = false
                    }
                }) { Text(resourceHelper.gs(Rco.string.yes)) }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectConfirmDialog = false }) {
                    Text(resourceHelper.gs(Rco.string.no))
                }
            }
        )
    }


    val totalSteps = if (displaySiteStep) 5 else 4
    val currentStep = when {
        isInSiteSelectionMode -> 5
        exitFillTubingState.value?.state == ExitFillTubingModeStateStreamResponse.ExitFillTubingModeState.TUBING_FILLED && !isInSiteSelectionMode -> 4
        exitFillTubingState.value != null -> 3
        inFillTubingMode.value == true -> 2
        else -> 1
    }

    CartridgeWorkflowScreen(
        title = resourceHelper.gs(R.string.ft_title),
        innerPadding = innerPadding,
        refreshing = refreshing,
        onRefresh = { refresh() },
        onBack = ::requestCancelOrBack,
        resourceHelper = resourceHelper,
        showHeader = showHeader,
        showBack = (currentStep == 1),
        // The site picker sizes itself with Modifier.weight() and needs a bounded height.
        scrollableBody = !isInSiteSelectionMode,
        stepIndicator = {
            StepProgressIndicator(
                currentStep = currentStep,
                totalSteps = totalSteps
            )
        },
        notifications = notifications,
        sendPumpCommands = sendPumpCommands,
        refreshScope = refreshScope,
        onStepChanged = onStepChanged,
        currentStep = currentStep,
        coreCartridgeActionsModel = coreCartridgeActionsModel,
        body = {
            if (isInSiteSelectionMode) {

                coreCartridgeActionsModel.setTime()

                SiteLocationPicker(
                    siteType = TE.Type.CANNULA_CHANGE,
                    bodyType = coreCartridgeActionsModel.bodyType(),
                    entries = coreCartridgeActionsModel.siteRotationEntries(),
                    selectedLocation = siteLocation,
                    selectedArrow = siteArrow,
                    onLocationSelected = { coreCartridgeActionsModel.updateSiteLocation(it) },
                    onArrowSelected = { coreCartridgeActionsModel.updateSiteArrow(it) },
                    compactView = true
                )

            } else if (exitFillTubingState.value != null) {
                Text(
                    text = resourceHelper.gs(R.string.ca_status_heading),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (exitFillTubingState.value?.state == ExitFillTubingModeStateStreamResponse.ExitFillTubingModeState.TUBING_FILLED) {
                    if (willRestartFill) {
                        Text(
                            text = resourceHelper.gs(
                                R.string.ca_disconnect_pump_from_site,
                                resourceHelper.gs(R.string.ft_btn_restart)
                            ),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    } else {
                        Text(
                            text = resourceHelper.gs(R.string.ft_complete),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        refreshMainAppData(RefreshData.PUMP_SITE_CHANGED)
                    }
                } else {
                    if (willRestartFill) {
                        Text(
                            text = resourceHelper.gs(R.string.ft_restart_text),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    } else {
                        Text(
                            text = resourceHelper.gs(R.string.ft_finalizing_wait),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = resourceHelper.gs(R.string.ft_finalizing_status_NOT_COMPLETE),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else if (inFillTubingMode.value == true) {
                if (fillTubingState.value == null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = resourceHelper.gs(R.string.ft_hold_pump_button),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = resourceHelper.gs(R.string.ft_no_filled_insulin),
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else if (fillTubingState.value?.buttonDown == true) {
                    hasDisplayedFlow = true
                    Text(
                        text = resourceHelper.gs(R.string.ca_status_heading),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = resourceHelper.gs(R.string.ft_filling),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = resourceHelper.gs(R.string.ft_keep_holding_button),
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else if (fillTubingState.value?.buttonDown == false) {
                    Spacer(modifier = Modifier.height(8.dp))

                    // Status sub-line
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = resourceHelper.gs(R.string.ft_status_filling_stopped),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))

                    // Question
                    Text(
                        text = resourceHelper.gs(R.string.ft_release_confirm_prompt),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(modifier = Modifier.height(16.dp))

                    // YES branch
                    Row {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = Color(0xFF2E7D32) // Material Green 800
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = resourceHelper.gs(R.string.ft_yes_label),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = resourceHelper.gs(R.string.ft_yes_action),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))

                    // NO branch
                    Row {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = resourceHelper.gs(R.string.ft_no_label),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = resourceHelper.gs(R.string.ft_no_action),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(20.dp))

                    // Motor-stuck warning
                    Row {
                        Icon(
                            Icons.Filled.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = resourceHelper.gs(R.string.ft_motor_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            } else if (pumpRunningState.value == PumpRunningState.Suspended) {
                Text(
                    text = resourceHelper.gs(R.string.ca_before_you_start_heading),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = resourceHelper.gs(
                        R.string.ca_disconnect_pump_from_site,
                        resourceHelper.gs(R.string.ft_btn_begin)
                    ),
                    style = MaterialTheme.typography.bodyLarge
                )
            } else {
                Text(
                    text = resourceHelper.gs(R.string.ca_before_you_start_heading),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = resourceHelper.gs(
                        R.string.ca_before_stop_delivery,
                        resourceHelper.gs(R.string.ft_action)
                    ),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        },
        actions = {

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = AapsSpacing.extraLarge),
                horizontalArrangement = Arrangement.spacedBy(AapsSpacing.large)
            ) {

                if (isInSiteSelectionMode) {

                    SecondaryActionButton(
                        text = resourceHelper.gs(R.string.common_exit),
                        onClick = {
                            coreCartridgeActionsModel.skipSiteLocation()
                            isInSiteSelectionMode = false
                            navigateBack()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    PrimaryActionButton(
                        text = resourceHelper.gs(R.string.common_done),
                        onClick = {
                            coreCartridgeActionsModel.completeSiteLocation()
                            isInSiteSelectionMode = false
                            navigateBack()
                        },
                        modifier = Modifier.weight(1f)
                    )

                } else if (exitFillTubingState.value != null) {
                    if (exitFillTubingState.value?.state == ExitFillTubingModeStateStreamResponse.ExitFillTubingModeState.TUBING_FILLED) {
                        if (willRestartFill) {
                            PrimaryActionButton(
                                text = resourceHelper.gs(R.string.ft_btn_restart),
                                onClick = {
                                    ds.exitFillTubingState.value = null
                                    // Forget the pump button state of the last try, so the new fill
                                    // can only be completed after insulin flows again.
                                    ds.fillTubingState.value = null
                                    hasDisplayedFlow = false
                                    willRestartFill = false
                                    sendPumpCommands(listOf(EnterFillTubingModeRequest()))
                                },
                                enabled = pumpRunningState.value == PumpRunningState.Suspended,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            PrimaryActionButton(
                                text = if (displaySiteStep)
                                    resourceHelper.gs(R.string.ft_to_site_selection)
                                else
                                    resourceHelper.gs(R.string.common_done),
                                onClick = {
                                    ds.completedCartridgeActions.value =
                                        (ds.completedCartridgeActions.value ?: emptySet()) +
                                            CompletedCartridgeAction.FILL_TUBING
                                    ds.loadStatus.value = null
                                    aapsLogger.error(TAG, "To Site Selection Pressed: showSiteSelection: $displaySiteStep")
                                    if (displaySiteStep) {
                                        isInSiteSelectionMode = true
                                        coreCartridgeActionsModel.hideNotifications()
                                    } else {
                                        navigateBack()
                                    }
                                },
                                enabled = pumpRunningState.value == PumpRunningState.Suspended,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                } else if (inFillTubingMode.value == true) {
                    if (fillTubingState.value?.buttonDown == false) {
                        SecondaryActionButton(
                            text = resourceHelper.gs(R.string.ft_btn_restart),
                                onClick = {
                                    refreshScope.launch {
                                        sendPumpCommands(listOf(ExitFillTubingModeRequest()))
                                        willRestartFill = true
                                    }
                                },
                                enabled = pumpRunningState.value == PumpRunningState.Suspended,
                                modifier = Modifier.weight(1f)
                                // modifier = Modifier
                                //     .weight(1f)
                                //     .height(56.dp),
                                // colors = ButtonDefaults.buttonColors(
                                //     containerColor = MaterialTheme.colorScheme.secondary
                                // )
                            )
                            PrimaryActionButton(
                                text = resourceHelper.gs(R.string.ft_btn_complete),
                                onClick = {
                                    isCompletingFillTubing = true
                                    sendPumpCommands(listOf(ExitFillTubingModeRequest()))
                                    refreshScope.launch {
                                        repeat(5) {
                                            if (exitFillTubingState.value != null) return@repeat
                                            withContext(Dispatchers.IO) { Thread.sleep(1000) }
                                        }
                                        isCompletingFillTubing = false
                                    }
                                },
                                enabled = pumpRunningState.value == PumpRunningState.Suspended && hasDisplayedFlow,
                                loading = isCompletingFillTubing,
                                modifier = Modifier
                                    .weight(1f)
                            )

                    }
                } else {
                    PrimaryActionButton(
                        text = resourceHelper.gs(R.string.ft_btn_begin),
                        onClick = { showDisconnectConfirmDialog = true },
                        enabled = pumpRunningState.value == PumpRunningState.Suspended && !hasActiveNotifications,
                        loading = isStartingFillTubing,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    )
}

val fillTubingScreenCommands = listOf(
    HomeScreenMirrorRequest(),
    TimeSinceResetRequest(),
    LoadStatusRequest()
)

// @Preview(showBackground = true)
// @Composable
// private fun FillTubingScreenPreview() {
//     MaterialTheme() {
//         Surface(
//             modifier = Modifier.fillMaxSize(),
//             color = Color.White,
//         ) {
//             setUpPreviewState(LocalTandemDataStore.current)
//             FillTubingScreen(
//                 sendPumpCommands = { _ -> true },
//                 navigateBack = {},
//                 resourceHelper = ResourceHelperTest(),
//                 aapsLogger = AAPSLoggerTest(),
//                 refreshMainAppData = {},
//                 coreCartridgeActionsModel = null
//             )
//         }
//     }
// }

@Preview(showBackground = true)
@Composable
private fun FillTubingScreenPreview() {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.White,
        ) {
            setUpPreviewState(LocalTandemDataStore.current)
            FillTubingScreen(
                sendPumpCommands = { _ -> true },
                navigateBack = {},
                resourceHelper = PreviewResourceHelper(),
                aapsLogger = PreviewAAPSLogger(),
                refreshMainAppData = {},
                onStepChanged = {},
                coreCartridgeActionsModel = CoreCartridgeActionsModelTest()
            )
        }
    }
}




