package app.aaps.pump.omnipod.omnipod5.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.metroViewModel
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings

@Composable
fun O5CertificateStoreScreen(
    rh: TextResolver,
    onBack: () -> Unit,
) {
    val viewModel: O5CredentialImportViewModel = metroViewModel()
    var showManualImport by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (showManualImport) Omnipod5Strings.omnipod_5_certificate_store_import
                            else Omnipod5Strings.omnipod_5_certificate_store
                        )
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { if (showManualImport) showManualImport = false else onBack() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(CoreUiStrings.back)
                        )
                    }
                },
                actions = {
                    if (!showManualImport) {
                        TextButton(onClick = { showManualImport = true }) {
                            Text(
                                text = stringResource(CoreUiStrings.import_btn)
                            )
                        }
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
            if (showManualImport) {
                O5CredentialManualImportScreen(viewModel = viewModel, rh = rh)
            } else {
                O5CredentialListScreen(viewModel = viewModel, rh = rh)
            }
        }
    }
}
