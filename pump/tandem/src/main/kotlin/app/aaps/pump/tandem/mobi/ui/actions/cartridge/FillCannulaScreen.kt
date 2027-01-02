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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import app.aaps.pump.tandem.R
import app.aaps.core.ui.R as Rco
import app.aaps.pump.tandem.common.comm.ui.CoreCartridgeActionsModelInterface
import app.aaps.pump.tandem.common.comm.ui.CoreCartridgeActionsModelTest
import app.aaps.pump.tandem.common.comm.ui.thatCanBeDismissed
import app.aaps.pump.tandem.common.driver.LocalTandemDataStore
import app.aaps.pump.tandem.mobi.ui.actions.setUpPreviewState

import app.aaps.pump.tandem.mobi.ui.util.DecimalOutlinedText
import app.aaps.pump.tandem.common.test.PreviewAAPSLogger
import app.aaps.pump.tandem.common.test.PreviewResourceHelper
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.mobi.ui.util.intervalOf
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.models.InsulinUnit
import com.jwoglom.pumpx2.pump.messages.request.control.FillCannulaRequest
import com.jwoglom.pumpx2.pump.messages.request.control.ResumePumpingRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SuspendPumpingRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlarmStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlertStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LoadStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.controlStream.FillCannulaStateStreamResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun FillCannulaScreen(
    innerPadding: PaddingValues = PaddingValues(),
    sendPumpCommands: (List<Message>) -> Boolean,
    resourceHelper: ResourceHelper,
    aapsLogger: AAPSLogger,
    navigateBack: () -> Unit,
    showHeader: Boolean = true,
    onStepChanged: (Int) -> Unit,
    coreCartridgeActionsModel: CoreCartridgeActionsModelInterface,
    refreshMainAppData: (RefreshData) -> Unit
) {
    val ds = LocalTandemDataStore.current

    val TAG = LTag.PUMP

    val refreshScope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(true) }
    var cannulaFillAmountStr by remember { mutableStateOf<String?>(null) }
    var cannulaFillAmount by remember { mutableStateOf<Double?>(null) }
    var showCancelDialog by remember { mutableStateOf(false) }
    var showSuspendDialog by remember { mutableStateOf(false) }
    var showResumeDialog by remember { mutableStateOf(false) }
    var showExitWithoutResumeDialog by remember { mutableStateOf(false) }
    var isSuspending by remember { mutableStateOf(false) }
    var isResuming by remember { mutableStateOf(false) }
    var showResumeFailedDialog by remember { mutableStateOf(false) }
    var isFillSent by remember { mutableStateOf(false) }
    var weAreInStep5 by remember { mutableStateOf(false) }
    var weAreInStep4 by remember { mutableStateOf(false) }

    val siteLocation by coreCartridgeActionsModel.siteLocation.collectAsStateWithLifecycle()
    val siteArrow by coreCartridgeActionsModel.siteArrow.collectAsStateWithLifecycle()

    var displaySiteStep by remember { mutableStateOf(false) }

    fun allowedCannulaFillAmount(units: Double?): Boolean {
        return units != null && units > 0 && units <= 3.0
    }

    fun sendPumpCommand(msg: Message) {
        sendPumpCommands(listOf(msg))
    }

    fun refresh() = refreshScope.launch {
        aapsLogger.info(TAG, "reloading FillCannulaScreen with force")
        refreshing = true
        sendPumpCommands(fillCannulaScreenCommands)
        withContext(Dispatchers.IO) { Thread.sleep(250) }
        refreshing = false
    }

    LaunchedEffect(intervalOf(60)) {
        aapsLogger.info(TAG, "reloading FillCannulaScreen from interval")
        refresh()
    }

    LaunchedEffect(Unit) {
        aapsLogger.info(TAG, "Initial alert/alarm poll on FillCannulaScreen")
        sendPumpCommands(listOf(AlertStatusRequest(), AlarmStatusRequest()))
        displaySiteStep = coreCartridgeActionsModel.showSiteLocationStep
    }

    LaunchedEffect(intervalOf(10)) {
        aapsLogger.info(TAG, "Periodic alert/alarm poll on FillCannulaScreen")
        sendPumpCommands(listOf(AlertStatusRequest(), AlarmStatusRequest()))
    }

    val pumpRunningState = ds.pumpRunningState.observeAsState()
    val fillCannulaState = ds.fillCannulaState.observeAsState()

    val notificationBundle = ds.notificationBundle.observeAsState()
    val notifications: List<Any> = notificationBundle.value?.thatCanBeDismissed() ?: emptyList()

    val isInActiveMode = fillCannulaState.value != null &&
        fillCannulaState.value?.state != FillCannulaStateStreamResponse.FillCannulaState.CANNULA_FILLED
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
            title = { Text(resourceHelper.gs(R.string.fc_cancel_confirm_title)) },
            text = { Text(resourceHelper.gs(R.string.fc_cancel_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showCancelDialog = false
                    navigateBack()
                }) { Text(resourceHelper.gs(R.string.common_cancel)) }
            },
            dismissButton = {
                TextButton(onClick = { showCancelDialog = false }) {
                    Text(resourceHelper.gs(R.string.common_continue))
                }
            }
        )
    }

    if (showSuspendDialog) {
        AlertDialog(
            onDismissRequest = { showSuspendDialog = false },
            title = { Text(resourceHelper.gs(R.string.ca_suspend_confirm_title)) },
            text = { Text(resourceHelper.gs(R.string.ca_suspend_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showSuspendDialog = false
                    isSuspending = true
                    sendPumpCommand(SuspendPumpingRequest())
                    refreshScope.launch {
                        for (attempt in 1..5) {
                            if (pumpRunningState.value == PumpRunningState.Suspended) break
                            withContext(Dispatchers.IO) { Thread.sleep(1000) }
                            sendPumpCommand(HomeScreenMirrorRequest())
                        }
                        isSuspending = false
                        refreshMainAppData(RefreshData.PUMP_STATE_CHANGED)
                    }
                }) { Text(resourceHelper.gs(R.string.ca_btn_suspend_insulin)) }
            },
            dismissButton = {
                TextButton(onClick = { showSuspendDialog = false }) {
                    Text(resourceHelper.gs(R.string.common_cancel))
                }
            }
        )
    }

    if (showResumeDialog) {
        AlertDialog(
            onDismissRequest = { showResumeDialog = false },
            title = { Text(resourceHelper.gs(R.string.ca_resume_confirm_title)) },
            text = { Text(resourceHelper.gs(R.string.ca_resume_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showResumeDialog = false
                    isResuming = true
                    sendPumpCommand(ResumePumpingRequest())
                    refreshScope.launch {
                        for (attempt in 1..5) {
                            if (pumpRunningState.value == PumpRunningState.Running) break
                            withContext(Dispatchers.IO) { Thread.sleep(1000) }
                            sendPumpCommand(HomeScreenMirrorRequest())
                        }
                        isResuming = false
                        refreshMainAppData(RefreshData.PUMP_STATE_CHANGED)
                        // Insulin may still be stopped: say so and stay, so the user can try again.
                        if (pumpRunningState.value != PumpRunningState.Running) {
                            showResumeFailedDialog = true
                            return@launch
                        }
                        ds.completedCartridgeActions.value =
                            (ds.completedCartridgeActions.value ?: emptySet()) +
                                CompletedCartridgeAction.FILL_CANNULA
                        ds.loadStatus.value = null
                        navigateBack()
                    }
                }) { Text(resourceHelper.gs(R.string.ca_btn_resume_insulin)) }
            },
            dismissButton = {
                TextButton(onClick = { showResumeDialog = false }) {
                    Text(resourceHelper.gs(R.string.common_cancel))
                }
            }
        )
    }

    if (showResumeFailedDialog) {
        AlertDialog(
            onDismissRequest = { showResumeFailedDialog = false },
            icon = {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text(resourceHelper.gs(R.string.ca_resume_failed_title)) },
            text = {
                Column {
                    Text(resourceHelper.gs(R.string.ca_resume_failed_no_answer))
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(resourceHelper.gs(R.string.ca_resume_failed_contact_support))
                }
            },
            confirmButton = {
                TextButton(onClick = { showResumeFailedDialog = false }) {
                    Text(resourceHelper.gs(Rco.string.ok))
                }
            }
        )
    }

    if (showExitWithoutResumeDialog) {
        AlertDialog(
            onDismissRequest = { showExitWithoutResumeDialog = false },
            icon = {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            text = {
                Text(
                    text = resourceHelper.gs(R.string.fc_exit_without_resume_body),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showExitWithoutResumeDialog = false
                    ds.completedCartridgeActions.value =
                        (ds.completedCartridgeActions.value ?: emptySet()) +
                            CompletedCartridgeAction.FILL_CANNULA
                    ds.loadStatus.value = null
                    navigateBack()
                }) { Text(resourceHelper.gs(R.string.fc_btn_exit_anyway)) }
            },
            dismissButton = {
                TextButton(onClick = { showExitWithoutResumeDialog = false }) {
                    Text(resourceHelper.gs(R.string.common_cancel))
                }
            }
        )
    }

    val totalSteps = if (displaySiteStep) 5 else 3
    val currentStep = when {
        weAreInStep5 -> 5
        weAreInStep4 -> 4
        (fillCannulaState.value?.state == FillCannulaStateStreamResponse.FillCannulaState.CANNULA_FILLED) && !weAreInStep4 && !weAreInStep5 -> 3
        fillCannulaState.value != null -> 2
        else -> 1
    }

    CartridgeWorkflowScreen(
        title = resourceHelper.gs(R.string.fc_title),
        innerPadding = innerPadding,
        refreshing = refreshing,
        onRefresh = { refresh() },
        onBack = ::requestCancelOrBack,
        resourceHelper = resourceHelper,
        showHeader = showHeader,
        showBack = (currentStep == 1),
        onStepChanged = onStepChanged,
        currentStep = currentStep,
        // The site picker sizes itself with Modifier.weight() and needs a bounded height.
        scrollableBody = !weAreInStep4,
        stepIndicator = {
            StepProgressIndicator(
                currentStep = currentStep,
                totalSteps = totalSteps
            )
        },
        notifications = notifications,
        sendPumpCommands = sendPumpCommands,
        coreCartridgeActionsModel = coreCartridgeActionsModel,
        refreshScope = refreshScope,
        body = {

            if (weAreInStep5) {

                Spacer(modifier = Modifier.height(24.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(64.dp),
                        tint = Color(0xFF2E7D32)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = resourceHelper.gs(R.string.fc_complete),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = resourceHelper.gs(R.string.fc_setup_complete_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

            } else if (weAreInStep4) {
                aapsLogger.error(TAG, "In Site Location Wizard Step")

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

            } else if (fillCannulaState.value?.state == FillCannulaStateStreamResponse.FillCannulaState.CANNULA_FILLED) {

                if (displaySiteStep) {

                    // TODO different text a little
                    Spacer(modifier = Modifier.height(24.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = Color(0xFF2E7D32)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = resourceHelper.gs(R.string.fc_complete),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = resourceHelper.gs(R.string.fc_cannula_filled_continue),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {

                    Spacer(modifier = Modifier.height(24.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = Color(0xFF2E7D32)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = resourceHelper.gs(R.string.fc_complete),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = resourceHelper.gs(R.string.fc_setup_complete_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

            } else if (fillCannulaState.value != null) {
                Text(
                    text = resourceHelper.gs(R.string.ca_status_heading),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = resourceHelper.gs(R.string.fc_filling_with, cannulaFillAmount),
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = resourceHelper.gs(R.string.fc_filling_state, fillCannulaState.value?.stateId),
                    style = MaterialTheme.typography.bodyMedium
                )
            } else if (pumpRunningState.value == PumpRunningState.Suspended) {
                Text(
                    text = resourceHelper.gs(R.string.ca_before_you_start_heading),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = resourceHelper.gs(R.string.fc_cannula_fill_amount),
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(16.dp))
                DecimalOutlinedText(
                    title = resourceHelper.gs(R.string.fc_fill_amount),
                    value = cannulaFillAmountStr,
                    decimalPlaces = 1,
                    onValueChange = {
                        cannulaFillAmountStr = it
                        cannulaFillAmount = when {
                            it == "" -> null
                            else -> {
                                val d = it.toDoubleOrNull()
                                if (!allowedCannulaFillAmount(d)) {
                                    null
                                } else {
                                    d
                                }
                            }
                        }
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                Slider(
                    value = (cannulaFillAmount ?: 0.0).toFloat(),
                    onValueChange = { v ->
                        // Round to 0.1 step
                        val rounded = ((v * 10).roundToInt().toDouble() / 10.0)
                        cannulaFillAmount = if (allowedCannulaFillAmount(rounded)) rounded else null
                        cannulaFillAmountStr = "%.1f".format(rounded)
                    },
                    valueRange = 0f..3.0f,
                    steps = 29,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = resourceHelper.gs(R.string.fc_quick_amount_heading),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "0.1" to resourceHelper.gs(R.string.fc_quick_amount_0_1),
                        "0.3" to resourceHelper.gs(R.string.fc_quick_amount_0_3),
                        "0.5" to resourceHelper.gs(R.string.fc_quick_amount_0_5),
                        "1.0" to resourceHelper.gs(R.string.fc_quick_amount_1_0)
                    ).forEach { (value, label) ->
                        Button(
                            onClick = {
                                cannulaFillAmountStr = value
                                cannulaFillAmount = value.toDouble()
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary
                            )
                        ) {
                            Text(text = label)
                        }
                    }
                }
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
                        resourceHelper.gs(R.string.fc_action)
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

                if (weAreInStep5) {

                    PrimaryActionButton(
                        text = resourceHelper.gs(R.string.ca_btn_resume_insulin),
                        onClick = {
                            showResumeDialog = true
                            weAreInStep5 = false
                        },
                        enabled = pumpRunningState.value == PumpRunningState.Suspended,
                        loading = isResuming,
                        modifier = Modifier.weight(1f)
                    )

                    SecondaryActionButton(
                        text = resourceHelper.gs(R.string.common_done),
                        onClick = { showExitWithoutResumeDialog = true },
                        modifier = Modifier.weight(1f)
                    )

                } else if (weAreInStep4) {

                    SecondaryActionButton(
                        text = resourceHelper.gs(R.string.fc_skip_site),
                        onClick = {
                            coreCartridgeActionsModel.skipSiteLocation()
                            weAreInStep4 = false
                            weAreInStep5 = true
                        },
                        modifier = Modifier.weight(1f)
                    )
                    PrimaryActionButton(
                        text = resourceHelper.gs(R.string.fc_accept_site),
                        onClick = {
                            coreCartridgeActionsModel.completeSiteLocation()
                            weAreInStep4 = false
                            weAreInStep5 = true
                        },
                        modifier = Modifier.weight(1f)
                    )

                } else if (fillCannulaState.value != null) {
                    if (fillCannulaState.value?.state == FillCannulaStateStreamResponse.FillCannulaState.CANNULA_FILLED) {

                        if (displaySiteStep) {

                            SecondaryActionButton(
                                text = resourceHelper.gs(R.string.fc_complete_fill),
                                onClick = {
                                    weAreInStep5 = true
                                },
                                modifier = Modifier.weight(1f)
                            )

                            PrimaryActionButton(
                                text =  resourceHelper.gs(R.string.ft_to_site_selection),
                                onClick = {
                                    coreCartridgeActionsModel.hideNotifications()
                                    weAreInStep4 = true
                                },
                                modifier = Modifier.weight(1f)
                            )

                        } else {

                            SecondaryActionButton(
                                text = resourceHelper.gs(R.string.common_done),
                                onClick = { showExitWithoutResumeDialog = true },
                                modifier = Modifier.weight(1f)
                            )

                            PrimaryActionButton(
                                text = resourceHelper.gs(R.string.ca_btn_resume_insulin),
                                onClick = { showResumeDialog = true },
                                enabled = pumpRunningState.value == PumpRunningState.Suspended,
                                loading = isResuming,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                } else {
                    if (pumpRunningState.value != PumpRunningState.Suspended) {
                        SecondaryActionButton(
                            text = resourceHelper.gs(R.string.ca_btn_suspend_insulin),
                            onClick = { showSuspendDialog = true },
                            enabled = !hasActiveNotifications,
                            loading = isSuspending,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    PrimaryActionButton(
                        text = if (allowedCannulaFillAmount(cannulaFillAmount))
                            resourceHelper.gs(R.string.fc_btn_fill_cannula_u, cannulaFillAmount!!)
                        else
                            resourceHelper.gs(R.string.fc_title),
                        onClick = {
                            val amount = cannulaFillAmount
                            if (!isFillSent && allowedCannulaFillAmount(amount)) {
                                // One fill per press: the button stays off until the pump reports the fill,
                                // so a second press cannot send a second fill.
                                isFillSent = true
                                sendPumpCommand(FillCannulaRequest(InsulinUnit.from1To1000(amount).toInt()))
                                refreshScope.launch {
                                    for (attempt in 1..10) {
                                        if (ds.fillCannulaState.value != null) break
                                        withContext(Dispatchers.IO) { Thread.sleep(1000) }
                                    }
                                    // No answer after 10 s: let the user try again.
                                    if (ds.fillCannulaState.value == null) isFillSent = false
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        loading = isFillSent,
                        enabled = pumpRunningState.value == PumpRunningState.Suspended &&
                            cannulaFillAmount != null &&
                            allowedCannulaFillAmount(cannulaFillAmount) &&
                            !hasActiveNotifications
                    )
                }
            }
        }
    )
}

val fillCannulaScreenCommands = listOf(
    HomeScreenMirrorRequest(),
    TimeSinceResetRequest(),
    LoadStatusRequest()
)

@Preview(showBackground = true)
@Composable
private fun FillCannulaScreenPreview() {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.White,
        ) {
            setUpPreviewState(LocalTandemDataStore.current)
            FillCannulaScreen(
                sendPumpCommands = { _ -> true },
                navigateBack = {},
                resourceHelper = PreviewResourceHelper(),
                onStepChanged = {},
                coreCartridgeActionsModel = CoreCartridgeActionsModelTest(),
                aapsLogger = PreviewAAPSLogger(),
                refreshMainAppData = {}
            )
        }
    }
}
