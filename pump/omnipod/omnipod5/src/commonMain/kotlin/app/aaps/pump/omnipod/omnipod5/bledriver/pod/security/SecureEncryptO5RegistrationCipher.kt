package app.aaps.pump.omnipod.omnipod5.bledriver.pod.security

import app.aaps.core.interfaces.protection.SecureEncrypt
import dev.zacsweers.metro.Inject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * [O5RegistrationCipher] over [SecureEncrypt], the key store every platform already has. On iOS that is the Keychain,
 * so the key of the registration data is kept the way OmnipodKit keeps it. The Android counterpart is its own class,
 * `AndroidKeystoreAesCipher`, and it stays: it holds the data of users who paired before this, in its own format.
 *
 * Two things this class is careful about.
 *
 * **It never returns empty.** [SecureEncrypt] answers with an empty string when it cannot encrypt or decrypt, and the
 * caller must check (#5674). `SecureO5RegistrationStorage` does not check: it catches exceptions instead. So an empty
 * answer has to become one. Without that, `persistEntry` would store the empty string, report success, and the user
 * would find at the next app start that the certificate is gone and the pod paired with it cannot be reached.
 *
 * **It carries bytes, not text.** [SecureEncrypt] takes a String. Turning the bytes into text directly would be wrong:
 * `decodeToString` puts U+FFFD in place of any byte that is not valid UTF-8, silently, and a private key mangled that
 * way still looks like a key. Base64 keeps every byte. Today the only caller passes UTF-8 JSON, which would survive
 * either way, but the interface promises bytes and this keeps that promise.
 */
@OptIn(ExperimentalEncodingApi::class)
class SecureEncryptO5RegistrationCipher @Inject constructor(
    private val secureEncrypt: SecureEncrypt
) : O5RegistrationCipher {

    /**
     * Throws when the platform cannot encrypt, and when [plaintext] is empty, which base64 also turns into an empty
     * string and so cannot be told apart from a failure. The caller never stores nothing.
     */
    override fun encrypt(plaintext: ByteArray): String {
        require(plaintext.isNotEmpty()) { "There is nothing to encrypt" }
        val encrypted = secureEncrypt.encrypt(Base64.encode(plaintext), KEY_ALIAS)
        check(encrypted.isNotEmpty()) { "The key store could not encrypt the Omnipod 5 registration data" }
        return encrypted
    }

    /** Throws when the platform cannot decrypt, for example after a restore that the key did not survive. */
    override fun decrypt(encoded: String): ByteArray {
        val decrypted = secureEncrypt.decrypt(encoded)
        check(decrypted.isNotEmpty()) { "The key store could not decrypt the Omnipod 5 registration data" }
        return Base64.decode(decrypted)
    }

    companion object {

        /**
         * Not the name `AndroidKeystoreAesCipher` uses, on purpose. Both would name the same entry of the Android
         * KeyStore, and if this class were ever bound on Android as well, the two would write over each other's key
         * and every user who paired before would lose their stored registration. Never make these two equal.
         */
        const val KEY_ALIAS = "app.aaps.pump.omnipod.o5_registration_key_secure_encrypt"
    }
}
