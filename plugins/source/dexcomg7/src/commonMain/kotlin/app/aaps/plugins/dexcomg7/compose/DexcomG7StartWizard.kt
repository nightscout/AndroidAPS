package app.aaps.plugins.dexcomg7.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.aaps.core.interfaces.source.SensorSlot
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsCard
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.clearFocusOnTap
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardScreen
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.pump.rememberBluetoothEnableRequest
import app.aaps.core.ui.compose.statusLevelToColor
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.compose.DexcomG7StartViewModel.Need
import app.aaps.plugins.dexcomg7.compose.DexcomG7StartViewModel.State
import app.aaps.plugins.dexcomg7.compose.DexcomG7StartViewModel.Step
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCerts
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsQr
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanResult

/**
 * The sensor start wizard, in the frame of the pump wizards ([WizardScreen]): progress, the toolbar, and a question
 * before it is left in the middle. What it does is in [DexcomG7StartViewModel].
 *
 * @param applicatorScanner reads a code with the camera, or null when there is none: then every code is typed
 * @param requestPermission asks the user for the Bluetooth permission. The answer is read when the screen is back
 * @param onShowPresoak opens the tab of the pre-soak sensor, where the switch is
 */
@Composable
internal fun DexcomG7StartWizard(
    viewModel: DexcomG7StartViewModel,
    applicatorScanner: G7ApplicatorScanner?,
    requestPermission: () -> Unit,
    onShowPresoak: () -> Unit,
    setToolbarConfig: (ToolbarConfig) -> Unit,
) {
    val current by viewModel.state.collectAsState()
    val state = current ?: return

    WizardScreen(
        currentStep = state.step,
        totalSteps = Step.entries.size,
        currentStepIndex = state.step.ordinal,
        canGoBack = true,
        onBack = viewModel::close,
        cancelDialogTitle = stringResource(DexcomG7Strings.dexcom_g7_start_title),
        cancelDialogText = stringResource(DexcomG7Strings.dexcom_g7_start_leave),
        // Nothing is lost on the first steps, and a connection goes on without the wizard
        askBeforeLeaving = state.step == Step.CODE || state.step == Step.FIND || state.step == Step.CHECK,
        title = stringResource(DexcomG7Strings.dexcom_g7_start_title),
        setToolbarConfig = setToolbarConfig,
    ) { step, onCancel ->
        when (step) {
            Step.SENSOR  -> SensorStep(state, onChoose = viewModel::choose, onCancel = onCancel)
            Step.PREPARE -> PrepareStep(state, viewModel, applicatorScanner, requestPermission)
            Step.CODE    -> CodeStep(state, viewModel, applicatorScanner)
            Step.FIND    -> FindStep(state, onPick = viewModel::pick, onBack = viewModel::back)
            Step.CHECK   -> CheckStep(state, onConnect = viewModel::connect, onBack = viewModel::back)
            Step.CONNECT -> ConnectStep(state, viewModel, applicatorScanner)
        }
    }

    if (state.conflict != null) {
        SlotConflictDialog(
            onShowPresoak = {
                viewModel.close()
                onShowPresoak()
            },
            onCancelPresoak = viewModel::cancelPresoakAndUse,
            onDismiss = viewModel::keepPresoak,
        )
    }
}

/** One question with two big answers. Each says what the sensor does, so nobody has to know the words. */
@Composable
private fun SensorStep(state: State, onChoose: (SensorSlot) -> Unit, onCancel: () -> Unit) {
    WizardStepLayout(secondaryButton = WizardButton(stringResource(CoreUiStrings.cancel), onCancel)) {
        if (state.pluginStopped) {
            Problem(stringResource(DexcomG7Strings.dexcom_g7_plugin_stopped))
            return@WizardStepLayout
        }
        StepTitle(stringResource(DexcomG7Strings.dexcom_g7_start_which))
        ChoiceCard(
            title = stringResource(DexcomG7Strings.dexcom_g7_slot_production_short),
            text = stringResource(DexcomG7Strings.dexcom_g7_start_main_text),
            note = state.mainSensor?.let { stringResource(DexcomG7Strings.dexcom_g7_start_replaces, it.name) },
            onClick = { onChoose(SensorSlot.PRODUCTION) },
        )
        ChoiceCard(
            title = stringResource(DexcomG7Strings.dexcom_g7_slot_staging_short),
            text = stringResource(DexcomG7Strings.dexcom_g7_start_presoak_text),
            note = if (state.mainSensor == null) stringResource(DexcomG7Strings.dexcom_g7_start_presoak_needs_main)
            else state.presoakSensor?.let { stringResource(DexcomG7Strings.dexcom_g7_start_replaces, it.name) },
            enabled = state.mainSensor != null,
            onClick = { onChoose(SensorSlot.STAGING) },
        )
    }
}

@Composable
private fun ChoiceCard(title: String, text: String, note: String?, enabled: Boolean = true, onClick: () -> Unit) {
    AapsCard(modifier = Modifier.fillMaxWidth(), enabled = enabled, onClick = onClick) {
        Column(
            modifier = Modifier.padding(AapsSpacing.extraLarge),
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(text, style = MaterialTheme.typography.bodyLarge)
            note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/** What has to be ready before a sensor can be started. What is ready already is one line, so the rest stands out. */
@Composable
private fun PrepareStep(
    state: State,
    viewModel: DexcomG7StartViewModel,
    applicatorScanner: G7ApplicatorScanner?,
    requestPermission: () -> Unit,
) {
    // The system asks on screens of its own, and the user can also have been in the phone's settings.
    LifecycleResumeEffect(viewModel) {
        viewModel.recheck()
        onPauseOrDispose { }
    }
    val turnBluetoothOn = rememberBluetoothEnableRequest { viewModel.recheck() }
    WizardStepLayout(
        primaryButton = WizardButton(stringResource(CoreUiStrings.next), viewModel::next, enabled = state.missing.isEmpty()),
        secondaryButton = WizardButton(stringResource(CoreUiStrings.back), viewModel::back),
    ) {
        StepTitle(stringResource(DexcomG7Strings.dexcom_g7_start_before))
        Requirement(
            title = stringResource(DexcomG7Strings.dexcom_g7_start_permission),
            problem = stringResource(DexcomG7Strings.dexcom_g7_permissions_needed),
            missing = Need.PERMISSION in state.missing,
        ) {
            Button(onClick = requestPermission) { Text(stringResource(DexcomG7Strings.dexcom_g7_request_permissions)) }
        }
        Requirement(
            title = stringResource(DexcomG7Strings.dexcom_g7_start_bluetooth),
            problem = stringResource(DexcomG7Strings.dexcom_g7_bluetooth_off),
            missing = Need.BLUETOOTH in state.missing,
        ) {
            // Android lets an app ask for Bluetooth only with the permission above.
            if (turnBluetoothOn != null && Need.PERMISSION !in state.missing) {
                Button(onClick = turnBluetoothOn) { Text(stringResource(DexcomG7Strings.dexcom_g7_start_turn_on)) }
            }
        }
        Requirement(
            title = stringResource(DexcomG7Strings.dexcom_g7_help_certs),
            problem = stringResource(DexcomG7Strings.dexcom_g7_certs_missing_message),
            missing = Need.CERTIFICATES in state.missing,
        ) {
            applicatorScanner?.let { CertsScanButton(scanner = it, onScanned = viewModel::storeCertificates) }
        }
        if (state.competingApps.isNotEmpty()) {
            CgmCard(tone = CgmCardTone.Warning) {
                CgmCardHeader(stringResource(DexcomG7Strings.dexcom_g7_competing_apps_title))
                // One line per app, so no list of names is joined in code.
                state.competingApps.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                Text(stringResource(DexcomG7Strings.dexcom_g7_competing_apps_message), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Requirement(title: String, problem: String, missing: Boolean, button: @Composable () -> Unit) {
    if (missing) {
        CgmCard(tone = CgmCardTone.Warning) {
            CgmCardHeader(title)
            Text(problem, style = MaterialTheme.typography.bodyMedium)
            button()
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = statusLevelToColor(StatusLevel.NORMAL))
            Text(title, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** The camera first: the scanned code also has the serial number, and with it AAPS finds the sensor by itself. */
@Composable
private fun CodeStep(state: State, viewModel: DexcomG7StartViewModel, applicatorScanner: G7ApplicatorScanner?) {
    val focusManager = LocalFocusManager.current
    var scanning by remember { mutableStateOf(false) }
    WizardStepLayout(
        modifier = Modifier.clearFocusOnTap(focusManager),
        primaryButton = WizardButton(stringResource(CoreUiStrings.next), viewModel::next, enabled = state.codeIsValid),
        secondaryButton = WizardButton(stringResource(CoreUiStrings.back), viewModel::back),
    ) {
        StepTitle(stringResource(DexcomG7Strings.dexcom_g7_start_code))
        // Asked for one sensor only, after it has refused the code before.
        state.target?.let { Text(stringResource(DexcomG7Strings.dexcom_g7_start_code_for, it.name ?: it.address), style = MaterialTheme.typography.bodyLarge) }
        applicatorScanner?.let { scanner ->
            ScanButton(stringResource(DexcomG7Strings.dexcom_g7_applicator_scan)) { scanning = true }
            if (scanning) {
                G7ApplicatorScanDialog(
                    scanner = scanner,
                    hint = stringResource(DexcomG7Strings.dexcom_g7_applicator_scan_hint),
                    onScanned = { code ->
                        acceptApplicatorScan(code).also { accepted ->
                            if (accepted) {
                                scanning = false
                                viewModel.scannedCode(code)
                            }
                        }
                    },
                    onDismiss = { scanning = false },
                )
            }
        }
        OutlinedTextField(
            value = state.code,
            onValueChange = viewModel::typeCode,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(DexcomG7Strings.dexcom_g7_pairing_code_label)) },
            supportingText = {
                val serial = state.identity?.serial
                Text(
                    when {
                        serial != null            -> stringResource(DexcomG7Strings.dexcom_g7_start_serial, serial)
                        applicatorScanner != null -> stringResource(DexcomG7Strings.dexcom_g7_pairing_code_hint_or_type)
                        else                      -> stringResource(DexcomG7Strings.dexcom_g7_pairing_code_hint)
                    }
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = state.error != null,
        )
        state.error?.let { Problem(stringResource(it)) }
        // Not when a new code is asked for one sensor: these are other sensors.
        if (state.target == null) state.emulatedSensors.forEach { sensor ->
            OutlinedButton(onClick = { viewModel.scannedCode(sensor.applicatorCode) }, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(
                        if (sensor.isNew) DexcomG7Strings.dexcom_g7_emulated_new_sensor else DexcomG7Strings.dexcom_g7_emulated_running_sensor,
                        sensor.name,
                    )
                )
            }
        }
    }
}

/**
 * The sensors in range. With a scanned serial number the right one is taken by itself. The 4-digit code is not in the
 * signal, so with a typed code only the user can tell which sensor is theirs.
 */
@Composable
private fun FindStep(state: State, onPick: (G7ScanResult) -> Unit, onBack: () -> Unit) {
    WizardStepLayout(secondaryButton = WizardButton(stringResource(CoreUiStrings.back), onBack)) {
        StepTitle(stringResource(DexcomG7Strings.dexcom_g7_start_find))
        Text(
            text = stringResource(
                if (state.searchesScanned) DexcomG7Strings.dexcom_g7_start_find_scanned else DexcomG7Strings.dexcom_g7_start_find_pick
            ),
            style = MaterialTheme.typography.bodyLarge,
        )
        Busy(stringResource(DexcomG7Strings.dexcom_g7_scan_scanning))
        state.devices.forEach { device ->
            DeviceCard(
                device = device,
                lastUsed = state.storedSensor?.address.equals(device.address, ignoreCase = true),
                slotHeld = DexcomG7StartRules.showsSlotHeld(device, state.storedSensor?.address),
                mainSensor = state.isMainSensorInUse(device),
                otherSensor = DexcomG7StartRules.isBarcodeMismatch(device, state.identity),
                enabled = state.isSelectable(device),
                onClick = { onPick(device) },
            )
        }
        if (state.devices.isEmpty()) {
            Text(
                text = stringResource(DexcomG7Strings.dexcom_g7_scan_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DeviceCard(
    device: G7ScanResult,
    lastUsed: Boolean,
    slotHeld: Boolean,
    mainSensor: Boolean,
    otherSensor: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    AapsCard(modifier = Modifier.fillMaxWidth(), enabled = enabled, onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AapsSpacing.extraLarge),
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(device.name ?: stringResource(DexcomG7Strings.dexcom_g7_scan_unnamed), style = MaterialTheme.typography.titleMedium)
                Text(device.address, style = MaterialTheme.typography.bodySmall)
                // Why this one is, or is not, the sensor to tap.
                listOfNotNull(
                    DexcomG7Strings.dexcom_g7_start_is_main.takeIf { mainSensor },
                    DexcomG7Strings.dexcom_g7_scan_last_used.takeIf { lastUsed },
                    DexcomG7Strings.dexcom_g7_scan_slot_held.takeIf { slotHeld && !mainSensor },
                    DexcomG7Strings.dexcom_g7_scan_barcode_mismatch.takeIf { otherSensor && !mainSensor },
                ).forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
            }
            SignalBars(rssi = device.rssi)
        }
    }
}

/** Signal strength as bars - see [DexcomG7StartRules.signalBars] for why bars and not dBm. */
@Composable
private fun SignalBars(rssi: Int) {
    val bars = DexcomG7StartRules.signalBars(rssi)
    // The bars are only for the eye. A screen reader gets the number they stand for.
    val description = stringResource(DexcomG7Strings.dexcom_g7_scan_signal, rssi)
    Row(
        modifier = Modifier.semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall),
        verticalAlignment = Alignment.Bottom,
    ) {
        (1..4).forEach { index ->
            Box(
                modifier = Modifier
                    .width(AapsSpacing.small)
                    .height(AapsSpacing.small * (index + 1))
                    .background(
                        color = if (index <= bars) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(AapsSpacing.extraSmall),
                    ),
            )
        }
    }
}

/** The last look before something changes: which sensor, which code, and which sensor stops. */
@Composable
private fun CheckStep(state: State, onConnect: () -> Unit, onBack: () -> Unit) {
    val presoak = state.slot == SensorSlot.STAGING
    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(if (presoak) DexcomG7Strings.dexcom_g7_start_connect_presoak else DexcomG7Strings.dexcom_g7_start_connect_main),
            onClick = onConnect,
            enabled = state.target != null,
        ),
        secondaryButton = WizardButton(stringResource(CoreUiStrings.back), onBack),
    ) {
        StepTitle(stringResource(DexcomG7Strings.dexcom_g7_start_check))
        AapsCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(AapsSpacing.extraLarge),
                verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
            ) {
                state.target?.let { Fact(stringResource(DexcomG7Strings.dexcom_g7_row_sensor), it.name ?: it.address) }
                state.identity?.let { Fact(stringResource(DexcomG7Strings.dexcom_g7_row_pairing_code), it.pin) }
                state.identity?.serial?.let { Fact(stringResource(DexcomG7Strings.dexcom_g7_row_serial), it) }
            }
        }
        Text(
            text = stringResource(if (presoak) DexcomG7Strings.dexcom_g7_start_presoak_text else DexcomG7Strings.dexcom_g7_start_main_text),
            style = MaterialTheme.typography.bodyLarge,
        )
        state.replacedSensor?.let { replaced ->
            Warning(
                stringResource(
                    if (presoak) DexcomG7Strings.dexcom_g7_start_replaces_presoak else DexcomG7Strings.dexcom_g7_start_replaces_main,
                    replaced.name,
                )
            )
            if (state.isOldCode) Warning(stringResource(DexcomG7Strings.dexcom_g7_start_old_code, replaced.name))
        }
        state.error?.let { Problem(stringResource(it)) }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

/** The driver works on its own now. The step closes by itself as soon as the sensor has answered. */
@Composable
private fun ConnectStep(state: State, viewModel: DexcomG7StartViewModel, applicatorScanner: G7ApplicatorScanner?) {
    val connection = state.connection
    // Android can ask to pair now. With the screen off the question is only a notification that is easy to miss.
    if (connection?.problem != true) KeepScreenOnEffect()
    // Both leave the wizard. Next to a problem there is nothing that goes on, or only a long wait.
    val leave = WizardButton(
        text = if (connection?.problem == true) stringResource(CoreUiStrings.close) else stringResource(DexcomG7Strings.dexcom_g7_start_in_background),
        onClick = viewModel::close,
    )
    WizardStepLayout(
        primaryButton = if (connection?.offersNewCode == true) WizardButton(stringResource(DexcomG7Strings.dexcom_g7_start_change_code), viewModel::changeCode) else null,
        secondaryButton = if (connection?.stopped == true) WizardButton(stringResource(CoreUiStrings.retry), viewModel::connect) else leave,
    ) {
        state.target?.let { StepTitle(it.name ?: it.address) }
        when {
            connection == null   -> Busy(stringResource(DexcomG7Strings.dexcom_g7_state_connecting))

            connection.problem   -> {
                Problem(stringResource(connection.text))
                // The sensor does not say whether it was the code or the certificates, and newer ones can be the cure.
                if (connection.stopped) applicatorScanner?.let { CertsScanButton(scanner = it, onScanned = viewModel::storeCertificates, filled = false) }
            }

            else                 -> {
                Busy(stringResource(connection.text))
                connection.silentMinutes?.let { Warning(stringResource(DexcomG7Strings.dexcom_g7_state_no_signal, it)) }
                Text(stringResource(DexcomG7Strings.dexcom_g7_start_background_note), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/**
 * The sensor chosen as the main one is the pre-soak sensor. To switch is the first answer: it is what the user usually
 * means, and it keeps the hours the sensor has already been on the body.
 */
@Composable
private fun SlotConflictDialog(onShowPresoak: () -> Unit, onCancelPresoak: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(DexcomG7Strings.dexcom_g7_slot_conflict_title)) },
        text = { Text(stringResource(DexcomG7Strings.dexcom_g7_slot_conflict_message)) },
        confirmButton = {
            TextButton(onClick = onShowPresoak) { Text(stringResource(DexcomG7Strings.dexcom_g7_slot_conflict_promote)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(DexcomG7Strings.dexcom_g7_slot_conflict_dismiss)) }
            TextButton(onClick = onCancelPresoak) { Text(stringResource(DexcomG7Strings.dexcom_g7_slot_conflict_restart)) }
        },
    )
}

/** Opens the camera for the QR code with the pairing certificates, and takes no other code. */
@Composable
private fun CertsScanButton(scanner: G7ApplicatorScanner, onScanned: (G7PairingCerts) -> Unit, filled: Boolean = true) {
    var scanning by remember { mutableStateOf(false) }
    ScanButton(stringResource(DexcomG7Strings.dexcom_g7_certs_scan), filled = filled) { scanning = true }
    if (scanning) {
        G7ApplicatorScanDialog(
            scanner = scanner,
            hint = stringResource(DexcomG7Strings.dexcom_g7_certs_scan_hint),
            onScanned = { code ->
                val certs = G7PairingCertsQr.parse(code)
                if (certs != null) {
                    scanning = false
                    onScanned(certs)
                }
                certs != null
            },
            onDismiss = { scanning = false },
        )
    }
}

@Composable
private fun ScanButton(text: String, filled: Boolean = true, onClick: () -> Unit) {
    val content: @Composable () -> Unit = {
        Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(text)
    }
    if (filled) Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { content() }
    else OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { content() }
}

@Composable
private fun StepTitle(text: String) = Text(text, style = MaterialTheme.typography.titleLarge)

@Composable
private fun Busy(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.large), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(AapsSpacing.xxLarge))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Problem(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)

/** Something the user has to know, that does not stop them. The sign is read out too. */
@Composable
private fun Warning(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
        Icon(Icons.Filled.Warning, contentDescription = stringResource(CoreUiStrings.warning), tint = statusLevelToColor(StatusLevel.WARNING))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}
