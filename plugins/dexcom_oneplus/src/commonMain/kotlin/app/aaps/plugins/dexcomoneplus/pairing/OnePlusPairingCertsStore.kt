package app.aaps.plugins.dexcomoneplus.pairing

import app.aaps.plugins.dexcomoneplus.identity.OnePlusSensorPrefs

/**
 * Keeps [OnePlusPairingCerts] in a private file of the app.
 *
 * One file for the phone, not one per sensor slot: the parts belong to the app, not to a sensor, and
 * both slots use the same ones. Forgetting a sensor does not remove them.
 *
 * @param prefs the file [PREFS_FILE] of this phone or watch
 */
class OnePlusPairingCertsStore(private val prefs: OnePlusSensorPrefs) {

    /** The stored parts, or null when the user has not brought them in yet. */
    fun load(): OnePlusPairingCerts? = prefs.getString(KEY_PARTS)?.let(OnePlusPairingCerts::decode)

    fun save(certs: OnePlusPairingCerts) = prefs.edit { putString(KEY_PARTS, certs.encode()) }

    companion object {

        const val PREFS_FILE = "dexcom_oneplus_pairing_certs"
        private const val KEY_PARTS = "parts"
    }
}
