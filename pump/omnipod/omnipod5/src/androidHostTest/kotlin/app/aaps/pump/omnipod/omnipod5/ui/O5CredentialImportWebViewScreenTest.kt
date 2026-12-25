package app.aaps.pump.omnipod.omnipod5.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStringIds
import app.aaps.pump.omnipod.omnipod5.Omnipod5StringIds
import app.aaps.pump.omnipod.omnipod5.Omnipod5Strings
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [O5CredentialImportWebViewScreen], the screen around the certificate web view, with a web view that is not a web
 * view: it draws one line and hands the test the two callbacks a real web view would call.
 *
 * The screen is shared code, so what runs here is what iOS runs. What it decides is tested on every platform in
 * `O5CertificateImportStateTest`; this adds the part that needs a Compose runtime - which message the user reads, and
 * that "Try again" really builds the web view again.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class O5CredentialImportWebViewScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private val importFailed: String get() = text(Omnipod5Strings.omnipod_5_certificate_import_failed)
    private val internetRequired: String get() = text(Omnipod5Strings.omnipod_5_certificate_internet_required_message)
    private val tryAgain: String get() = text(Omnipod5Strings.omnipod_5_certificate_import_try_again)

    /** The app's text of [ref], the way the phone shows it. */
    private fun text(ref: TextRef, vararg args: Any?): String =
        context.getString(checkNotNull(TextRefIdRegistry.idOf(ref as TextRef.Named)) { "no id for $ref" }, *args)

    @Before
    fun setUp() {
        TextRefIdRegistry.register("omnipod5") { name -> Omnipod5StringIds.idOf(name) }
        TextRefIdRegistry.register("coreUi") { name -> CoreUiStringIds.idOf(name) }
    }

    /** Stands in for the web view and keeps what the screen did with it. */
    private class FakeWebView {

        /** How many times the screen built a web view. One more means the page was loaded from the start again. */
        var builds = 0
            private set
        lateinit var urls: MutableList<String>
            private set
        private var onCredential: ((String) -> Unit)? = null
        private var onError: ((Throwable) -> Unit)? = null

        init {
            urls = mutableListOf()
        }

        @Composable
        fun content(url: String, onCredentialReceived: (String) -> Unit, onCredentialError: (Throwable) -> Unit, modifier: Modifier) {
            onCredential = onCredentialReceived
            onError = onCredentialError
            remember {
                builds++
                urls.add(url)
            }
            Text(text = PAGE_MARKER, modifier = modifier)
        }

        fun postCertificate(json: String) = checkNotNull(onCredential) { "the web view was not built" }(json)
        fun failToLoad(throwable: Throwable) = checkNotNull(onError) { "the web view was not built" }(throwable)
    }

    private class Result {

        var imported = 0
        val failures = mutableListOf<Throwable>()
    }

    private fun show(storeCertificate: (String) -> Boolean): Pair<FakeWebView, Result> {
        val webView = FakeWebView()
        val result = Result()
        compose.setContent {
            MaterialTheme {
                O5CredentialImportWebViewScreen(
                    url = PAGE_URL,
                    onImportCredential = storeCertificate,
                    onImported = { result.imported++ },
                    onFailed = { result.failures.add(it) },
                    webView = { url, onCredentialReceived, onCredentialError, modifier ->
                        webView.content(url, onCredentialReceived, onCredentialError, modifier)
                    }
                )
            }
        }
        return webView to result
    }

    @Test
    fun thePageIsShownFirstAndNoMessageWithIt() {
        val (webView, _) = show { true }
        compose.onNodeWithText(PAGE_MARKER).assertIsDisplayed()
        compose.onNodeWithText(tryAgain).assertDoesNotExist()
        assertThat(webView.builds).isEqualTo(1)
        assertThat(webView.urls).containsExactly(PAGE_URL)
    }

    @Test
    fun aStoredCertificateEndsTheScreen() {
        val (webView, result) = show { true }
        compose.runOnUiThread { webView.postCertificate(CERTIFICATE) }
        compose.waitForIdle()
        assertThat(result.imported).isEqualTo(1)
        assertThat(result.failures).isEmpty()
        compose.onNodeWithText(tryAgain).assertDoesNotExist()
    }

    @Test
    fun aCertificateThatCouldNotBeStoredSaysSoAndOffersTryAgain() {
        val (webView, result) = show { false }
        compose.runOnUiThread { webView.postCertificate(CERTIFICATE) }
        compose.waitForIdle()
        compose.onNodeWithText(importFailed).assertIsDisplayed()
        compose.onNodeWithText(tryAgain).assertIsDisplayed()
        compose.onNodeWithText(PAGE_MARKER).assertDoesNotExist()
        assertThat(result.imported).isEqualTo(0)
        // The page was reached, so the view model is not told: there is nothing it can do about a bad certificate.
        assertThat(result.failures).isEmpty()
    }

    @Test
    fun aPageThatCouldNotBeReachedAsksForTheInternetAndIsNotReportedOn() {
        val (webView, result) = show { true }
        compose.runOnUiThread { webView.failToLoad(O5CertificateNetworkException("no internet")) }
        compose.waitForIdle()
        compose.onNodeWithText(internetRequired).assertIsDisplayed()
        compose.onNodeWithText(importFailed).assertDoesNotExist()
        assertThat(result.failures).isEmpty()
    }

    @Test
    fun anotherFailureSaysTheImportFailedAndGoesToTheViewModel() {
        val (webView, result) = show { true }
        val broken = IllegalStateException("broken page")
        compose.runOnUiThread { webView.failToLoad(broken) }
        compose.waitForIdle()
        compose.onNodeWithText(importFailed).assertIsDisplayed()
        compose.onNodeWithText(internetRequired).assertDoesNotExist()
        assertThat(result.failures).containsExactly(broken)
    }

    @Test
    fun tryAgainBuildsTheWebViewAgainSoThePageIsLoadedFromTheStart() {
        val (webView, _) = show { true }
        compose.runOnUiThread { webView.failToLoad(O5CertificateNetworkException("no internet")) }
        compose.waitForIdle()

        compose.onNodeWithText(tryAgain).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(PAGE_MARKER).assertIsDisplayed()
        compose.onNodeWithText(internetRequired).assertDoesNotExist()
        assertThat(webView.builds).isEqualTo(2)
        assertThat(webView.urls).containsExactly(PAGE_URL, PAGE_URL)
    }

    companion object {

        private const val PAGE_URL = "https://api.example.test/o5/aaps/start"
        private const val PAGE_MARKER = "the certificate page"
        private const val CERTIFICATE = """{"controllerId":1}"""
    }
}
