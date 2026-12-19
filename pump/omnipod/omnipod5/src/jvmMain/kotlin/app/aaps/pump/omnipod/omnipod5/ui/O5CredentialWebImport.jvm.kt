package app.aaps.pump.omnipod.omnipod5.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings

/** The desktop has no web view with a message bridge here, so this import is not offered: it says so. */
@Composable
internal actual fun O5CredentialWebImport(
    url: String,
    onImportCredential: (String) -> Boolean,
    onImported: () -> Unit,
    onFailed: (Throwable) -> Unit
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(Omnipod5Strings.omnipod_5_certificate_bridge_unsupported),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
