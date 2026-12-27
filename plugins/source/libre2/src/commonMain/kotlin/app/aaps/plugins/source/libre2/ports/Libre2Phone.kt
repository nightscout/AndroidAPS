package app.aaps.plugins.source.libre2.ports

import androidx.compose.runtime.Composable

/**
 * What the screens of the driver need of the phone itself: NFC, the Bluetooth permission, its settings and its share
 * sheet. One implementation for each platform that has this driver.
 */
interface Libre2Phone {

    /** Null when the phone has no NFC. */
    fun isNfcOn(): Boolean?

    fun isBluetoothAllowed(): Boolean

    /** A phone that does not tell counts as on, as in the Dexcom G7 driver. */
    fun isBluetoothOn(): Boolean

    fun openNfcSettings()

    fun shareLog(text: String)

    /** While it is on the screen, each sensor that is held to the phone goes to [onTag], and to no other app. */
    @Composable
    fun NfcReader(onTag: (Libre2Tag) -> Unit)

    /** Gives a function that asks the user for the Bluetooth permission. [onAnswer] runs after each answer. */
    @Composable
    fun rememberPermissionRequest(onAnswer: () -> Unit): () -> Unit
}
