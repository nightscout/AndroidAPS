package app.aaps.pump.omnipod.omnipod5.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the certificate import screen shows: the page, the plain failure message, or the "you need the internet this
 * once" message.
 *
 * Kept apart from the screen on purpose, so the rule can be run on every platform with no Compose runtime and no web
 * view. The values are snapshot state, so the screen still redraws when they change, but reading and writing them
 * needs no composition - a test simply calls the methods and reads the properties. [O5CredentialImportWebViewScreen]
 * holds one of these and does nothing else with it than draw it.
 */
internal class O5CertificateImportState {

    /** Counts the tries. The screen builds the web view again for each number, so the page is loaded from the start. */
    var attempt by mutableIntStateOf(0)
        private set

    /** True while a failure message is on screen in place of the page. */
    var failed by mutableStateOf(false)
        private set

    /** True when the failure was that the page could not be reached at all. */
    var networkUnavailable by mutableStateOf(false)
        private set

    /**
     * The page handed over a certificate. [imported] says whether it could be stored.
     *
     * A certificate that could not be stored is a plain failure: the page was reached, so telling the user to get the
     * phone online would be wrong.
     */
    fun credentialReceived(imported: Boolean) {
        if (!imported) {
            failed = true
            networkUnavailable = false
        }
    }

    /**
     * The page could not be loaded. A [O5CertificateNetworkException] is the one failure the user can do something
     * about, so it gets its own message; everything else is a plain failure the caller is told about as well.
     *
     * Answers whether the caller should be told. The caller is the view model, which logs and counts it; there is
     * nothing for it in a failure the user can fix by going online.
     */
    fun loadFailed(throwable: Throwable): Boolean {
        failed = true
        networkUnavailable = throwable is O5CertificateNetworkException
        return !networkUnavailable
    }

    /** The user pressed "Try again": the page is loaded from the start and the message goes. */
    fun retry() {
        failed = false
        networkUnavailable = false
        attempt++
    }
}
