package app.aaps.pump.omnipod.omnipod5.ui

import androidx.compose.runtime.Composable

/**
 * The import of the certificate through the Insulet web page: a web view loads [url], and the page gives the
 * certificate to the app. [onImportCredential] imports it and says whether that worked; then [onImported] is called. A
 * failure goes to [onFailed].
 *
 * Platform code. Android has a web view with a message bridge (`O5CredentialImportWebViewScreen`). The other
 * platforms show that this import is not supported there.
 */
@Composable
internal expect fun O5CredentialWebImport(
    url: String,
    onImportCredential: (String) -> Boolean,
    onImported: () -> Unit,
    onFailed: (Throwable) -> Unit
)
