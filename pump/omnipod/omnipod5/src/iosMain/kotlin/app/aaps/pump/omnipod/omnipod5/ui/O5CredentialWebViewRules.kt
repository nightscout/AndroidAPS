package app.aaps.pump.omnipod.omnipod5.ui

import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorCancelled
import platform.Foundation.NSURLErrorDNSLookupFailed
import platform.Foundation.NSURLErrorDataNotAllowed
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorInternationalRoamingOff
import platform.Foundation.NSURLErrorNetworkConnectionLost
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorTimedOut

/**
 * What iOS says about the frame a bridge message came from: the parts of `WKSecurityOrigin` and `WKFrameInfo` the rule
 * below needs.
 *
 * A plain value and not the Apple types, because a test cannot build either: the only constructor of
 * `WKSecurityOrigin` is marked unavailable by Apple. So the rule lives here, apart from the web view, and is tested on
 * its own.
 */
internal data class O5MessageSender(
    val scheme: String,
    val host: String,
    val port: Long,
    val mainFrame: Boolean
)

/** The port iOS reports for an https page that carries a port in its address. */
private const val HTTPS_PORT = 443L

/**
 * Whether a message that came through the bridge may be taken as the certificate.
 *
 * **This is the guard.** The script that defines `aapsKeymanagerBridge` goes into the main frame only and defines
 * nothing unless the page is the certificate page, but that is hygiene, not a guard: once a message handler is added,
 * `window.webkit.messageHandlers.<name>.postMessage` exists in every frame of every page the web view loads, and any
 * frame that knows the name can call it. Android needs no such check, because `WebViewCompat.addWebMessageListener`
 * takes the allowed origins itself and lets nothing else through. WebKit has no list of that kind, so the app checks
 * here.
 *
 * The port is 0 when the page is served on the default port of its scheme, which is what the real page does, and iOS
 * reports a number only when the address carries one. So 0 and [HTTPS_PORT] mean the same thing, and a check for 443
 * alone would refuse every message the real page sends.
 */
internal fun mayCarryCertificate(sender: O5MessageSender): Boolean =
    sender.mainFrame &&
        sender.scheme == O5CertificateOrigin.SCHEME &&
        sender.host == O5CertificateOrigin.HOST &&
        (sender.port == 0L || sender.port == HTTPS_PORT)

/**
 * Whether a navigation may go on.
 *
 * Only the main frame is held to https. The certificate flow runs on https from the start, so a main frame that leaves
 * it is either a link out of the flow or an attempt to open another app, and neither belongs in this screen.
 *
 * Everything inside the page is allowed, whatever its scheme. WebKit asks about each frame of the page as well, and a
 * sign-in page is full of frames that are not https at all: `about:blank` and `about:srcdoc` for a token renewed in the
 * background, `data:` and `blob:` for what the page builds itself. Refusing those would break a login on iOS that works
 * on Android, where every navigation is allowed. It costs nothing here, because a frame of the page cannot hand over a
 * certificate: [mayCarryCertificate] takes the main frame only.
 *
 * [mainFrame] is false for a frame inside the page, and true for the page itself and for a new window the page asks
 * for, which this screen loads in place of the page (`createWebViewWithConfiguration`).
 *
 * The host is deliberately not checked, on no frame. The flow starts at a page that signs the user in, and a sign-in
 * may well pass through a host of its own, so a rule for the one host could stop the login on iOS, where nobody can try
 * it yet. Where the certificate itself may come from is settled by [mayCarryCertificate], not here.
 */
internal fun mayNavigate(scheme: String?, mainFrame: Boolean): Boolean =
    !mainFrame || scheme == O5CertificateOrigin.SCHEME

/**
 * WebKit reports a load that the app itself stopped under a domain of its own, which is not in the iOS SDK headers.
 * Code 102 of it is "frame load interrupted", which is what a cancelled navigation gives.
 */
private const val WEB_KIT_ERROR_DOMAIN = "WebKitErrorDomain"
private const val WEB_KIT_FRAME_LOAD_INTERRUPTED = 102L

/** The network failures. The user can do something about each of these: get the phone online and try again. */
private val NETWORK_FAILURES = setOf(
    NSURLErrorNotConnectedToInternet,
    NSURLErrorCannotFindHost,
    NSURLErrorDNSLookupFailed,
    NSURLErrorCannotConnectToHost,
    NSURLErrorNetworkConnectionLost,
    NSURLErrorTimedOut,
    // Mobile data turned off for the app, and roaming turned off. iOS has no internet for us either way.
    NSURLErrorDataNotAllowed,
    NSURLErrorInternationalRoamingOff
)

/**
 * What to tell the user about a navigation that did not load, or null when there is nothing to tell.
 *
 * Null is for a load the app itself stopped: the web view leaving the screen, and the navigation this file cancels
 * because it is not https. Reporting those would put a failure screen in front of the user for something they did not
 * do. Everything else is a failure, and the ones the user can act on get [O5CertificateNetworkException], which makes
 * the import screen show the "you need the internet this once" message in place of the plain failure.
 *
 * The same split as Android, where `O5CredentialWebViewClient` turns the four WebView error codes into the same two
 * answers.
 */
internal fun certificateLoadFailure(domain: String?, code: Long, message: String): Throwable? = when {
    domain == WEB_KIT_ERROR_DOMAIN && code == WEB_KIT_FRAME_LOAD_INTERRUPTED -> null
    domain != NSURLErrorDomain                                               -> Exception(message)
    code == NSURLErrorCancelled                                              -> null
    code in NETWORK_FAILURES                                                 -> O5CertificateNetworkException(message)
    else                                                                     -> Exception(message)
}
