package app.aaps.implementation.protection

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.protection.SecureEncrypt
import app.aaps.core.objects.crypto.CryptoUtil
import app.aaps.core.utils.hexStringToByteArray
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.security.KeyStore
import java.security.KeyStoreException
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts short secrets with an AES/GCM key in the Android Keystore. The key never leaves the phone.
 *
 * The encrypted string is `<sha256>:<alias>:<iv>:<cipher>`, see [SecureEncrypt].
 *
 * Keys are made in the normal Keystore (the TEE), not in StrongBox. Up to 4.0.0 a new key was made in StrongBox when the
 * phone had one. StrongBox is slower and allows fewer operations at a time, and on some phones every use of a key made
 * there failed with "Keystore operation failed" (#5674). The callers moved to new aliases, so their keys are made again.
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class SecureEncryptImpl(
    private val log: AAPSLogger,
    private val cryptoUtil: CryptoUtil
) : SecureEncrypt {

    /** The aliases whose key was logged already in this process, so the log says once where each key is. */
    private val keysLogged: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @OptIn(ExperimentalStdlibApi::class)
    override fun encrypt(plaintextSecret: String, keystoreAlias: String): String {
        if (plaintextSecret.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, existingKey(keystoreAlias) ?: newKey(keystoreAlias))
            val encrypted = cipher.doFinal(plaintextSecret.toByteArray())
            val data = listOf(keystoreAlias, cipher.iv.toHexString(), encrypted.toHexString()).joinToString(SEPARATOR)
            cryptoUtil.sha256(data) + SEPARATOR + data
        } catch (e: Exception) {
            // Empty, never a string without cipher text: that one looked like a stored secret, so a PIN or a QR code was
            // shown that could never work (#5674).
            log.error(LTag.CORE, "$MODULE: encrypt with alias=$keystoreAlias failed: $e")
            ""
        }
    }

    override fun decrypt(encryptedSecret: String): String {
        val parts = encryptedSecret.split(SEPARATOR)
        if (parts.size != 4 || !isValidDataString(encryptedSecret)) return ""
        val (_, alias, ivHex, cipherHex) = parts
        // Written by a version that stored a failed encrypt like this: there is nothing to decrypt.
        if (cipherHex.isEmpty()) return ""
        return try {
            val key = existingKey(alias) ?: throw KeyStoreException("no key for alias=$alias")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, ivHex.hexStringToByteArray()))
            String(cipher.doFinal(cipherHex.hexStringToByteArray()))
        } catch (e: Exception) {
            log.error(LTag.CORE, "$MODULE: decrypt with alias=$alias failed: $e")
            ""
        }
    }

    override fun deleteKey(keystoreAlias: String) {
        try {
            val keyStore = keyStore()
            // containsAlias answers "no" when the Keystore fails: then the key stays, which is the safe side.
            if (keyStore.containsAlias(keystoreAlias)) {
                keyStore.deleteEntry(keystoreAlias)
                keysLogged.remove(keystoreAlias)
                log.info(LTag.CORE, "$MODULE: deleted the key of alias=$keystoreAlias")
            }
        } catch (e: Exception) {
            log.error(LTag.CORE, "$MODULE: deleting the key of alias=$keystoreAlias failed: $e")
        }
    }

    /** True when the first part of [data] is the hash of the rest. */
    override fun isValidDataString(data: String?): Boolean {
        if (data.isNullOrEmpty() || data.split(SEPARATOR).size <= 1) return false
        return data.substringBefore(SEPARATOR) == cryptoUtil.sha256(data.substringAfter(SEPARATOR))
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    /**
     * The key of [alias], or null when there is none. A failing Keystore throws. `getKey`, not `containsAlias` or
     * `getEntry`: those answer "no key" when the Keystore fails, and a new key made then replaced the one that made
     * every stored secret (the same trap as #5412).
     */
    private fun existingKey(alias: String): SecretKey? =
        (keyStore().getKey(alias, null) as? SecretKey)?.also { logKey(alias, it) }

    private fun newKey(alias: String): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).apply { init(spec) }.generateKey()
        log.info(LTag.CORE, "$MODULE: made a new key for alias=$alias")
        logKey(alias, key)
        return key
    }

    /** Once per alias and process: where the key is kept. A key in StrongBox was made by 4.0.0 or older (#5674). */
    private fun logKey(alias: String, key: SecretKey) {
        if (!keysLogged.add(alias)) return
        try {
            val info = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE).getKeySpec(key, KeyInfo::class.java) as KeyInfo
            log.info(LTag.CORE, "$MODULE: the key of alias=$alias is kept in ${securityLevelName(info.securityLevel)}")
        } catch (e: Exception) {
            log.error(LTag.CORE, "$MODULE: where the key of alias=$alias is kept is not known: $e")
        }
    }

    private fun securityLevelName(level: Int): String = when (level) {
        KeyProperties.SECURITY_LEVEL_STRONGBOX           -> "StrongBox"
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE"
        KeyProperties.SECURITY_LEVEL_SOFTWARE            -> "software"
        else                                             -> "unknown ($level)"
    }

    private companion object {

        const val MODULE = "ENCRYPT"
        const val SEPARATOR = ":"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}
