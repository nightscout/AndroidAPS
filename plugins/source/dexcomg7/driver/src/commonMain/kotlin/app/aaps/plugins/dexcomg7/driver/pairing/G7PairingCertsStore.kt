package app.aaps.plugins.dexcomg7.driver.pairing

import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs

/**
 * Keeps [G7PairingCerts] in a private file of the app.
 *
 * One file for the phone, not one per sensor slot: the parts belong to the app, not to a sensor, and
 * both slots use the same ones. Forgetting a sensor does not remove them.
 *
 * @param prefs the file [PREFS_FILE] of this phone or watch
 */
class G7PairingCertsStore(private val prefs: G7SensorPrefs) {

    /** The stored parts, or null when they are not downloaded yet. */
    fun load(): G7PairingCerts? = prefs.getString(KEY_PARTS)?.let(G7PairingCerts::decode)

    /** The SHA-256 of the file that the stored parts came from, or null when they did not come from a file. */
    fun fileSha256(): String? = prefs.getString(KEY_FILE_SHA256)

    /** @param fileSha256 the SHA-256 of the file with [certs], or null when they did not come from a file */
    fun save(certs: G7PairingCerts, fileSha256: String? = null) = prefs.edit {
        putString(KEY_PARTS, certs.encode())
        putString(KEY_FILE_SHA256, fileSha256)
    }

    companion object {

        /** Stored on phones and watches: the name from before the driver was renamed to G7. */
        const val PREFS_FILE = "dexcom_oneplus_pairing_certs"
        private const val KEY_PARTS = "parts"
        private const val KEY_FILE_SHA256 = "file_sha256"
    }
}
