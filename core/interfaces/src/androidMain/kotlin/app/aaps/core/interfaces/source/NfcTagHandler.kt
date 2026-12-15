package app.aaps.core.interfaces.source

import android.nfc.Tag

/**
 * A driver that reads a sensor over NFC. The main activity gives each handler the tag that opened the app, so the
 * activity does not depend on a driver module.
 */
interface NfcTagHandler {

    /**
     * Takes [tag] when the driver is the active BG source. Returns the simple class name of the plugin whose screen
     * shows the scan, or null when the tag is not taken. The handler must not write to the sensor without the user's
     * consent: the system gives the tag to the app when the phone only touches it.
     */
    fun offerTag(tag: Tag): String?
}
