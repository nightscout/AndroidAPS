package app.aaps.pump.omnipod.omnipod5.bledriver.pod.security

/**
 * Encrypts and decrypts the stored registration data with a key that the platform keeps safe (Android:
 * `AndroidKeystoreAesCipher`, a key in the Android Keystore). A small interface, so that the logic of
 * [SecureO5RegistrationStorage] can be tested with a fake.
 */
interface O5RegistrationCipher {

    fun encrypt(plaintext: ByteArray): String
    fun decrypt(encoded: String): ByteArray
}
