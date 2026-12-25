package app.aaps.pump.omnipod.omnipod5.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What the certificate import screen shows, on every platform. Runs with no Compose runtime and no web view, so it
 * runs on the iOS simulator too.
 */
class O5CertificateImportStateTest {

    @Test fun theScreenStartsWithThePage() {
        val state = O5CertificateImportState()
        assertFalse(state.failed)
        assertFalse(state.networkUnavailable)
        assertEquals(0, state.attempt)
    }

    @Test fun aStoredCertificateLeavesThePageAsItIs() {
        val state = O5CertificateImportState()
        state.credentialReceived(imported = true)
        assertFalse(state.failed)
        assertEquals(0, state.attempt)
    }

    /** The page was reached, so this is a plain failure: telling the user to go online would be wrong. */
    @Test fun aCertificateThatCouldNotBeStoredIsAPlainFailure() {
        val state = O5CertificateImportState()
        state.credentialReceived(imported = false)
        assertTrue(state.failed)
        assertFalse(state.networkUnavailable)
    }

    @Test fun aPageThatCouldNotBeReachedAsksForTheInternet() {
        val state = O5CertificateImportState()
        val tellTheCaller = state.loadFailed(O5CertificateNetworkException("no internet"))
        assertTrue(state.failed)
        assertTrue(state.networkUnavailable)
        // Nothing for the view model in a failure the user fixes by going online.
        assertFalse(tellTheCaller)
    }

    @Test fun anotherFailureIsAPlainFailureAndGoesToTheCaller() {
        val state = O5CertificateImportState()
        val tellTheCaller = state.loadFailed(IllegalStateException("broken page"))
        assertTrue(state.failed)
        assertFalse(state.networkUnavailable)
        assertTrue(tellTheCaller)
    }

    @Test fun tryAgainClearsTheMessageAndLoadsThePageFromTheStart() {
        val state = O5CertificateImportState()
        state.loadFailed(O5CertificateNetworkException("no internet"))
        state.retry()
        assertFalse(state.failed)
        assertFalse(state.networkUnavailable)
        // The screen keys the web view on this number, so a new number builds it again.
        assertEquals(1, state.attempt)
    }

    @Test fun eachTryAgainIsANewTry() {
        val state = O5CertificateImportState()
        repeat(3) {
            state.credentialReceived(imported = false)
            state.retry()
        }
        assertEquals(3, state.attempt)
        assertFalse(state.failed)
    }

    /** After the internet message, a failure of another kind words itself as a plain failure again. */
    @Test fun theInternetMessageDoesNotStayForTheNextFailure() {
        val state = O5CertificateImportState()
        state.loadFailed(O5CertificateNetworkException("no internet"))
        state.retry()
        state.loadFailed(IllegalStateException("broken page"))
        assertTrue(state.failed)
        assertFalse(state.networkUnavailable)
    }
}
