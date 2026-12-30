package app.aaps.pump.omnipod.omnipod5.ui

/**
 * Where the Omnipod 5 certificate page lives, and the name it calls to hand the certificate to the app.
 *
 * Both platforms have to agree on every value here, so they are kept in one place and not written again per platform.
 *
 * - [BRIDGE_NAME] is chosen by the page, not by us. A platform that uses another name simply never hears from the page.
 * - [ORIGIN], [SCHEME] and [HOST] are a security rule. Android hands [ORIGIN] to
 *   `WebViewCompat.addWebMessageListener`, which puts the bridge into pages of that origin only and takes messages
 *   from them only. WebKit has no such list, so the iOS side checks the origin of each message itself
 *   (`mayCarryCertificate`).
 */
internal object O5CertificateOrigin {

    /** The page is only ever loaded over https. */
    const val SCHEME = "https"

    const val HOST = "api.osaid-keymanager.org"

    /** The origin as one string, the form `WebViewCompat` wants. */
    const val ORIGIN = "$SCHEME://$HOST"

    /** The page calls `aapsKeymanagerBridge.postMessage(json)`. */
    const val BRIDGE_NAME = "aapsKeymanagerBridge"
}
