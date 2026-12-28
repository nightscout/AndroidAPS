package app.aaps.pump.omnipod.omnipod5.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.stringResource
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings

/**
 * Full-screen content around the Omnipod 5 certificate import web view. [webView] is the web view of the platform:
 * `O5CredentialWebViewScreen` on Android, the WKWebView on iOS. It loads [url], waits for the page to post the
 * certificate JSON through the message bridge, and the import goes through [onImportCredential].
 *
 * - On a successful import [onImported] is called, which opens the Omnipod 5 setup wizard.
 * - On a failed import a "Try again" button is shown that builds the web view again, so [url] is loaded from the
 *   start.
 * - A failure to reach the page shows the one time internet message instead.
 *
 * Which of the three it is, is decided by [O5CertificateImportState], which is a plain class so that the rule can be
 * tested on every platform with no Compose runtime and no web view.
 *
 * The host gives the toolbar that leaves this full screen flow.
 *
 * Everything here is shared, so both platforms word a failed import the same way. Only the web view differs, and it
 * comes in as a parameter rather than through an expect function, so no platform needs an actual it never shows.
 */
@Composable
fun O5CredentialImportWebViewScreen(
    url: String,
    onImportCredential: (String) -> Boolean,
    onImported: () -> Unit,
    onFailed: (Throwable) -> Unit,
    webView: @Composable (
        url: String,
        onCredentialReceived: (String) -> Unit,
        onCredentialError: (Throwable) -> Unit,
        modifier: Modifier
    ) -> Unit
) {
    val state = remember { O5CertificateImportState() }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(AapsSpacing.large)
    ) {
        if (state.failed) {
            Column(
                modifier = Modifier.padding(horizontal = AapsSpacing.extraLarge),
                verticalArrangement = Arrangement.spacedBy(AapsSpacing.large)
            ) {
                Text(
                    text = stringResource(
                        if (state.networkUnavailable) Omnipod5Strings.omnipod_5_certificate_internet_required_message
                        else Omnipod5Strings.omnipod_5_certificate_import_failed
                    ),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(
                    onClick = state::retry,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(Omnipod5Strings.omnipod_5_certificate_import_try_again))
                }
            }
        } else {
            // key(state.attempt) builds the web view again, so "Try again" loads the page from the start.
            key(state.attempt) {
                webView(
                    url,
                    { json ->
                        val imported = onImportCredential(json)
                        state.credentialReceived(imported)
                        if (imported) onImported()
                    },
                    { throwable ->
                        if (state.loadFailed(throwable)) onFailed(throwable)
                    },
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }
        }
    }
}
