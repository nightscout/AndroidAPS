@file:OptIn(ExperimentalForeignApi::class)

package app.aaps.pump.omnipod.omnipod5.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.stringResource
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.readValue
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSError
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationActionPolicy.WKNavigationActionPolicyAllow
import platform.WebKit.WKNavigationActionPolicy.WKNavigationActionPolicyCancel
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWindowFeatures
import platform.darwin.NSObject

/**
 * Gives the page the name it calls, and nothing else.
 *
 * `window.webkit.messageHandlers` is WebKit's own way in and cannot be renamed, so the page would have to know about
 * WebKit to use it. This wraps it under the one name the page already uses on Android, so the same page works on both.
 *
 * The two limits here are hygiene and not the guard - the guard is [mayCarryCertificate] in the handler. The script
 * goes into the main frame only, and it defines nothing on a page of another origin, so a page that is not the
 * certificate page never sees the name. It can still reach `window.webkit.messageHandlers` by itself, which is exactly
 * why the handler checks again.
 */
private fun bridgeScript() = WKUserScript(
    source = """
        (function () {
            if (window.location.origin !== '${O5CertificateOrigin.ORIGIN}') return;
            window.${O5CertificateOrigin.BRIDGE_NAME} = {
                postMessage: function (message) {
                    window.webkit.messageHandlers.${O5CertificateOrigin.BRIDGE_NAME}.postMessage(String(message));
                }
            };
        })();
    """.trimIndent(),
    injectionTime = WKUserScriptInjectionTimeAtDocumentStart,
    forMainFrameOnly = true
)

/**
 * Takes what the page posts through the bridge.
 *
 * Held by [O5CertificateWebView] for as long as the web view is on screen. `addScriptMessageHandler` does retain its
 * handler, but this repo has been caught twice by an Apple object that holds its delegate weakly, so the strong field
 * stays.
 */
private class O5CertificateBridge(
    private val onCredential: State<(String) -> Unit>
) : NSObject(), WKScriptMessageHandlerProtocol {

    override fun userContentController(userContentController: WKUserContentController, didReceiveScriptMessage: WKScriptMessage) {
        val frame = didReceiveScriptMessage.frameInfo
        val origin = frame.securityOrigin
        val sender = O5MessageSender(
            scheme = origin.protocol,
            host = origin.host,
            port = origin.port,
            mainFrame = frame.mainFrame
        )
        if (!mayCarryCertificate(sender)) return
        // Only a string, as on Android, where the listener takes TYPE_STRING only. A page that posts an object gets a
        // JavaScript object here, and the certificate is JSON text.
        val json = didReceiveScriptMessage.body as? String ?: return
        onCredential.value(json)
    }
}

/**
 * Watches the loading of the page: it says when the page is there, holds the main frame to https, and reports a load
 * that failed.
 *
 * Apple holds `navigationDelegate` weakly, so this must be held by a field somewhere, or iOS simply stops calling it
 * ([O5CertificateWebView] holds it).
 */
private class O5CertificateNavigation(
    private val loaded: MutableState<Boolean>,
    private val onFailure: State<(Throwable) -> Unit>
) : NSObject(), WKNavigationDelegateProtocol {

    /** The rule is [mayNavigate]: the main frame has to stay on https, everything inside the page may go anywhere. */
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit
    ) {
        val action = decidePolicyForNavigationAction
        // targetFrame is null for a new window the page asks for. That window is loaded in this web view, so it is the
        // main frame as far as this rule is concerned.
        val mainFrame = action.targetFrame?.mainFrame ?: true
        if (mayNavigate(action.request.URL?.scheme, mainFrame)) {
            decisionHandler(WKNavigationActionPolicyAllow)
            return
        }
        decisionHandler(WKNavigationActionPolicyCancel)
        // A cancelled load is reported as nothing at all (certificateLoadFailure), which is right once the page is
        // there: the user tapped a link out of the flow and simply stays. But if the very first page is stopped this
        // way, the screen would hold a spinner for ever with no way out, so that one case is a failure and the user
        // gets "Try again".
        if (!loaded.value) onFailure.value(IllegalStateException("The certificate page is not on https"))
    }

    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        loaded.value = true
    }

    // Apple has two of these: one for a page that never started to load, one for a page that broke off in the middle.
    // Kotlin sees the same parameters in both, so each has to say that it is not a clash but two Objective-C methods.
    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) {
        report(withError)
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFailNavigation: WKNavigation?, withError: NSError) {
        report(withError)
    }

    private fun report(error: NSError) {
        certificateLoadFailure(error.domain, error.code, error.localizedDescription)?.let { onFailure.value(it) }
    }
}

/**
 * Opens in this web view what the page would open in a new window.
 *
 * A link with `target="_blank"`, and `window.open`, give WKWebView no window of its own, and with no UI delegate it
 * does nothing at all - a sign-in step that opens a window would simply stop, with nothing on screen to say why.
 * Android has no `setSupportMultipleWindows`, so its WebView loads such a link in itself; this does the same.
 *
 * Returning null says that no new web view was made, which is what Apple wants when the request is handled here.
 *
 * Apple holds `UIDelegate` weakly, like `navigationDelegate`, so [O5CertificateWebView] keeps a field for this.
 */
private class O5CertificateWindows : NSObject(), WKUIDelegateProtocol {

    override fun webView(
        webView: WKWebView,
        createWebViewWithConfiguration: WKWebViewConfiguration,
        forNavigationAction: WKNavigationAction,
        windowFeatures: WKWindowFeatures
    ): WKWebView? {
        val action = forNavigationAction
        // Only a request with no frame of its own is ours to load. One that already has a target frame is on its way
        // there by itself.
        if (action.targetFrame == null && mayNavigate(action.request.URL?.scheme, mainFrame = true)) {
            webView.loadRequest(action.request)
        }
        return null
    }
}

/** The web view and its three delegates, as one thing with one [dispose]. */
private class O5CertificateWebView(
    val webView: WKWebView,
    @Suppress("unused") private val bridge: O5CertificateBridge,
    @Suppress("unused") private val navigation: O5CertificateNavigation,
    @Suppress("unused") private val windows: O5CertificateWindows
) {

    fun dispose() {
        webView.stopLoading()
        webView.navigationDelegate = null
        webView.UIDelegate = null
        // The handler is held by the content controller, the controller by the configuration and the configuration by
        // the web view, so without this the whole set stays alive after the screen is gone. The controller asked for
        // here is the web view's own: a web view copies the configuration it is built with, so the one built below is
        // not certainly the one it uses.
        val controller = webView.configuration.userContentController
        controller.removeScriptMessageHandlerForName(O5CertificateOrigin.BRIDGE_NAME)
        controller.removeAllUserScripts()
    }

    companion object {

        fun open(bridge: O5CertificateBridge, navigation: O5CertificateNavigation): O5CertificateWebView {
            val controller = WKUserContentController()
            controller.addUserScript(bridgeScript())
            controller.addScriptMessageHandler(bridge, name = O5CertificateOrigin.BRIDGE_NAME)
            val configuration = WKWebViewConfiguration()
            configuration.userContentController = controller
            val webView = WKWebView(frame = CGRectZero.readValue(), configuration = configuration)
            webView.navigationDelegate = navigation
            val windows = O5CertificateWindows()
            webView.UIDelegate = windows
            return O5CertificateWebView(webView, bridge, navigation, windows)
        }
    }
}

/**
 * The iOS web view of the certificate import. It loads [url] and hands the certificate the page posts to
 * [onCredentialReceived]; a page that does not load goes to [onCredentialError].
 *
 * A spinner covers the view until the first page is there, because an empty web view is a white screen and reads as a
 * screen that does nothing. Android shows its own progress bar for the same reason.
 */
@Composable
private fun O5CertificateWkWebView(
    url: String,
    onCredentialReceived: (String) -> Unit,
    onCredentialError: (Throwable) -> Unit,
    modifier: Modifier = Modifier
) {
    val loaded = remember { mutableStateOf(false) }
    val currentOnCredentialReceived = rememberUpdatedState(onCredentialReceived)
    val currentOnCredentialError = rememberUpdatedState(onCredentialError)

    val page = remember {
        O5CertificateWebView.open(
            bridge = O5CertificateBridge(currentOnCredentialReceived),
            navigation = O5CertificateNavigation(loaded, currentOnCredentialError)
        )
    }
    DisposableEffect(page) { onDispose { page.dispose() } }

    LaunchedEffect(page, url) {
        val address = NSURL.URLWithString(url)
        if (address == null) {
            currentOnCredentialError.value(IllegalArgumentException("The certificate page has no address"))
        } else {
            page.webView.loadRequest(NSURLRequest(uRL = address))
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        UIKitView(
            factory = { page.webView },
            modifier = Modifier.fillMaxSize()
        )
        if (!loaded.value) {
            Column(modifier = Modifier.align(Alignment.Center)) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                Text(
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = AapsSpacing.small),
                    text = stringResource(CoreUiStrings.loading)
                )
            }
        }
    }
}

/**
 * The certificate import on iOS: the same screen Android shows, with a WKWebView in it.
 *
 * Nothing is said when the import works, because the screen is left at once for the Omnipod 5 setup wizard. Android
 * shows a short message there. A failed import is worded by the shared screen, on both platforms the same.
 */
@Composable
internal actual fun O5CredentialWebImport(
    url: String,
    onImportCredential: (String) -> Boolean,
    onImported: () -> Unit,
    onFailed: (Throwable) -> Unit
) {
    O5CredentialImportWebViewScreen(
        url = url,
        onImportCredential = onImportCredential,
        onImported = onImported,
        onFailed = onFailed,
        webView = { pageUrl, onCredentialReceived, onCredentialError, modifier ->
            O5CertificateWkWebView(
                url = pageUrl,
                onCredentialReceived = onCredentialReceived,
                onCredentialError = onCredentialError,
                modifier = modifier
            )
        }
    )
}
