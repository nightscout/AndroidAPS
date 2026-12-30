package app.aaps.pump.omnipod.omnipod5.ui

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings

/** The web view with its message bridge. A short message tells the user whether the import worked. */
@Composable
internal actual fun O5CredentialWebImport(
    url: String,
    onImportCredential: (String) -> Boolean,
    onImported: () -> Unit,
    onFailed: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val importedMessage = stringResource(Omnipod5Strings.omnipod_5_certificate_imported)
    val importErrorMessage = stringResource(Omnipod5Strings.omnipod_5_certificate_import_error)
    O5CredentialImportWebViewScreen(
        url = url,
        onImportCredential = onImportCredential,
        onImported = {
            Toast.makeText(context, importedMessage, Toast.LENGTH_LONG).show()
            onImported()
        },
        onFailed = { throwable ->
            onFailed(throwable)
            Toast.makeText(context, importErrorMessage, Toast.LENGTH_LONG).show()
        },
        webView = { pageUrl, onCredentialReceived, onCredentialError, modifier ->
            O5CredentialWebViewScreen(
                url = pageUrl,
                onCredentialReceived = onCredentialReceived,
                onCredentialError = onCredentialError,
                modifier = modifier
            )
        }
    )
}
