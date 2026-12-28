package app.aaps.pump.omnipod.omnipod5.ui

import platform.Foundation.NSURLErrorCancelled
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorDataNotAllowed
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorTimedOut
import platform.Foundation.NSURLErrorUnsupportedURL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The two rules of the iOS certificate web view, which are kept apart from it so they can be run with no web view and
 * no network. What they protect is written in `O5CredentialWebViewRules.kt`.
 */
class O5CredentialWebViewRulesTest {

    private fun sender(
        scheme: String = O5CertificateOrigin.SCHEME,
        host: String = O5CertificateOrigin.HOST,
        port: Long = 0L,
        mainFrame: Boolean = true
    ) = O5MessageSender(scheme = scheme, host = host, port = port, mainFrame = mainFrame)

    @Test fun theCertificatePageMayPostTheCertificate() {
        assertTrue(mayCarryCertificate(sender()))
    }

    /** iOS reports 0 for the default port, which is what the real page gives. */
    @Test fun theDefaultPortAndPort443AreTheSameThing() {
        assertTrue(mayCarryCertificate(sender(port = 0L)))
        assertTrue(mayCarryCertificate(sender(port = 443L)))
    }

    @Test fun anotherPortIsRefused() {
        assertFalse(mayCarryCertificate(sender(port = 8443L)))
    }

    @Test fun anotherHostIsRefused() {
        assertFalse(mayCarryCertificate(sender(host = "api.osaid-keymanager.org.example.com")))
        assertFalse(mayCarryCertificate(sender(host = "example.com")))
        assertFalse(mayCarryCertificate(sender(host = "")))
    }

    @Test fun aPlainConnectionIsRefused() {
        assertFalse(mayCarryCertificate(sender(scheme = "http")))
        assertFalse(mayCarryCertificate(sender(scheme = "file")))
    }

    /** A frame inside the page can reach the handler by name, so the certificate is taken from the main frame only. */
    @Test fun aFrameInsideThePageIsRefused() {
        assertFalse(mayCarryCertificate(sender(mainFrame = false)))
    }

    @Test fun theMainFrameStaysOnHttps() {
        assertTrue(mayNavigate("https", mainFrame = true))
        assertFalse(mayNavigate("http", mainFrame = true))
        assertFalse(mayNavigate("mailto", mainFrame = true))
        assertFalse(mayNavigate("app-deep-link", mainFrame = true))
        assertFalse(mayNavigate(null, mainFrame = true))
    }

    /**
     * A sign-in page is full of frames that are not https: `about:blank` and `about:srcdoc` for a token renewed in the
     * background, `data:` and `blob:` for what the page builds itself. Refusing those would break a login that works on
     * Android. A frame cannot hand over a certificate, so nothing is lost.
     */
    @Test fun aFrameInsideThePageMayGoAnywhere() {
        for (scheme in listOf("https", "http", "about", "data", "blob", null)) {
            assertTrue(mayNavigate(scheme, mainFrame = false), "scheme $scheme")
        }
    }

    @Test fun aNetworkFailureAsksTheUserForTheInternet() {
        val codes = listOf(
            NSURLErrorNotConnectedToInternet,
            NSURLErrorCannotFindHost,
            NSURLErrorTimedOut,
            NSURLErrorDataNotAllowed
        )
        for (code in codes) {
            val failure = certificateLoadFailure(NSURLErrorDomain, code, "no internet")
            assertIs<O5CertificateNetworkException>(failure, "code $code")
            assertEquals("no internet", failure.message)
        }
    }

    /** Anything else is a plain failure: the screen then shows the general message and tells the view model. */
    @Test fun anotherUrlFailureIsAPlainFailure() {
        val failure = certificateLoadFailure(NSURLErrorDomain, NSURLErrorUnsupportedURL, "bad address")
        assertIs<Exception>(failure)
        assertFalse(failure is O5CertificateNetworkException)
        assertEquals("bad address", failure.message)
    }

    /** The app stopped this load itself, so there is nothing to put in front of the user. */
    @Test fun aLoadTheAppStoppedIsNotReported() {
        assertNull(certificateLoadFailure(NSURLErrorDomain, NSURLErrorCancelled, "cancelled"))
        assertNull(certificateLoadFailure("WebKitErrorDomain", 102L, "Frame load interrupted"))
    }

    @Test fun aFailureFromAnotherDomainIsAPlainFailure() {
        val failure = certificateLoadFailure("WebKitErrorDomain", 204L, "Plug-in handled load")
        assertIs<Exception>(failure)
        assertFalse(failure is O5CertificateNetworkException)
    }
}
