package app.aaps.plugins.source.libre2.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsCard
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.pump.KeepScreenOnEffect
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardScreen
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.core.ui.compose.pump.rememberBluetoothEnableRequest
import app.aaps.core.ui.compose.statusLevelToColor
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.source.libre2.Libre2ScanFailure
import app.aaps.plugins.source.libre2.Libre2Strings
import app.aaps.plugins.source.libre2.ports.Libre2Phone
import app.aaps.plugins.source.libre2.ports.Libre2Tag

/** What the phone has ready for a scan. */
private data class PhoneState(val hasNfc: Boolean, val nfcOn: Boolean, val bluetoothAllowed: Boolean, val bluetoothOn: Boolean) {

    val all: Boolean get() = nfcOn && bluetoothAllowed && bluetoothOn
}

/** What the buttons of the wizard do. */
internal class Libre2WizardActions(
    val onNext: () -> Unit,
    val onBack: () -> Unit,
    val onClose: () -> Unit,
    val onTag: (Libre2Tag) -> Unit,
    /** Scans the emulated sensor, or null with a real one. True puts a new sensor on first. */
    val onScanEmulated: ((putOnNew: Boolean) -> Unit)?
)

/**
 * The wizard that starts or connects a sensor, in the frame of the pump wizards ([WizardScreen]) like the Dexcom G7
 * one. What it does is in [Libre2WizardState].
 */
@Composable
internal fun Libre2ScanWizard(
    state: Libre2WizardState,
    scanning: Boolean,
    phone: Libre2Phone,
    actions: Libre2WizardActions,
    setToolbarConfig: (ToolbarConfig) -> Unit
) {
    val emulated = actions.onScanEmulated != null
    val read = { readPhoneState(phone, emulated) }
    var ready by remember { mutableStateOf(read()) }
    // The user can come back from the phone's settings, where NFC or Bluetooth was turned on.
    LifecycleResumeEffect(Unit) {
        ready = read()
        onPauseOrDispose { }
    }
    // On for the whole wizard, also on the steps that take no scan: a phone that still touches the sensor would else get
    // the tag again from Android, as a new scan. It also keeps the sensor from the Libre app.
    if (!emulated && ready.nfcOn) phone.NfcReader(actions.onTag)

    WizardScreen(
        currentStep = state.step,
        totalSteps = Libre2WizardStep.entries.size,
        currentStepIndex = state.step.ordinal,
        canGoBack = !scanning,
        onBack = actions.onClose,
        cancelDialogTitle = stringResource(Libre2Strings.libre2_start),
        cancelDialogText = stringResource(Libre2Strings.libre2_wizard_leave),
        askBeforeLeaving = state.askBeforeLeaving,
        title = stringResource(Libre2Strings.libre2_start),
        setToolbarConfig = setToolbarConfig
    ) { step, onCancel ->
        when (step) {
            Libre2WizardStep.PREPARE -> PrepareStep(ready, phone, onChanged = { ready = read() }, onNext = actions.onNext, onCancel = onCancel)
            Libre2WizardStep.READ    -> ScanStep(state, scanning, ready, phone, Libre2Strings.libre2_wizard_read_title, Libre2Strings.libre2_wizard_read_text, actions)
            Libre2WizardStep.CONFIRM -> ConfirmStep(state, scanning, actions)
            Libre2WizardStep.WRITE   -> ScanStep(state, scanning, ready, phone, Libre2Strings.libre2_wizard_write_title, Libre2Strings.libre2_wizard_write_text, actions)
            Libre2WizardStep.DONE    -> DoneStep(state, onClose = actions.onClose)
        }
    }
}

private fun readPhoneState(phone: Libre2Phone, emulated: Boolean): PhoneState {
    if (emulated) return PhoneState(hasNfc = true, nfcOn = true, bluetoothAllowed = true, bluetoothOn = true)
    val nfcOn = phone.isNfcOn()
    return PhoneState(hasNfc = nfcOn != null, nfcOn = nfcOn == true, bluetoothAllowed = phone.isBluetoothAllowed(), bluetoothOn = phone.isBluetoothOn())
}

@Composable
private fun PrepareStep(ready: PhoneState, phone: Libre2Phone, onChanged: () -> Unit, onNext: () -> Unit, onCancel: () -> Unit) {
    val turnBluetoothOn = rememberBluetoothEnableRequest { onChanged() }
    val requestPermission = phone.rememberPermissionRequest(onChanged)
    WizardStepLayout(
        primaryButton = WizardButton(stringResource(CoreUiStrings.next), onNext, enabled = ready.all),
        secondaryButton = WizardButton(stringResource(CoreUiStrings.cancel), onCancel)
    ) {
        StepTitle(Libre2Strings.libre2_wizard_prepare_title)
        Body(stringResource(Libre2Strings.libre2_wizard_prepare_text))
        Body(stringResource(Libre2Strings.libre2_only_one_app))
        NfcRequirement(ready, phone::openNfcSettings)
        when {
            // Android lets an app ask for Bluetooth only with the permission.
            !ready.bluetoothAllowed -> Missing(Libre2Strings.libre2_wizard_permission, Libre2Strings.libre2_wizard_allow, requestPermission)
            !ready.bluetoothOn      -> Missing(Libre2Strings.libre2_state_bluetooth_off, Libre2Strings.libre2_wizard_turn_on, turnBluetoothOn)
            else                    -> Ready(stringResource(Libre2Strings.libre2_wizard_bluetooth_on))
        }
    }
}

@Composable
private fun NfcRequirement(ready: PhoneState, onOpenSettings: () -> Unit) {
    when {
        !ready.hasNfc -> Missing(Libre2Strings.libre2_nfc_missing, null, null)
        !ready.nfcOn  -> Missing(Libre2Strings.libre2_nfc_off, Libre2Strings.libre2_open_nfc_settings, onOpenSettings)
        else          -> Ready(stringResource(Libre2Strings.libre2_wizard_nfc_on))
    }
}

/** Both scans. The first one only reads, the second one has the user's yes. A failed scan stays here with its reason. */
@Composable
private fun ScanStep(
    state: Libre2WizardState,
    scanning: Boolean,
    ready: PhoneState,
    phone: Libre2Phone,
    title: TextRef,
    text: TextRef,
    actions: Libre2WizardActions
) {
    KeepScreenOnEffect()
    WizardStepLayout(secondaryButton = WizardButton(stringResource(CoreUiStrings.back), actions.onBack, enabled = !scanning)) {
        StepTitle(title)
        state.asked?.takeIf { state.step == Libre2WizardStep.WRITE }?.let { SerialCard(it.serial) }
        Body(stringResource(text))
        if (!ready.nfcOn) NfcRequirement(ready, phone::openNfcSettings)
        else if (scanning) Busy(stringResource(Libre2Strings.libre2_scan_reading))
        else Body(stringResource(Libre2Strings.libre2_scan_hold))
        state.failure?.let { Problem(stringResource(failureText(it))) }
        if (state.pairingFailed) Problem(stringResource(Libre2Strings.libre2_wizard_pairing_failed))
        actions.onScanEmulated?.let { scan ->
            Body(stringResource(Libre2Strings.libre2_emulated_scan_text))
            Button(onClick = { scan(false) }, enabled = !scanning, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Libre2Strings.libre2_scan)) }
            // The second scan is for the sensor the user agreed to.
            if (state.step == Libre2WizardStep.READ)
                OutlinedButton(onClick = { scan(true) }, enabled = !scanning, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Libre2Strings.libre2_emulated_scan_new)) }
        }
    }
}

/** The last look before something changes on the sensor. */
@Composable
private fun ConfirmStep(state: Libre2WizardState, scanning: Boolean, actions: Libre2WizardActions) {
    val asked = state.asked ?: return
    WizardStepLayout(
        primaryButton = WizardButton(stringResource(CoreUiStrings.next), actions.onNext, enabled = !scanning),
        secondaryButton = WizardButton(stringResource(CoreUiStrings.back), actions.onBack, enabled = !scanning)
    ) {
        StepTitle(if (asked.activate) Libre2Strings.libre2_consent_activate_title else Libre2Strings.libre2_consent_pair_title)
        if (state.otherSensor) Warning(stringResource(Libre2Strings.libre2_wizard_other_sensor))
        SerialCard(asked.serial)
        Body(stringResource(if (asked.activate) Libre2Strings.libre2_consent_activate else Libre2Strings.libre2_consent_pair))
        if (asked.pair) Warning(stringResource(Libre2Strings.libre2_consent_other_apps))
        Body(stringResource(Libre2Strings.libre2_consent_nothing_yet))
    }
}

@Composable
private fun DoneStep(state: Libre2WizardState, onClose: () -> Unit) {
    val result = state.result ?: return
    WizardStepLayout(primaryButton = WizardButton(stringResource(CoreUiStrings.finish), onClose)) {
        StepTitle(Libre2Strings.libre2_scan_ok_title)
        Ready(stringResource(Libre2Strings.libre2_scan_ok, result.serial, result.readings))
        if (result.activated) Ready(stringResource(Libre2Strings.libre2_scan_started))
        if (result.streaming) Ready(stringResource(Libre2Strings.libre2_scan_streaming))
    }
}

private fun failureText(failure: Libre2ScanFailure): TextRef = when (failure) {
    Libre2ScanFailure.NOT_ACTIVE  -> Libre2Strings.libre2_scan_failed_not_active
    Libre2ScanFailure.NOT_LIBRE   -> Libre2Strings.libre2_scan_failed_not_libre
    Libre2ScanFailure.UNSUPPORTED -> Libre2Strings.libre2_scan_failed_unsupported
    Libre2ScanFailure.READ_FAILED -> Libre2Strings.libre2_scan_failed_read
    Libre2ScanFailure.UNDECODED   -> Libre2Strings.libre2_scan_failed_undecoded
    Libre2ScanFailure.OTHER       -> Libre2Strings.libre2_scan_failed_other
}

@Composable
private fun SerialCard(serial: String) {
    AapsCard(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(AapsSpacing.extraLarge), horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
            Text(stringResource(Libre2Strings.libre2_serial), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(serial, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun StepTitle(text: TextRef) = Text(stringResource(text), style = MaterialTheme.typography.titleLarge)

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge)

@Composable
private fun Problem(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)

@Composable
private fun Ready(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = statusLevelToColor(StatusLevel.NORMAL))
        Body(text)
    }
}

@Composable
private fun Warning(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
        Icon(Icons.Filled.Warning, contentDescription = stringResource(CoreUiStrings.warning), tint = statusLevelToColor(StatusLevel.WARNING))
        Body(text)
    }
}

/** Something the phone needs first, with the button that fixes it. */
@Composable
private fun Missing(text: TextRef, button: TextRef?, onClick: (() -> Unit)?) {
    AapsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(AapsSpacing.extraLarge), verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
            Warning(stringResource(text))
            if (button != null && onClick != null) Button(onClick = onClick) { Text(stringResource(button)) }
        }
    }
}

@Composable
private fun Busy(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.large), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(AapsSpacing.xxLarge))
        Body(text)
    }
}
