package app.aaps.ui.compose.maintenance

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.interfaces.maintenance.ImportDecryptResult
import app.aaps.core.interfaces.maintenance.PrefsFile
import app.aaps.core.interfaces.maintenance.PrefsFileInfo
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsCard
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.ImportSummaryItem
import app.aaps.core.ui.compose.PasswordTextField
import app.aaps.core.ui.compose.bottomBarSafeArea
import app.aaps.core.ui.compose.clearFocusOnTap
import app.aaps.core.ui.compose.dialogs.OkCancelDialog
import app.aaps.core.ui.compose.dialogs.OkDialog
import app.aaps.core.ui.compose.stringResource
import kotlinx.coroutines.flow.drop

@Composable
fun ImportSettingsScreen(
    viewModel: ImportViewModel,
    prefFileList: PrefsFileInfo,
    rxBus: RxBus,
    onClose: () -> Unit,
    /**
     * Leaving after a successful apply. Separate from [onClose] (cancel, back) because the caller may have to
     * leave more than this screen: an import started from the setup wizard replaces the wizard, so the wizard
     * goes too.
     */
    onApplied: () -> Unit = onClose
) {
    val step by viewModel.importStep.collectAsStateWithLifecycle()

    when (val currentStep = step) {
        is ImportStep.Idle,
        is ImportStep.Loading        -> {
            Scaffold(
                topBar = {
                    AapsTopAppBar(
                        title = { Text(stringResource(CoreUiStrings.import_setting)) },
                        navigationIcon = {
                            IconButton(onClick = { viewModel.cancelImport(); onClose() }) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(CoreUiStrings.close))
                            }
                        }
                    )
                }
            ) { padding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
        }

        is ImportStep.FilePicker     -> {
            ImportFilePickerContent(
                state = currentStep,
                prefFileList = prefFileList,
                onFileClick = { viewModel.selectFile(it) },
                onLoadMore = { viewModel.loadMoreCloud() },
                onClose = {
                    viewModel.cancelImport()
                    onClose()
                }
            )
        }

        is ImportStep.Review         -> {
            ImportReviewContent(
                state = currentStep,
                rxBus = rxBus,
                onMasterPasswordChanged = { viewModel.onMasterPasswordChanged(it) },
                onDecryptionPasswordChanged = { viewModel.onDecryptionPasswordChanged(it) },
                onDecrypt = { viewModel.decrypt() },
                onImport = { viewModel.confirmImport() },
                onReplacePumpSettingsChanged = { viewModel.onReplacePumpSettingsChanged(it) },
                onBack = { viewModel.goBackToFilePicker() }
            )
        }

        is ImportStep.WaitingForPump,
        is ImportStep.Applying       -> {
            // Deliberately without the close button the Loading step has: the apply is under way and
            // letting it go would leave the configuration half changed. It ends on its own, or with
            // the busy message if the pump never goes idle.
            //
            // Two steps, one screen, differing only in the line of text - "waiting for the pump" is a
            // lie when there was nothing to wait for, and this screen is the one thing standing
            // between the user and a second tap on the confirm dialog.
            Scaffold(
                topBar = { AapsTopAppBar(title = { Text(stringResource(CoreUiStrings.import_setting)) }) }
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(AapsTheme.spacing.extraLarge))
                    Text(
                        if (currentStep is ImportStep.WaitingForPump) stringResource(CoreUiStrings.import_apply_waiting)
                        else stringResource(CoreUiStrings.import_applying)
                    )
                }
            }
        }

        is ImportStep.ApplyConfirm   -> {
            // Nothing has been written yet, so Cancel genuinely changes nothing - which is why this
            // is a real confirmation now and not the acknowledgement it used to be. The counts come
            // from the same filter that will run, so what it says cannot disagree with what happens.
            OkCancelDialog(
                title = stringResource(CoreUiStrings.import_apply_title),
                message = if (currentStep.keepPumpSettings && currentStep.preview.pumpSkipped > 0)
                    stringResource(
                        CoreUiStrings.import_apply_message_pump_kept,
                        currentStep.preview.changed,
                        currentStep.preview.pumpSkipped
                    )
                else stringResource(CoreUiStrings.import_apply_message, currentStep.preview.changed),
                onConfirm = { viewModel.onApplyConfirmed() },
                onDismiss = { viewModel.cancelImport(); onClose() }
            )
        }

        is ImportStep.Applied        -> {
            // Closes the screen on dismiss. The import is over at this point, and the step underneath
            // is Idle, which draws a spinner that nothing would ever take down.
            OkDialog(
                title = stringResource(CoreUiStrings.import_applied_title),
                message = stringResource(CoreUiStrings.import_applied_message),
                onDismiss = {
                    viewModel.finishApply()
                    onApplied()
                }
            )
        }

        is ImportStep.ApplyFailed    -> {
            // Offered as a retry rather than a plain error: the settings are already written, so the
            // app is running the old plugin configuration until this succeeds. Dismissing leaves them
            // to be applied on the next app start.
            OkCancelDialog(
                title = stringResource(CoreUiStrings.import_apply_title),
                message = currentStep.message,
                secondMessage = stringResource(CoreUiStrings.import_apply_retry_question),
                onConfirm = { viewModel.retryApply() },
                onDismiss = {
                    viewModel.finishApply()
                    onClose()
                }
            )
        }

        is ImportStep.Error          -> {
            OkDialog(
                title = stringResource(CoreUiStrings.error),
                message = currentStep.message,
                onDismiss = {
                    viewModel.dismissError()
                    onClose()
                }
            )
        }
    }
}

@Composable
internal fun ImportFilePickerContent(
    state: ImportStep.FilePicker,
    prefFileList: PrefsFileInfo,
    onFileClick: (ImportFileItem) -> Unit,
    onLoadMore: () -> Unit,
    onClose: () -> Unit
) {
    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text(stringResource(CoreUiStrings.import_setting)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(CoreUiStrings.close))
                    }
                }
            )
        }
    ) { padding ->
        if (state.files.isEmpty() && !state.isLoadingCloud) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(CoreUiStrings.import_no_files),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)
            ) {
                items(state.files, key = { "${it.source}_${it.prefsFile.id ?: it.prefsFile.name}" }) { item ->
                    ImportFileCard(
                        item = item,
                        showSourceBadge = state.source == ImportSource.BOTH,
                        prefFileList = prefFileList,
                        onClick = { onFileClick(item) }
                    )
                }

                // Cloud loading progress indicator
                if (state.isLoadingCloud) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .height(24.dp)
                                    .width(24.dp)
                            )
                            if (state.cloudLoadingProgress != null) {
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = state.cloudLoadingProgress,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Load more button for cloud pagination
                if (state.hasMoreCloud && !state.isLoadingCloud) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (state.isLoadingMore) {
                                CircularProgressIndicator()
                            } else {
                                OutlinedButton(onClick = onLoadMore) {
                                    Text(stringResource(CoreUiStrings.import_load_more))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportFileCard(
    item: ImportFileItem,
    showSourceBadge: Boolean,
    prefFileList: PrefsFileInfo,
    onClick: () -> Unit
) {
    val metadata = item.prefsFile.metadata
    val infoColor = MaterialTheme.colorScheme.onSurfaceVariant
    val iconSize = 16.dp
    val iconStartPadding = 30.dp

    AapsCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp)) {

            // Row 1: format icon + file name + optional source badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Use format icon if available, otherwise first metadata icon
                val formatEntry = metadata.entries.find { it.key.key == "format" }
                if (formatEntry != null) {
                    Icon(
                        imageVector = formatEntry.key.icon,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(start = 5.dp, end = 6.dp)
                            .height(18.dp)
                            .width(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = item.prefsFile.name,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 2
                )
                if (showSourceBadge) {
                    SourceBadge(source = item.source)
                }
            }

            // Row 2: device name icon + device name
            metadata.entries.find { it.key.key == "device_name" }?.let { (metaKey, metaEntry) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = metaKey.icon,
                        contentDescription = stringResource(metaKey.label),
                        modifier = Modifier
                            .padding(start = iconStartPadding, end = 8.dp)
                            .height(iconSize)
                            .width(iconSize),
                        tint = infoColor
                    )
                    Text(
                        text = metaEntry.value,
                        style = MaterialTheme.typography.bodySmall,
                        color = infoColor
                    )
                }
            }

            // Row 3: date icon + "exported ago" | version (right) | flavour (right)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                metadata.entries.find { it.key.key == "created_at" }?.let { (metaKey, metaEntry) ->
                    Icon(
                        imageVector = metaKey.icon,
                        contentDescription = stringResource(metaKey.label),
                        modifier = Modifier
                            .padding(start = iconStartPadding, end = 8.dp)
                            .height(iconSize)
                            .width(iconSize),
                        tint = infoColor
                    )
                    Text(
                        text = prefFileList.formatExportedAgo(metaEntry.value),
                        style = MaterialTheme.typography.bodySmall,
                        color = infoColor,
                        modifier = Modifier.weight(1f)
                    )
                }

                metadata.entries.find { it.key.key == "aaps_version" }?.let { (_, metaEntry) ->
                    Text(
                        text = metaEntry.value,
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            metaEntry.status.isOk      -> AapsTheme.generalColors.statusNormal
                            metaEntry.status.isWarning -> AapsTheme.generalColors.statusWarning
                            else                       -> MaterialTheme.colorScheme.error
                        },
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }

                metadata.entries.find { it.key.key == "aaps_flavour" }?.let { (_, metaEntry) ->
                    Text(
                        text = metaEntry.value,
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            metaEntry.status.isOk      -> AapsTheme.generalColors.statusNormal
                            metaEntry.status.isWarning -> AapsTheme.generalColors.statusWarning
                            else                       -> MaterialTheme.colorScheme.error
                        },
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceBadge(source: ImportSource) {
    val (icon, label) = when (source) {
        ImportSource.LOCAL -> Icons.Default.Smartphone to stringResource(CoreUiStrings.import_source_local)
        ImportSource.CLOUD -> Icons.Default.Cloud to stringResource(CoreUiStrings.import_source_cloud)
        ImportSource.BOTH  -> Icons.Default.Cloud to stringResource(CoreUiStrings.import_source_cloud)
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.height(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun ImportReviewContent(
    state: ImportStep.Review,
    rxBus: RxBus,
    onMasterPasswordChanged: (String) -> Unit,
    onDecryptionPasswordChanged: (String) -> Unit,
    onDecrypt: () -> Unit,
    onImport: () -> Unit,
    onReplacePumpSettingsChanged: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    val successResult = state.decryptResult as? ImportDecryptResult.Success
    val canImport = successResult != null && successResult.importPossible

    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = { Text(stringResource(CoreUiStrings.import_setting)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(CoreUiStrings.close))
                    }
                }
            )
        },
        bottomBar = {
            if (canImport) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bottomBarSafeArea()
                        .padding(16.dp)
                ) {
                    val importOk = successResult.importOk
                    Button(
                        onClick = onImport,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.isProcessing,
                        colors = if (importOk) ButtonDefaults.buttonColors()
                        else ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text(
                            if (importOk) stringResource(CoreUiStrings.import_btn)
                            else stringResource(CoreUiStrings.import_anyway_btn)
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .clearFocusOnTap(focusManager)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // File details card
            FileDetailsCard(file = state.file, source = state.fileSource, rxBus = rxBus)

            // Master password (shown only if user has a local master password — we try it first
            // as a shortcut for "importing your own backup". No local master pw → skip straight
            // to the decryption password field below.)
            if (!state.needsDecryptionPassword) {
                ReviewPasswordField(
                    initialPassword = state.masterPassword,
                    onPasswordChanged = onMasterPasswordChanged,
                    label = stringResource(CoreUiStrings.import_master_password),
                    wrongPassword = state.passwordFieldError,
                    enabled = !state.isProcessing && state.decryptResult == null
                )

                // Decrypt & Review button
                if (state.decryptResult == null) {
                    Button(
                        onClick = onDecrypt,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.isProcessing && state.masterPassword.isNotBlank()
                    ) {
                        if (state.isProcessing) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .height(20.dp)
                                    .width(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(stringResource(CoreUiStrings.import_decrypt_review))
                    }
                }
            }

            // Decryption password (progressive disclosure)
            AnimatedVisibility(
                visible = state.needsDecryptionPassword,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(CoreUiStrings.import_different_password_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = AapsTheme.generalColors.statusWarning
                    )

                    ReviewPasswordField(
                        initialPassword = state.decryptionPassword,
                        onPasswordChanged = onDecryptionPasswordChanged,
                        label = stringResource(CoreUiStrings.import_decryption_password),
                        wrongPassword = state.decryptResult is ImportDecryptResult.WrongPassword,
                        enabled = !state.isProcessing
                    )

                    Button(
                        onClick = onDecrypt,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.isProcessing && state.decryptionPassword.isNotBlank()
                    ) {
                        if (state.isProcessing) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .height(20.dp)
                                    .width(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(stringResource(CoreUiStrings.import_decrypt))
                    }
                }
            }

            // Decrypt error
            if (state.decryptResult is ImportDecryptResult.Error) {
                Text(
                    text = state.decryptResult.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            // "Also replace pump settings", under the password and above the Import button.
            //
            // Here rather than in the confirm dialog on purpose: it is an INPUT, so it belongs with
            // the other inputs, and a destructive option living in a modal that people dismiss
            // reflexively is easy to mis-tick. It only appears once the file can actually be
            // imported, because before that there is nothing to decide about.
            AnimatedVisibility(
                visible = canImport,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !state.isProcessing) { onReplacePumpSettingsChanged(!state.replacePumpSettings) }
                ) {
                    Checkbox(
                        checked = state.replacePumpSettings,
                        onCheckedChange = { onReplacePumpSettingsChanged(it) },
                        enabled = !state.isProcessing
                    )
                    Column {
                        Text(stringResource(CoreUiStrings.import_replace_pump_settings))
                        Text(
                            text = stringResource(CoreUiStrings.import_replace_pump_settings_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Summary section (shown after successful decrypt)
            AnimatedVisibility(
                visible = successResult != null,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                successResult?.let { result ->
                    val problemEntries = result.prefs.metadata.entries.filter {
                        it.value.status.isWarning || it.value.status.isError
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HorizontalDivider()

                        // Status row with icon
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            val (icon, iconTint, messageText) = when {
                                result.importOk       -> Triple(
                                    Icons.Default.CheckCircle,
                                    AapsTheme.generalColors.statusNormal,
                                    stringResource(CoreUiStrings.import_decrypt_ok)
                                )

                                result.importPossible -> Triple(
                                    Icons.Default.Warning,
                                    AapsTheme.generalColors.statusWarning,
                                    stringResource(CoreUiStrings.import_decrypt_warn)
                                )

                                else                  -> Triple(
                                    Icons.Default.Error,
                                    MaterialTheme.colorScheme.error,
                                    stringResource(CoreUiStrings.import_decrypt_error)
                                )
                            }

                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier
                                    .height(24.dp)
                                    .width(24.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = messageText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = iconTint
                            )
                        }

                        // Only show entries with warnings or errors
                        if (problemEntries.isNotEmpty()) {
                            problemEntries.forEach { (metaKey, metaEntry) ->
                                ImportSummaryItem(metaKey = metaKey, metaEntry = metaEntry, rxBus = rxBus)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * A password on the review step. The field owns the text and tells the view model each change. [initialPassword], what
 * the view model holds, is read only when the field is first shown, as after a screen rotation.
 */
@Composable
private fun ReviewPasswordField(
    initialPassword: String,
    onPasswordChanged: (String) -> Unit,
    label: String,
    wrongPassword: Boolean,
    enabled: Boolean
) {
    val password = remember { TextFieldState(initialPassword) }
    val currentOnPasswordChanged by rememberUpdatedState(onPasswordChanged)
    LaunchedEffect(password) {
        // The first value is the initial one, not a change.
        snapshotFlow { password.text.toString() }.drop(1).collect { currentOnPasswordChanged(it) }
    }
    PasswordTextField(
        state = password,
        label = label,
        enabled = enabled,
        errorText = if (wrongPassword) stringResource(CoreUiStrings.import_wrong_password) else null
    )
}

@Composable
private fun FileDetailsCard(
    file: PrefsFile,
    source: ImportSource,
    rxBus: RxBus
) {
    AapsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                SourceBadge(source = source)
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Show all metadata
            file.metadata.entries.forEach { (metaKey, metaEntry) ->
                ImportSummaryItem(metaKey = metaKey, metaEntry = metaEntry, rxBus = rxBus)
            }
        }
    }
}
