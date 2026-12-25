package app.aaps.pump.omnipod.omnipod5.ui

/**
 * The certificate page could not be reached: no internet, no answer from the host, or the connection timed out. The
 * import screen shows the "one time internet" message for this, and the plain failure message for anything else.
 *
 * It extends `Exception` and not an IO exception, because commonMain has none. `MessageIOException` in
 * `:pump:omnipod:common` is written the same way for the same reason. Nothing matches on the type of the base: the
 * import screen tests for this class itself, and the view model takes any `Throwable`.
 */
internal class O5CertificateNetworkException(message: String) : Exception(message)
