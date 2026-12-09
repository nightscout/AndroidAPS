package app.aaps.core.interfaces.protection

/**
 * Encrypts short secrets with a key the platform keeps (Android Keystore, iOS Keychain, the desktop vault).
 *
 * Every platform writes the same string, `<sha256>:<alias>:<iv>:<cipher>`. It names the key it was made with, so a
 * secret made with an older alias still decrypts after the caller moved to a new one ([reencrypt]).
 */
interface SecureEncrypt {

    /**
     * Encrypts [plaintextSecret] with the key of [keystoreAlias], made on first use.
     * Returns the encrypted string, or an empty string when it cannot be encrypted. The caller must check for empty:
     * there is nothing to store then (#5674).
     */
    fun encrypt(plaintextSecret: String, keystoreAlias: String): String

    /** Decrypts [encryptedSecret] with the key it names. Returns an empty string when it cannot be decrypted. */
    fun decrypt(encryptedSecret: String): String

    /**
     * Check if header part of the data string is valid hash
     */
    fun isValidDataString(data: String?): Boolean

    /***
     * Delete a key from the Android KeyStore by alias. No-op if alias is absent.
     * Intended for removing orphaned legacy aliases after a migration to a new alias.
     */
    fun deleteKey(keystoreAlias: String)

}

/** The alias of the key that made [encryptedSecret], or null when it names none (it is not an encrypted string). */
fun encryptedSecretAlias(encryptedSecret: String): String? = encryptedSecret.split(":").getOrNull(1)?.takeIf { it.isNotEmpty() }

/**
 * [encryptedSecret] encrypted again with the key of [keystoreAlias], when the key of another alias made it.
 * Null when there is nothing to do, or when it cannot be decrypted or encrypted now. The caller keeps the old string
 * then: it still decrypts with the key it names.
 */
fun SecureEncrypt.reencrypt(encryptedSecret: String, keystoreAlias: String): String? {
    val alias = encryptedSecretAlias(encryptedSecret) ?: return null
    if (alias == keystoreAlias || !isValidDataString(encryptedSecret)) return null
    val plain = decrypt(encryptedSecret).ifEmpty { return null }
    return encrypt(plain, keystoreAlias).ifEmpty { null }
}
