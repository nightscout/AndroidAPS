package app.aaps.plugins.source.libre2.compose

import android.content.Context
import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.plugins.source.libre2.Libre2Consent
import app.aaps.plugins.source.libre2.Libre2ScanFailure
import app.aaps.plugins.source.libre2.Libre2ScanOutcome
import app.aaps.plugins.source.libre2.R
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.dialogs.OkDialog
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.pump.BlePreCheckHost
import app.aaps.core.ui.R as CoreUiR

/** How much text a share may carry, so a long log cannot break the send. */
private const val MAX_SHARED_CHARACTERS = 200_000

/** The screens that take the place of each other in the plugin tab. */
private enum class Libre2Page { MAIN, HISTORY, LOG }

class Libre2ComposeContent(
    private val pluginName: String,
    private val blePreCheck: BlePreCheck
) : ComposablePluginContent {

    @Composable
    override fun Render(
        setToolbarConfig: (ToolbarConfig) -> Unit,
        onNavigateBack: () -> Unit,
        onSettings: (() -> Unit)?
    ) {
        val viewModel: Libre2ViewModel = metroViewModel()
        val states by viewModel.sensorStates.collectAsStateWithLifecycle()
        val selectedSerial by viewModel.selectedSerial.collectAsStateWithLifecycle()
        val scanning by viewModel.scanning.collectAsStateWithLifecycle()
        val historyTitle = stringResource(R.string.libre2_bg_history)
        val logTitle = stringResource(R.string.libre2_log)
        val readings by viewModel.readings.collectAsStateWithLifecycle()
        val context = LocalContext.current

        var page by remember { mutableStateOf(Libre2Page.MAIN) }
        var logReloads by remember { mutableIntStateOf(0) }
        var logLines by remember { mutableStateOf(emptyList<String>()) }
        var showScan by remember { mutableStateOf(false) }
        // Set for the scan after the user agreed to start or pair a sensor. Only that scan writes, and only to that sensor.
        var consent by remember { mutableStateOf<Libre2Consent?>(null) }
        var removeSerial by remember { mutableStateOf<String?>(null) }
        var result by remember { mutableStateOf<Libre2ScanOutcome?>(null) }

        BackHandler(enabled = page != Libre2Page.MAIN) { page = Libre2Page.MAIN }

        LaunchedEffect(page) {
            setToolbarConfig(
                ToolbarConfig(
                    title = when (page) {
                        Libre2Page.MAIN    -> pluginName
                        Libre2Page.HISTORY -> historyTitle
                        Libre2Page.LOG     -> logTitle
                    },
                    navigationIcon = {
                        IconButton(onClick = { if (page != Libre2Page.MAIN) page = Libre2Page.MAIN else onNavigateBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiR.string.back))
                        }
                    },
                    actions = {
                        if (page == Libre2Page.LOG) {
                            IconButton(onClick = { logReloads++ }) {
                                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.libre2_log_refresh))
                            }
                            IconButton(
                                enabled = logLines.isNotEmpty(),
                                onClick = { shareLog(context, logLines.joinToString("\n").takeLast(MAX_SHARED_CHARACTERS)) }
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.libre2_log_share))
                            }
                        } else {
                            onSettings?.let { action ->
                                IconButton(onClick = action) {
                                    Icon(Icons.Filled.Settings, contentDescription = stringResource(CoreUiR.string.settings))
                                }
                            }
                        }
                    }
                )
            )
        }

        LaunchedEffect(viewModel) {
            viewModel.events.collect { event ->
                when (event) {
                    is Libre2Event.ScanDone -> {
                        showScan = false
                        consent = null
                        result = event.outcome
                    }
                }
            }
        }

        // Asks to turn on Bluetooth and grant the permissions when needed.
        BlePreCheckHost(blePreCheck = blePreCheck)

        when (page) {
            Libre2Page.MAIN    -> Unit

            Libre2Page.HISTORY -> {
                Libre2HistoryScreen(readings = readings, formatDate = viewModel::dateAndTime)
                return
            }

            Libre2Page.LOG     -> {
                val logViewModel: Libre2LogViewModel = metroViewModel()
                Libre2LogScreen(viewModel = logViewModel, reloads = logReloads, onLinesChanged = { logLines = it })
                return
            }
        }

        Libre2SensorPager(
            states = states,
            selectedSerial = selectedSerial,
            onSelectSensor = viewModel::selectSensor,
            formatDate = viewModel::dateAndTime,
            onHistory = { page = Libre2Page.HISTORY },
            onLog = { page = Libre2Page.LOG },
            onScan = { showScan = true },
            onReconnect = viewModel::reconnect,
            onRemove = { removeSerial = it }
        )

        if (showScan) NfcScanDialog(
            scanning = scanning,
            onTag = { viewModel.onTag(it, consent) },
            onDismiss = {
                showScan = false
                consent = null
            }
        )

        removeSerial?.let { serial ->
            OkCancelDialog(
                title = stringResource(R.string.libre2_remove_sensor),
                message = stringResource(R.string.libre2_remove_confirm, serial),
                onConfirm = {
                    removeSerial = null
                    viewModel.removeSensor(serial)
                },
                onDismiss = { removeSerial = null }
            )
        }

        when (val outcome = result) {
            is Libre2ScanOutcome.Success -> {
                val lines = buildList {
                    add(stringResource(R.string.libre2_scan_ok, outcome.serial, outcome.readings))
                    if (outcome.activated) add(stringResource(R.string.libre2_scan_started))
                    if (outcome.streaming) add(stringResource(R.string.libre2_scan_streaming))
                }
                OkDialog(title = stringResource(R.string.libre2_scan_ok_title), message = lines.joinToString("\n"), onDismiss = { result = null })
            }

            is Libre2ScanOutcome.NeedsConsent -> OkCancelDialog(
                title = stringResource(if (outcome.activate) R.string.libre2_consent_activate_title else R.string.libre2_consent_pair_title),
                message = stringResource(if (outcome.activate) R.string.libre2_consent_activate else R.string.libre2_consent_pair, outcome.serial),
                onConfirm = {
                    result = null
                    consent = outcome.consent
                    showScan = true
                },
                onDismiss = { result = null }
            )

            is Libre2ScanOutcome.Failure      -> OkDialog(
                title = stringResource(R.string.libre2_scan_failed_title),
                message = stringResource(
                    when (outcome.reason) {
                        Libre2ScanFailure.NOT_ACTIVE  -> R.string.libre2_scan_failed_not_active
                        Libre2ScanFailure.NOT_LIBRE   -> R.string.libre2_scan_failed_not_libre
                        Libre2ScanFailure.UNSUPPORTED -> R.string.libre2_scan_failed_unsupported
                        Libre2ScanFailure.READ_FAILED -> R.string.libre2_scan_failed_read
                        Libre2ScanFailure.OTHER       -> R.string.libre2_scan_failed_other
                    }
                ),
                onDismiss = { result = null }
            )

            null                              -> Unit
        }
    }
}

/** Opens the Android share sheet with the log as plain text. */
private fun shareLog(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.libre2_log_share)))
}

/**
 * Keeps NFC reader mode on while the dialog is open. Reader mode sends the tag to us instead of
 * the Libre app, and only reads NFC-V tags, which is what the sensor is.
 */
@Composable
private fun NfcScanDialog(scanning: Boolean, onTag: (Tag) -> Unit, onDismiss: () -> Unit) {
    val activity = LocalActivity.current
    val adapter = remember(activity) { activity?.let { NfcAdapter.getDefaultAdapter(it) } }
    val enabled = adapter?.isEnabled == true

    if (activity != null && adapter != null && enabled) {
        DisposableEffect(activity, adapter) {
            adapter.enableReaderMode(
                activity,
                { tag -> onTag(tag) },
                NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
                null
            )
            onDispose { adapter.disableReaderMode(activity) }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!scanning) onDismiss() },
        title = { Text(stringResource(R.string.libre2_scan_title)) },
        text = {
            Column {
                val message = when {
                    adapter == null -> R.string.libre2_nfc_missing
                    !enabled        -> R.string.libre2_nfc_off
                    scanning        -> R.string.libre2_scan_reading
                    else            -> R.string.libre2_scan_hold
                }
                Text(stringResource(message))
                if (scanning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = AapsSpacing.extraLarge))
            }
        },
        confirmButton = {
            if (adapter != null && !enabled) {
                TextButton(onClick = { activity?.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }) {
                    Text(stringResource(R.string.libre2_open_nfc_settings))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !scanning) { Text(stringResource(CoreUiR.string.cancel)) }
        }
    )
}
