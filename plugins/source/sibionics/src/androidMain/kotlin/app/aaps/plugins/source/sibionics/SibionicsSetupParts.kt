package app.aaps.plugins.source.sibionics

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelUuid
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.qr.AapsQrScanner
import app.aaps.core.ui.R as CoreUiR

/** A Bluetooth device seen while the pairing wizard scans. */
internal data class DiscoveredDevice(val name: String, val address: String)

/**
 * Reads one printed code. The camera is on from the start, so the user only has to point the phone
 * at the code. A photo and typing by hand are the two other ways, behind two small buttons.
 *
 * @param error shown under the camera, for example when the code read is not the wanted one
 * @param typedLabel label of the field in the "type by hand" dialog
 */
@Composable
internal fun CodeScanner(
    typedLabel: String,
    error: String?,
    onCode: (String) -> Unit,
) {
    val context = LocalContext.current
    var photoFailed by remember { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val decoded = decodeCodeFromPhoto(context, uri)
        photoFailed = decoded == null
        if (decoded != null) onCode(decoded)
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)) {
        AapsQrScanner(
            onScanned = { decoded ->
                photoFailed = false
                onCode(decoded)
            },
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(CAMERA_ASPECT_RATIO)
                .clip(MaterialTheme.shapes.medium),
        )
        val message = if (photoFailed) stringResource(R.string.sibionics_qr_failed) else error
        if (message != null) {
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { galleryLauncher.launch("image/*") }) { Text(stringResource(R.string.sibionics_qr_from_gallery)) }
            TextButton(onClick = { typing = true }) { Text(stringResource(R.string.sibionics_type_by_hand)) }
        }
    }
    if (typing) {
        TextEntryDialog(
            label = typedLabel,
            onConfirm = { text ->
                typing = false
                photoFailed = false
                onCode(text)
            },
            onDismiss = { typing = false },
        )
    }
}

/**
 * A small dialog with one text field, for a value the user types instead of scanning.
 * OK is off while [isValid] says no.
 */
@Composable
internal fun TextEntryDialog(
    label: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    isValid: (String) -> Boolean = { it.isNotBlank() },
) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(label) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(enabled = isValid(text), onClick = { onConfirm(text.trim()) }) { Text(stringResource(CoreUiR.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(CoreUiR.string.cancel)) } },
    )
}

/** One found Bluetooth device in a list where one device is picked. */
@Composable
internal fun DeviceRow(device: DiscoveredDevice, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = AapsSpacing.medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.large),
    ) {
        Icon(imageVector = Icons.Filled.Bluetooth, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(device.name.ifBlank { device.address }, style = MaterialTheme.typography.bodyLarge)
            Text(device.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        RadioButton(selected = selected, onClick = null)
    }
}

/** Reads a code from a photo. A large photo is read at a smaller size, so it fits in memory. */
private fun decodeCodeFromPhoto(context: Context, uri: Uri): String? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
    val sampleSize = SibionicsQrDecoder.sampleSizeFor(bounds.outWidth, bounds.outHeight)
    val bitmap = runCatching {
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sampleSize })
        }
    }.getOrNull() ?: return null
    return SibionicsQrDecoder.decode(bitmap)
}

/**
 * Scans for Bluetooth devices while [active] is true. With [sibionicsServiceOnly] the phone
 * reports only devices that advertise the Sibionics service; without it every device is
 * reported, so a transmitter can be found by its name alone.
 */
@Composable
internal fun BluetoothScan(
    active: Boolean,
    sibionicsServiceOnly: Boolean,
    onDevice: (DiscoveredDevice) -> Unit,
    onUnavailable: () -> Unit,
) {
    val context = LocalContext.current
    val currentOnDevice by rememberUpdatedState(onDevice)
    val currentOnUnavailable by rememberUpdatedState(onUnavailable)
    DisposableEffect(active, sibionicsServiceOnly) {
        if (!active) return@DisposableEffect onDispose { }
        val scanner = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            currentOnUnavailable()
            return@DisposableEffect onDispose { }
        }
        val callback = object : ScanCallback() {
            @SuppressLint("MissingPermission")
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull()
                currentOnDevice(DiscoveredDevice(name.orEmpty(), result.device.address))
            }
        }
        val filters = if (sibionicsServiceOnly) {
            listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(SibionicsConstants.SERVICE_FF30)).build())
        } else {
            emptyList()
        }
        runCatching { scanner.startScan(filters, ScanSettings.Builder().build(), callback) }
            .onFailure { currentOnUnavailable() }
        onDispose {
            runCatching { scanner.stopScan(callback) }
        }
    }
}

/** Width to height of the camera picture in the wizard. */
private const val CAMERA_ASPECT_RATIO = 4f / 3f
