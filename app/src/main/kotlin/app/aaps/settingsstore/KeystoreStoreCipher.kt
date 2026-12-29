package app.aaps.settingsstore

import android.annotation.SuppressLint
import android.security.KeyStoreException
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import app.aaps.core.interfaces.sharedPreferences.SealedDataUnreadableException
import app.aaps.core.interfaces.sharedPreferences.StoreCipher
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.thread

/**
 * AES-256-GCM for the settings store, with the key in the Android Keystore ([AndroidKeystoreKeys]).
 *
 * The key cannot be read out of the Keystore, not even by this app, which is why the store asks this class
 * to do the work instead of asking for a key. It does not need a fingerprint or a PIN, so the loop can use
 * it in the background, and it is never in a backup. A phone that loses it - a Keystore reset, a broken
 * Keystore after an update - cannot read the settings any more.
 *
 * The same rules as `KeychainStoreCipher` on iOS and `VaultStoreCipher` on desktop:
 * - The key is looked up once and then kept, so a save does not ask the Keystore for it each time.
 * - Only a write makes a key when there is none. A read that finds no key reports the data as unreadable
 *   instead: making a key there would replace one that may only be missing for now.
 * - The Keystore failing is not "no key". It can fail for a moment around boot, so a failure is tried
 *   again a few times before it is passed on.
 * - A write does not wait for ever. The Keystore is another process, and a call that never came back would stop
 *   every later save (issue #5828). After [limitMs] the call counts as a failure and a new one is made.
 *
 * ```
 * sealed = iv (12 bytes) | ciphertext | GCM tag (16 bytes)
 * ```
 * The Keystore chooses the IV itself; it does not accept one from the app.
 */
class KeystoreStoreCipher(private val keys: Keys, private val limitMs: Long = LIMIT_MS) : StoreCipher {

    /** Where the key lives: the Android Keystore in the app, memory in a test. */
    interface Keys {

        /**
         * The key, or null when there is none. Throws [SealedDataUnreadableException] for a key that exists but
         * cannot be used. Any other exception is a Keystore failure, and it is tried again.
         */
        fun load(): SecretKey?

        fun create(): SecretKey

        /** Removes the key. Nothing happens when there is none. */
        fun delete()
    }

    @Volatile private var key: SecretKey? = null

    /** The writes that wait for the Keystore now, also those nobody waits for any more. */
    private val waiting = AtomicInteger()

    override fun encrypt(plain: ByteArray): ByteArray = withRetry {
        withTimeLimit {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, keyForWrite())
            val iv = cipher.iv
            check(iv.size == IV_BYTES) { "The Keystore chose an IV of ${iv.size} bytes" }
            iv + cipher.doFinal(plain)
        }
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        if (sealed.size < IV_BYTES + TAG_BYTES) throw SealedDataUnreadableException("The settings store is too short")
        return withRetry {
            val key = key ?: keys.load()?.also { key = it }
                ?: throw SealedDataUnreadableException("There is no key for the settings store in the Keystore")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            try {
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, sealed, 0, IV_BYTES))
                cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
            } catch (e: AEADBadTagException) {
                throw SealedDataUnreadableException("The settings store does not open with the key in the Keystore", e)
            } catch (e: InvalidKeyException) {
                // A Keystore failure comes as this too. It can pass, so it is tried again.
                if (e.isKeystoreFailure()) throw e
                // The key is there but cannot be used, which waiting does not change.
                throw SealedDataUnreadableException("The Keystore key of the settings store cannot be used", e)
            }
        }
    }

    /** Locked, so two first writes cannot each make a key, the second replacing the first. */
    @Synchronized
    private fun keyForWrite(): SecretKey = key ?: (keys.load() ?: keys.create()).also { key = it }

    /**
     * Runs [block] on a thread of its own and waits [limitMs] for it. A call to the Keystore cannot be stopped, so
     * the thread of one that hangs is left behind. No more than [MAX_WAITING] of them: then a write fails at once,
     * until one comes back.
     */
    private fun <T> withTimeLimit(block: () -> T): T {
        check(waiting.get() < MAX_WAITING) { "The Keystore does not answer" }
        val task = FutureTask(block)
        waiting.incrementAndGet()
        thread(isDaemon = true, name = "SettingsKeystore") {
            try {
                task.run()
            } finally {
                waiting.decrementAndGet()
            }
        }
        return try {
            task.get(limitMs, TimeUnit.MILLISECONDS)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } catch (e: TimeoutException) {
            throw IllegalStateException("The Keystore did not answer within $limitMs ms", e)
        }
    }

    private fun <T> withRetry(block: () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: SealedDataUnreadableException) {
                throw e
            } catch (e: Exception) {
                if (++attempt >= ATTEMPTS) throw e
                Thread.sleep(RETRY_DELAY_MS * attempt)
            }
        }
    }

    private companion object {

        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BYTES = 16
        const val ATTEMPTS = 3
        const val RETRY_DELAY_MS = 100L

        /** Far above a slow phone. All attempts together stay below `EncryptedKeyValueStore.WRITE_LIMIT`. */
        const val LIMIT_MS = 10_000L
        const val MAX_WAITING = 5
    }
}

/**
 * The key of the settings store in the Android Keystore, under [alias].
 *
 * In the trusted environment of the main processor, never in StrongBox: StrongBox is a separate, slow chip
 * made for small data, and the store encrypts the whole settings file on every save.
 */
class AndroidKeystoreKeys(private val alias: String) : KeystoreStoreCipher.Keys {

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    override fun load(): SecretKey? = try {
        // getKey, not getEntry. getEntry first asks whether the alias exists, and the Keystore answers "no"
        // when it fails, so a Keystore failure looked like a missing key (issue #5412). getKey returns null
        // only when there is no key, and passes a failure on as UnrecoverableKeyException with the cause.
        keyStore().getKey(alias, null) as? SecretKey
    } catch (e: UnrecoverableKeyException) {
        if (e.isKeystoreFailure()) throw e
        throw SealedDataUnreadableException("The Keystore key of the settings store cannot be loaded", e)
    }

    override fun create(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).apply { init(spec) }.generateKey()
    }

    // No check first whether the key exists: the Keystore answers "no" when it fails, and then the key stayed
    // without a word. deleteEntry does nothing when there is no key, and throws when the Keystore fails.
    override fun delete() = keyStore().deleteEntry(alias)

    private companion object {

        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}

/**
 * The Keystore failed, which can pass, rather than the key being gone or broken. The Keystore's own error,
 * [KeyStoreException] of `android.security`, is then among the causes. [UserNotAuthenticatedException]
 * means a locked Keystore here, because this key does not need the user to unlock it.
 */
// The class is public from API 33, but it is in Android 12 and 12L too, so the check works on all supported versions.
@SuppressLint("NewApi")
private fun Throwable.isKeystoreFailure(): Boolean =
    generateSequence(this) { it.cause }.any { it is KeyStoreException || it is UserNotAuthenticatedException }
