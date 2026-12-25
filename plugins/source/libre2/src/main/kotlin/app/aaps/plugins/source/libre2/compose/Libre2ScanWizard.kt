package app.aaps.plugins.source.libre2.compose

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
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
import app.aaps.plugins.source.libre2.Libre2ScanFailure
import app.aaps.plugins.source.libre2.R
import app.aaps.core.ui.R as CoreUiR

private val BLUETOOTH_PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)

/** What the phone has ready for a scan. */
private data class PhoneState(val hasNfc: Boolean, val nfcOn: Boolean, val bluetoothAllowed: Boolean, val bluetoothOn: Boolean) {

    val ready: Boolean get() = nfcOn && bluetoothAllowed && bluetoothOn
}

/** What the buttons of the wizard do. */
internal class Libre2WizardActions(
    val onNext: () -> Unit,
    val onBack: () -> Unit,
    val onClose: () -> Unit,
    val onTag: (Tag) -> Unit,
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
    isBluetoothOn: () -> Boolean,
    actions: Libre2WizardActions,
    setToolbarConfig: (ToolbarConfig) -> Unit
) {
    val context = LocalContext.current
    val emulated = actions.onScanEmulated != null
    val read = { readPhoneState(context, emulated, isBluetoothOn) }
    var phone by remember { mutableStateOf(read()) }
    // The user can come back from the phone's settings, where NFC or Bluetooth was turned on.
    LifecycleResumeEffect(Unit) {
        phone = read()
        onPauseOrDispose { }
    }
    if (!emulated && phone.nfcOn) NfcReaderEffect(actions.onTag)

    WizardScreen(
        currentStep = state.step,
        totalSteps = Libre2WizardStep.entries.size,
        currentStepIndex = state.step.ordinal,
        canGoBack = !scanning,
        onBack = actions.onClose,
        cancelDialogTitle = stringResource(R.string.libre2_start),
        cancelDialogText = stringResource(R.string.libre2_wizard_leave),
        askBeforeLeaving = state.askBeforeLeaving,
        title = stringResource(R.string.libre2_start),
        setToolbarConfig = setToolbarConfig
    ) { step, onCancel ->
        when (step) {
            Libre2WizardStep.PREPARE -> PrepareStep(phone, onChanged = { phone = read() }, onNext = actions.onNext, onCancel = onCancel)
            Libre2WizardStep.READ    -> ScanStep(state, scanning, phone, R.string.libre2_wizard_read_title, R.string.libre2_wizard_read_text, actions)
            Libre2WizardStep.CONFIRM -> ConfirmStep(state, scanning, actions)
            Libre2WizardStep.WRITE   -> ScanStep(state, scanning, phone, R.string.libre2_wizard_write_title, R.string.libre2_wizard_write_text, actions)
            Libre2WizardStep.DONE    -> DoneStep(state, onClose = actions.onClose)
        }
    }
}

private fun readPhoneState(context: Context, emulated: Boolean, isBluetoothOn: () -> Boolean): PhoneState {
    if (emulated) return PhoneState(hasNfc = true, nfcOn = true, bluetoothAllowed = true, bluetoothOn = true)
    val adapter = NfcAdapter.getDefaultAdapter(context)
    return PhoneState(
        hasNfc = adapter != null,
        nfcOn = adapter?.isEnabled == true,
        bluetoothAllowed = BLUETOOTH_PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED },
        bluetoothOn = isBluetoothOn()
    )
}

/**
 * Gives the sensor to AAPS, not to the Libre app. On for the whole wizard, also on the steps that take no scan:
 * a phone that still touches the sensor would else get the tag again from Android, as a new scan.
 */
@Composable
private fun NfcReaderEffect(onTag: (Tag) -> Unit) {
    val activity = LocalActivity.current ?: return
    val currentOnTag by rememberUpdatedState(onTag)
    DisposableEffect(activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity)
        adapter?.enableReaderMode(
            activity,
            { tag -> currentOnTag(tag) },
            NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
            null
        )
        onDispose { adapter?.disableReaderMode(activity) }
    }
}

@Composable
private fun PrepareStep(phone: PhoneState, onChanged: () -> Unit, onNext: () -> Unit, onCancel: () -> Unit) {
    val turnBluetoothOn = rememberBluetoothEnableRequest { onChanged() }
    val requestPermission = rememberBluetoothPermissionRequest(onChanged)
    WizardStepLayout(
        primaryButton = WizardButton(stringResource(CoreUiR.string.next), onNext, enabled = phone.ready),
        secondaryButton = WizardButton(stringResource(CoreUiR.string.cancel), onCancel)
    ) {
        StepTitle(R.string.libre2_wizard_prepare_title)
        Body(stringResource(R.string.libre2_wizard_prepare_text))
        Body(stringResource(R.string.libre2_only_one_app))
        NfcRequirement(phone)
        when {
            // Android lets an app ask for Bluetooth only with the permission.
            !phone.bluetoothAllowed -> Missing(R.string.libre2_wizard_permission, R.string.libre2_wizard_allow, requestPermission)
            !phone.bluetoothOn      -> Missing(R.string.libre2_state_bluetooth_off, R.string.libre2_wizard_turn_on, turnBluetoothOn)
            else                    -> Ready(stringResource(R.string.libre2_wizard_bluetooth_on))
        }
    }
}

@Composable
private fun NfcRequirement(phone: PhoneState) {
    val context = LocalContext.current
    when {
        !phone.hasNfc -> Missing(R.string.libre2_nfc_missing, null, null)
        !phone.nfcOn  -> Missing(R.string.libre2_nfc_off, R.string.libre2_open_nfc_settings) { context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }
        else          -> Ready(stringResource(R.string.libre2_wizard_nfc_on))
    }
}

/** Both scans. The first one only reads, the second one has the user's yes. A failed scan stays here with its reason. */
@Composable
private fun ScanStep(
    state: Libre2WizardState,
    scanning: Boolean,
    phone: PhoneState,
    @StringRes title: Int,
    @StringRes text: Int,
    actions: Libre2WizardActions
) {
    KeepScreenOnEffect()
    WizardStepLayout(secondaryButton = WizardButton(stringResource(CoreUiR.string.back), actions.onBack, enabled = !scanning)) {
        StepTitle(title)
        state.asked?.takeIf { state.step == Libre2WizardStep.WRITE }?.let { SerialCard(it.serial) }
        Body(stringResource(text))
        if (!phone.nfcOn) NfcRequirement(phone)
        else if (scanning) Busy(stringResource(R.string.libre2_scan_reading))
        else Body(stringResource(R.string.libre2_scan_hold))
        state.failure?.let { Problem(stringResource(failureText(it))) }
        if (state.pairingFailed) Problem(stringResource(R.string.libre2_wizard_pairing_failed))
        actions.onScanEmulated?.let { scan ->
            Body(stringResource(R.string.libre2_emulated_scan_text))
            Button(onClick = { scan(false) }, enabled = !scanning, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.libre2_scan)) }
            // The second scan is for the sensor the user agreed to.
            if (state.step == Libre2WizardStep.READ)
                OutlinedButton(onClick = { scan(true) }, enabled = !scanning, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.libre2_emulated_scan_new)) }
        }
    }
}

/** The last look before something changes on the sensor. */
@Composable
private fun ConfirmStep(state: Libre2WizardState, scanning: Boolean, actions: Libre2WizardActions) {
    val asked = state.asked ?: return
    WizardStepLayout(
        primaryButton = WizardButton(stringResource(CoreUiR.string.next), actions.onNext, enabled = !scanning),
        secondaryButton = WizardButton(stringResource(CoreUiR.string.back), actions.onBack, enabled = !scanning)
    ) {
        StepTitle(if (asked.activate) R.string.libre2_consent_activate_title else R.string.libre2_consent_pair_title)
        if (state.otherSensor) Warning(stringResource(R.string.libre2_wizard_other_sensor))
        SerialCard(asked.serial)
        Body(stringResource(if (asked.activate) R.string.libre2_consent_activate else R.string.libre2_consent_pair))
        if (asked.pair) Warning(stringResource(R.string.libre2_consent_other_apps))
        Body(stringResource(R.string.libre2_consent_nothing_yet))
    }
}

@Composable
private fun DoneStep(state: Libre2WizardState, onClose: () -> Unit) {
    val result = state.result ?: return
    WizardStepLayout(primaryButton = WizardButton(stringResource(CoreUiR.string.finish), onClose)) {
        StepTitle(R.string.libre2_scan_ok_title)
        Ready(stringResource(R.string.libre2_scan_ok, result.serial, result.readings))
        if (result.activated) Ready(stringResource(R.string.libre2_scan_started))
        if (result.streaming) Ready(stringResource(R.string.libre2_scan_streaming))
    }
}

/** Asks for the Bluetooth permission. Android stops asking after two refusals: then the app settings open instead. */
@Composable
private fun rememberBluetoothPermissionRequest(onAnswer: () -> Unit): () -> Unit {
    val activity = LocalActivity.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        onAnswer()
        if (activity != null && granted.any { (permission, allowed) -> !allowed && !activity.shouldShowRequestPermissionRationale(permission) })
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
    }
    return { launcher.launch(BLUETOOTH_PERMISSIONS) }
}

@StringRes
private fun failureText(failure: Libre2ScanFailure): Int = when (failure) {
    Libre2ScanFailure.NOT_ACTIVE  -> R.string.libre2_scan_failed_not_active
    Libre2ScanFailure.NOT_LIBRE   -> R.string.libre2_scan_failed_not_libre
    Libre2ScanFailure.UNSUPPORTED -> R.string.libre2_scan_failed_unsupported
    Libre2ScanFailure.READ_FAILED -> R.string.libre2_scan_failed_read
    Libre2ScanFailure.UNDECODED   -> R.string.libre2_scan_failed_undecoded
    Libre2ScanFailure.OTHER       -> R.string.libre2_scan_failed_other
}

@Composable
private fun SerialCard(serial: String) {
    AapsCard(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(AapsSpacing.extraLarge), horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
            Text(stringResource(R.string.libre2_serial), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(serial, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun StepTitle(@StringRes text: Int) = Text(stringResource(text), style = MaterialTheme.typography.titleLarge)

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
        Icon(Icons.Filled.Warning, contentDescription = stringResource(CoreUiR.string.warning), tint = statusLevelToColor(StatusLevel.WARNING))
        Body(text)
    }
}

/** Something the phone needs first, with the button that fixes it. */
@Composable
private fun Missing(@StringRes text: Int, @StringRes button: Int?, onClick: (() -> Unit)?) {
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
