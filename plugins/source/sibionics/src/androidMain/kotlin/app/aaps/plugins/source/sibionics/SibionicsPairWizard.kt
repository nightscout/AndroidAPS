package app.aaps.plugins.source.sibionics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.LabeledSwitch
import app.aaps.core.ui.compose.pump.BluetoothPermissionsHost
import app.aaps.core.ui.compose.pump.StepProgressIndicator
import app.aaps.core.ui.compose.pump.WizardButton
import app.aaps.core.ui.compose.pump.WizardStepLayout
import app.aaps.plugins.source.sibionics.keys.SibionicsPluginKey
import app.aaps.core.ui.R as CoreUiR

private enum class PairStep { SENSOR_CODE, SENSOR_TYPE, TRANSMITTER }

private val VARIANT_LABELS = listOf(
    SibionicsPluginKey.VARIANT_EU to R.string.sibionics_variant_eu,
    SibionicsPluginKey.VARIANT_HEMATONIX to R.string.sibionics_variant_hematonix,
    SibionicsPluginKey.VARIANT_CHINESE to R.string.sibionics_variant_chinese,
    SibionicsPluginKey.VARIANT_SIBIONICS2 to R.string.sibionics_variant_sibionics2,
    SibionicsPluginKey.VARIANT_GS3 to R.string.sibionics_variant_gs3,
)

/**
 * Pairing wizard, shown in place of the plugin screen. The steps follow Juggluco: the code on the
 * sensor, the sensor type, then the transmitter. A code read by the camera moves the wizard on by
 * itself, so the user does not press a button after a scan. No sensor type is marked at the start:
 * the code does not say the type, so the user has to choose it.
 *
 * @param onPair called with the finished pairing
 * @param onLeave called when the user leaves the wizard without pairing
 */
@Composable
internal fun SibionicsPairWizard(
    onPair: (SibionicsPairingRequest.Pairing) -> Unit,
    onLeave: () -> Unit,
) {
    var step by rememberSaveable { mutableStateOf(PairStep.SENSOR_CODE) }
    var sensorCode by rememberSaveable { mutableStateOf("") }
    var variant by rememberSaveable { mutableStateOf("") }

    val goBack = {
        when (step) {
            PairStep.SENSOR_CODE -> onLeave()
            PairStep.SENSOR_TYPE -> step = PairStep.SENSOR_CODE
            PairStep.TRANSMITTER -> step = PairStep.SENSOR_TYPE
        }
    }
    // System back goes one step back, and leaves the wizard only from the first step.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = true,
        onBackCompleted = goBack,
    )

    Column(modifier = Modifier.fillMaxSize()) {
        StepProgressIndicator(totalSteps = PairStep.entries.size, currentStep = step.ordinal)
        when (step) {
            PairStep.SENSOR_CODE -> SensorCodeStep(
                onCode = { code ->
                    SibionicsLog.i(SibionicsLog.TAG, "setup: sensor code read: ${SibionicsSetupCodes.readable(code)}")
                    sensorCode = code
                    step = PairStep.SENSOR_TYPE
                },
                onCancel = onLeave,
            )

            PairStep.SENSOR_TYPE -> SensorTypeStep(
                sensorCode = sensorCode,
                variant = variant,
                onVariantChange = { variant = it },
                onBack = goBack,
                onNext = { step = PairStep.TRANSMITTER },
            )

            PairStep.TRANSMITTER -> if (variant == SibionicsPluginKey.VARIANT_SIBIONICS2) {
                Sibionics2TransmitterStep(
                    sensorCode = sensorCode,
                    onBack = goBack,
                    onPair = { name, address, reset -> onPair(SibionicsPairingRequest.Pairing(sensorCode, address, variant, name, reset)) },
                )
            } else {
                PickTransmitterStep(
                    onBack = goBack,
                    onPair = { address -> onPair(SibionicsPairingRequest.Pairing(sensorCode, address, variant)) },
                )
            }
        }
    }
}

@Composable
private fun StepText(title: String, hint: String) {
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SensorCodeStep(onCode: (String) -> Unit, onCancel: () -> Unit) {
    var transmitterScanned by rememberSaveable { mutableStateOf(false) }
    WizardStepLayout(
        secondaryButton = WizardButton(text = stringResource(CoreUiR.string.cancel), onClick = onCancel),
    ) {
        StepText(stringResource(R.string.sibionics_step_sensor_title), stringResource(R.string.sibionics_step_sensor_hint))
        CodeScanner(
            typedLabel = stringResource(R.string.sibionics_qr_payload),
            error = if (transmitterScanned) stringResource(R.string.sibionics_sensor_code_is_transmitter) else null,
            onCode = { code ->
                // The sensor and the transmitter of a Sibionics 2 both carry a code. Only the sensor one fits here.
                transmitterScanned = SibionicsSetupCodes.isTransmitterCode(code)
                if (!transmitterScanned) onCode(code)
            },
        )
    }
}

@Composable
private fun SensorTypeStep(
    sensorCode: String,
    variant: String,
    onVariantChange: (String) -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    WizardStepLayout(
        primaryButton = WizardButton(text = stringResource(CoreUiR.string.next), onClick = onNext, enabled = variant.isNotEmpty()),
        secondaryButton = WizardButton(text = stringResource(CoreUiR.string.back), onClick = onBack),
    ) {
        StepText(stringResource(R.string.sibionics_step_type_title), stringResource(R.string.sibionics_step_type_hint))
        Column {
            VARIANT_LABELS.forEach { (id, label) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = variant == id, role = Role.RadioButton, onClick = { onVariantChange(id) })
                        .padding(vertical = AapsSpacing.large),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
                ) {
                    RadioButton(selected = variant == id, onClick = null)
                    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        Text(
            stringResource(R.string.sibionics_code_read, SibionicsSetupCodes.readable(sensorCode)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Sibionics 2: the user scans the code on the transmitter. The code names the transmitter, and
 * the wizard then finds its Bluetooth address by itself.
 */
@Composable
private fun Sibionics2TransmitterStep(
    sensorCode: String,
    onBack: () -> Unit,
    onPair: (name: String, address: String, reset: Boolean) -> Unit,
) {
    var transmitterName by rememberSaveable { mutableStateOf<String?>(null) }
    var address by rememberSaveable { mutableStateOf<String?>(null) }
    var resetTransmitter by rememberSaveable { mutableStateOf(true) }
    var wrongCode by rememberSaveable { mutableStateOf(false) }
    var typingAddress by rememberSaveable { mutableStateOf(false) }
    val name = transmitterName

    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(R.string.sibionics_pair),
            onClick = { if (name != null) address?.let { onPair(name, it, resetTransmitter) } },
            enabled = name != null && address != null,
        ),
        secondaryButton = WizardButton(text = stringResource(CoreUiR.string.back), onClick = onBack),
    ) {
        StepText(stringResource(R.string.sibionics_step_transmitter_title), stringResource(R.string.sibionics_step_transmitter_hint))
        if (name == null) {
            CodeScanner(
                typedLabel = stringResource(R.string.sibionics_transmitter_code),
                error = if (wrongCode) stringResource(R.string.sibionics_transmitter_code_wrong) else null,
                onCode = { code ->
                    // The sensor code scanned a second time is not the transmitter code.
                    val read = SibionicsSetupCodes.transmitterName(code)?.takeIf { code.trim() != sensorCode.trim() }
                    if (read != transmitterName || read == null) {
                        SibionicsLog.i(SibionicsLog.TAG, "setup: transmitter code read: ${SibionicsSetupCodes.readable(code)} -> ${read ?: "not a transmitter code"}")
                    }
                    wrongCode = read == null
                    transmitterName = read
                },
            )
        } else {
            Text(stringResource(R.string.sibionics_transmitter_name, name), style = MaterialTheme.typography.bodyLarge)
            val found = address
            if (found == null) {
                FindTransmitter(name = name, onFound = { address = it })
            } else {
                Text(stringResource(R.string.sibionics_transmitter_found, found), style = MaterialTheme.typography.bodyMedium)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { transmitterName = null; address = null }) { Text(stringResource(R.string.sibionics_scan_again)) }
                TextButton(onClick = { typingAddress = true }) { Text(stringResource(R.string.sibionics_type_address)) }
            }
        }
        LabeledSwitch(
            label = stringResource(R.string.sibionics_reset_transmitter),
            checked = resetTransmitter,
            onCheckedChange = { resetTransmitter = it },
        )
        Text(
            stringResource(R.string.sibionics_reset_transmitter_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (typingAddress) AddressDialog(onAddress = { address = it; typingAddress = false }, onDismiss = { typingAddress = false })
}

/** Looks over Bluetooth for the transmitter with this name and says so while it looks. */
@Composable
private fun FindTransmitter(name: String, onFound: (String) -> Unit) {
    var unavailable by remember { mutableStateOf(false) }
    BluetoothPermissionsHost(
        deniedContent = { requestAgain -> BluetoothDenied(requestAgain) },
        content = {
            BluetoothScan(
                active = !unavailable,
                sibionicsServiceOnly = false,
                onDevice = { device -> if (SibionicsSetupCodes.isTransmitter(device.name, name)) onFound(device.address) },
                onUnavailable = { unavailable = true },
            )
            if (unavailable) {
                Text(stringResource(R.string.sibionics_bluetooth_unavailable), color = MaterialTheme.colorScheme.error)
            } else {
                Searching(stringResource(R.string.sibionics_transmitter_searching))
            }
        },
    )
}

/** Other sensor types: the user picks the sensor from the Sibionics devices the phone sees. */
@Composable
private fun PickTransmitterStep(onBack: () -> Unit, onPair: (address: String) -> Unit) {
    val devices = remember { mutableStateListOf<DiscoveredDevice>() }
    var address by rememberSaveable { mutableStateOf<String?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    var typingAddress by rememberSaveable { mutableStateOf(false) }

    WizardStepLayout(
        primaryButton = WizardButton(
            text = stringResource(R.string.sibionics_pair),
            onClick = { address?.let(onPair) },
            enabled = address != null,
        ),
        secondaryButton = WizardButton(text = stringResource(CoreUiR.string.back), onClick = onBack),
    ) {
        StepText(stringResource(R.string.sibionics_step_bluetooth_title), stringResource(R.string.sibionics_step_bluetooth_hint))
        BluetoothPermissionsHost(
            deniedContent = { requestAgain -> BluetoothDenied(requestAgain) },
            content = {
                BluetoothScan(
                    active = !unavailable,
                    sibionicsServiceOnly = true,
                    onDevice = { device -> if (devices.none { it.address == device.address }) devices.add(device) },
                    onUnavailable = { unavailable = true },
                )
                if (unavailable) {
                    Text(stringResource(R.string.sibionics_bluetooth_unavailable), color = MaterialTheme.colorScheme.error)
                } else {
                    Searching(stringResource(CoreUiR.string.ble_scan_scanning))
                }
            },
        )
        devices.forEach { device ->
            DeviceRow(device = device, selected = device.address == address, onSelect = { address = device.address })
        }
        val typed = address?.takeIf { typedAddress -> devices.none { it.address == typedAddress } }
        if (typed != null) Text(stringResource(R.string.sibionics_transmitter_found, typed), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { typingAddress = true }) { Text(stringResource(R.string.sibionics_type_address)) }
    }
    if (typingAddress) AddressDialog(onAddress = { address = it; typingAddress = false }, onDismiss = { typingAddress = false })
}

@Composable
private fun Searching(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AapsSpacing.large)) {
        CircularProgressIndicator(modifier = Modifier.size(AapsSpacing.xxLarge))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun BluetoothDenied(requestAgain: () -> Unit) {
    Text(stringResource(R.string.sibionics_scan_permission_denied), color = MaterialTheme.colorScheme.error)
    TextButton(onClick = requestAgain) { Text(stringResource(CoreUiR.string.retry)) }
}

/** Asks for a Bluetooth address typed by hand. OK is off until the text is an address. */
@Composable
private fun AddressDialog(onAddress: (String) -> Unit, onDismiss: () -> Unit) {
    TextEntryDialog(
        label = stringResource(R.string.sibionics_ble_address),
        isValid = { text -> SibionicsConstants.normalizeBleAddress(text) != null },
        onConfirm = { text -> SibionicsConstants.normalizeBleAddress(text)?.let(onAddress) },
        onDismiss = onDismiss,
    )
}
