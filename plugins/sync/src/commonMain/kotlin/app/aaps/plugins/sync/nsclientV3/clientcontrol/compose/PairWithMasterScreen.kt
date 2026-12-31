package app.aaps.plugins.sync.nsclientV3.clientcontrol.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.clientcontrol.label
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.qrScannerAvailable
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.clearFocusOnTap
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.stringResource
import app.aaps.plugins.sync.SyncStrings

private const val PIN_LENGTH = 8

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairWithMasterScreen(
    onNavigateBack: () -> Unit,
    /** After a successful pairing. From the setup wizard it finishes the wizard. */
    onPaired: () -> Unit = onNavigateBack,
    /** Opens the scanner for the master's QR code. Null hides the button; it is hidden anyway where there is no camera. */
    onScanQr: (() -> Unit)? = null,
    viewModel: PairWithMasterViewModel = metroViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val clientRole by viewModel.clientRole.collectAsStateWithLifecycle()

    // Back from the scanner, which may have paired the phone.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshPairing() }

    // While the hello upload is in flight, swallow Back to keep the ViewModel (and therefore
    // viewModelScope) alive until publishHello() completes — otherwise the master never sees
    // the hello and the client is stuck Pending on the master side.
    // Swallow back while the pairing is being sent. NavigationBackHandler, not the androidx.activity
    // one: that is Android only.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = state is PairWithMasterViewModel.UiState.Sending,
        onBackCompleted = { /* swallow */ }
    )

    // After successful pair, drop back to the previous screen so the user lands wherever they came
    // from (or out of the setup wizard). Latched so a recomposition while state is still Success cannot
    // pop twice — the ViewModel's Success state is sticky, but onPaired is not idempotent.
    var navigated by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        if (state is PairWithMasterViewModel.UiState.Success && !navigated) {
            navigated = true
            onPaired()
        }
    }

    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text(stringResource(SyncStrings.pair_with_master_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiStrings.back))
                    }
                }
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            when (val s = state) {
                is PairWithMasterViewModel.UiState.AlreadyPaired -> AlreadyPairedContent(
                    masterInstallId = s.pairing.masterInstallId,
                    clientRole = clientRole,
                    onUnpair = viewModel::unpair,
                    onCancel = onNavigateBack
                )

                PairWithMasterViewModel.UiState.PinEntry         -> PinEntryContent(
                    onSubmit = viewModel::onPinEntered,
                    onScanQr = onScanQr?.takeIf { qrScannerAvailable }
                )

                PairWithMasterViewModel.UiState.Fetching         -> FetchingContent()

                is PairWithMasterViewModel.UiState.Confirming    -> ConfirmPairingDialog(
                    masterInstallId = s.payload.masterInstallId,
                    onConfirm = viewModel::confirmPair,
                    onCancel = viewModel::cancelConfirmation
                )

                PairWithMasterViewModel.UiState.Sending          -> SendingContent()

                is PairWithMasterViewModel.UiState.Error         -> ErrorContent(
                    reason = s.reason,
                    onScanQr = onScanQr?.takeIf { qrScannerAvailable },
                    onRetry = viewModel::resumePinEntry,
                    onCancel = onNavigateBack
                )

                PairWithMasterViewModel.UiState.Success          -> Unit // LaunchedEffect handles back-nav
            }
        }
    }
}

@Composable
private fun PinEntryContent(onSubmit: (String) -> Unit, onScanQr: (() -> Unit)?) {
    var pin by remember { mutableStateOf("") }
    val complete = pin.length == PIN_LENGTH
    val focusManager = LocalFocusManager.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clearFocusOnTap(focusManager)
            .padding(AapsSpacing.xxLarge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(SyncStrings.pair_with_master_pin_entry_title),
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = stringResource(SyncStrings.pair_with_master_pin_entry_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = AapsSpacing.medium)
        )
        OutlinedTextField(
            value = pin,
            // Filter to digits + cap at PIN_LENGTH up-front so the IME shows a clean count and the
            // submit gate stays simple — paste of "1234 5678" as shown on the master still produces 8 digits.
            onValueChange = { raw -> pin = raw.filter(Char::isDigit).take(PIN_LENGTH) },
            label = { Text(stringResource(SyncStrings.pair_with_master_pin_entry_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (complete) onSubmit(pin) }),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = AapsSpacing.large)
        )
        Button(
            onClick = { onSubmit(pin) },
            enabled = complete,
            modifier = Modifier
                .padding(top = AapsSpacing.large)
                .fillMaxWidth()
        ) {
            Text(stringResource(SyncStrings.pair_with_master_pin_entry_submit))
        }
        // The other way: the master shows a QR code that pairs (and sets up Nightscout) in one scan.
        onScanQr?.let {
            OutlinedButton(
                onClick = it,
                modifier = Modifier
                    .padding(top = AapsSpacing.medium)
                    .fillMaxWidth()
            ) {
                Text(stringResource(SyncStrings.client_setup_scan_button))
            }
        }
    }
}

@Composable
private fun FetchingContent() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(AapsSpacing.xxLarge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator()
        Text(
            text = stringResource(SyncStrings.pair_with_master_fetching),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = AapsSpacing.large)
        )
    }
}

@Composable
private fun SendingContent() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(AapsSpacing.xxLarge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator()
        Text(
            text = stringResource(SyncStrings.pair_with_master_sending),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = AapsSpacing.large)
        )
    }
}

@Composable
private fun ConfirmPairingDialog(
    masterInstallId: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(SyncStrings.pair_with_master_confirm_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(SyncStrings.pair_with_master_confirm_master, masterInstallId),
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = stringResource(SyncStrings.pair_with_master_confirm_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = AapsSpacing.medium)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(SyncStrings.pair_with_master_confirm_pair))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(CoreUiStrings.cancel))
            }
        }
    )
}

@Composable
internal fun ErrorContent(
    reason: PairWithMasterViewModel.ErrorReason,
    onScanQr: (() -> Unit)?,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val message = when (reason) {
        PairWithMasterViewModel.ErrorReason.WrongPin           -> stringResource(SyncStrings.pair_with_master_error_wrong_pin)
        PairWithMasterViewModel.ErrorReason.AmbiguousPin       -> stringResource(SyncStrings.pair_with_master_error_ambiguous_pin)
        PairWithMasterViewModel.ErrorReason.OfferExpired       -> stringResource(SyncStrings.pair_with_master_error_expired)
        PairWithMasterViewModel.ErrorReason.NetworkUnavailable -> stringResource(SyncStrings.pair_with_master_error_network)
        PairWithMasterViewModel.ErrorReason.SecretStoreFailed  -> stringResource(SyncStrings.pair_with_master_error_secret_store)
        PairWithMasterViewModel.ErrorReason.TokenNotUsable     -> stringResource(SyncStrings.pair_with_master_error_token)
    }
    Column(
        // The text about the token is long: with a large font it does not fit on a small screen.
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(AapsSpacing.xxLarge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(SyncStrings.pair_with_master_error_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.error
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = AapsSpacing.medium)
        )
        // The master's QR code brings a new token too, which a PIN cannot do.
        val scanQr = onScanQr?.takeIf { reason == PairWithMasterViewModel.ErrorReason.TokenNotUsable }
        scanQr?.let {
            Button(
                onClick = it,
                modifier = Modifier
                    .padding(top = AapsSpacing.large)
                    .fillMaxWidth()
            ) {
                Text(stringResource(SyncStrings.client_setup_scan_button))
            }
        }
        val retryModifier = Modifier
            .padding(top = if (scanQr == null) AapsSpacing.large else AapsSpacing.medium)
            .fillMaxWidth()
        if (scanQr == null)
            Button(onClick = onRetry, modifier = retryModifier) { Text(stringResource(SyncStrings.pair_with_master_retry)) }
        else
            OutlinedButton(onClick = onRetry, modifier = retryModifier) { Text(stringResource(SyncStrings.pair_with_master_retry)) }
        TextButton(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(CoreUiStrings.cancel))
        }
    }
}

@Composable
private fun AlreadyPairedContent(
    masterInstallId: String,
    clientRole: ClientRole,
    onUnpair: () -> Unit,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(AapsSpacing.xxLarge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(SyncStrings.pair_with_master_already_paired_title),
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = stringResource(SyncStrings.pair_with_master_already_paired_master, masterInstallId),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = AapsSpacing.medium)
        )
        // This phone's role on the master, with the (i) that explains the four roles.
        Row(modifier = Modifier.padding(top = AapsSpacing.medium), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(CoreUiStrings.client_role_line, stringResource(clientRole.label())),
                style = MaterialTheme.typography.titleSmall
            )
            ClientRolesInfoButton()
        }
        Button(
            onClick = onUnpair,
            modifier = Modifier
                .padding(top = AapsSpacing.large)
                .fillMaxWidth()
        ) {
            Text(stringResource(SyncStrings.pair_with_master_unpair))
        }
        TextButton(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(CoreUiStrings.close))
        }
    }
}
