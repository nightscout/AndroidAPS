package app.aaps.plugins.source.sibionics

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelUuid
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.compose.clearFocusOnTap
import app.aaps.core.ui.compose.qr.AapsQrScanner
import app.aaps.plugins.source.sibionics.keys.SibionicsPluginKey

/** P3 pairing screen: scan FF30 transmitters, decode a QR from the gallery, or enter details. */
class SibionicsSetupActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                SetupScreen(onPair = { pairing ->
                    SibionicsPairingRequest.submit(pairing)
                    finish()
                })
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SetupScreen(onPair: (SibionicsPairingRequest.Pairing) -> Unit) {
    val context = LocalContext.current
    val focusManager: FocusManager = LocalFocusManager.current
    val devices = remember { mutableStateListOf<DiscoveredDevice>() }
    var qrPayload by remember { mutableStateOf("") }
    var bleAddress by remember { mutableStateOf("") }
    var variant by remember { mutableStateOf(SibionicsPluginKey.VARIANT_EU) }
    var status by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var cameraActive by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            grants[Manifest.permission.BLUETOOTH_SCAN] == true && grants[Manifest.permission.BLUETOOTH_CONNECT] == true
        } else {
            true
        }
        if (granted) {
            status = context.getString(R.string.sibionics_scan_started)
            scanning = true
        } else {
            status = context.getString(R.string.sibionics_scan_permission_denied)
        }
    }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
        val sampleSize = SibionicsQrDecoder.sampleSizeFor(bounds.outWidth, bounds.outHeight)
        val bitmap = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sampleSize })
            }
        }.getOrNull()
        val pixels = if (bitmap != null) IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) } else null
        val decoded = if (pixels != null && bitmap != null) SibionicsQrDecoder.decode(pixels, bitmap.width, bitmap.height) else null
        if (decoded != null) qrPayload = decoded else status = context.getString(R.string.sibionics_qr_failed)
    }

    DisposableEffect(scanning) {
        if (!scanning) return@DisposableEffect onDispose { }
        val scanner = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            scanning = false
            status = context.getString(R.string.sibionics_bluetooth_unavailable)
            return@DisposableEffect onDispose { }
        }
        val callback = object : ScanCallback() {
            @SuppressLint("MissingPermission")
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = runCatching { result.device.name }.getOrNull().orEmpty()
                val device = DiscoveredDevice(name, result.device.address)
                if (device.address !in devices.map { it.address }) devices.add(device)
            }
        }
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SibionicsConstants.SERVICE_FF30)).build()
        runCatching { scanner.startScan(listOf(filter), ScanSettings.Builder().build(), callback) }
            .onFailure {
                scanning = false
                status = context.getString(R.string.sibionics_scan_permission_denied)
            }
        onDispose {
            runCatching { scanner.stopScan(callback) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .clearFocusOnTap(focusManager),
    ) {
        Text(stringResource(R.string.sibionics_setup_title), style = MaterialTheme.typography.titleLarge)
        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = { cameraActive = !cameraActive },
        ) {
            Text(stringResource(if (cameraActive) R.string.sibionics_qr_stop_camera else R.string.sibionics_qr_from_camera))
        }
        if (cameraActive) {
            AapsQrScanner(
                onScanned = { decoded ->
                    qrPayload = decoded
                    cameraActive = false
                    status = context.getString(R.string.sibionics_qr_scanned)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp),
            )
        }
        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    permissionLauncher.launch(
                        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
                    )
                } else {
                    status = context.getString(R.string.sibionics_scan_started)
                    scanning = true
                }
            },
        ) { Text(stringResource(R.string.sibionics_scan)) }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
        LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
            items(devices, key = { it.address }) { device ->
                Text(
                    text = "${device.name} · ${device.address}",
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            bleAddress = device.address
                            if (qrPayload.isBlank()) qrPayload = device.name
                            scanning = false
                        }
                        .padding(12.dp),
                )
            }
        }
        OutlinedTextField(
            value = qrPayload,
            onValueChange = { qrPayload = it },
            label = { Text(stringResource(R.string.sibionics_qr_payload)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Button(onClick = { galleryLauncher.launch("image/*") }) { Text(stringResource(R.string.sibionics_qr_from_gallery)) }
        OutlinedTextField(
            value = bleAddress,
            onValueChange = { bleAddress = it },
            label = { Text(stringResource(R.string.sibionics_ble_address)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        var expanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
            OutlinedTextField(
                value = variant,
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(R.string.sibionics_variant)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier.menuAnchor().fillMaxWidth(),
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                listOf(
                    SibionicsPluginKey.VARIANT_EU,
                    SibionicsPluginKey.VARIANT_HEMATONIX,
                    SibionicsPluginKey.VARIANT_CHINESE,
                    SibionicsPluginKey.VARIANT_SIBIONICS2,
                    SibionicsPluginKey.VARIANT_GS3,
                ).forEach { id ->
                    DropdownMenuItem(
                        text = { Text(id) },
                        onClick = { variant = id; expanded = false },
                    )
                }
            }
        }
        Button(
            modifier = Modifier.fillMaxWidth(),
            enabled = qrPayload.isNotBlank(),
            onClick = { onPair(SibionicsPairingRequest.Pairing(qrPayload, bleAddress, variant)) },
        ) { Text(stringResource(R.string.sibionics_pair)) }
    }
}

private data class DiscoveredDevice(val name: String, val address: String)
