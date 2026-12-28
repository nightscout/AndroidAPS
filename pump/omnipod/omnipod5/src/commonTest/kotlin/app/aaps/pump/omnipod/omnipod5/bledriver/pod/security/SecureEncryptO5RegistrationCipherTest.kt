package app.aaps.pump.omnipod.omnipod5.bledriver.pod.security

import app.aaps.core.interfaces.protection.SecureEncrypt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SecureEncryptO5RegistrationCipherTest {

    @Test
    fun theBytesComeBackAsTheyWentIn() {
        val cipher = SecureEncryptO5RegistrationCipher(WorkingStore())
        val plaintext = """[{"controllerId":1}]""".encodeToByteArray()

        assertContentEquals(plaintext, cipher.decrypt(cipher.encrypt(plaintext)))
    }

    /**
     * The reason the bytes go through base64. These are not valid UTF-8, and `decodeToString` would put U+FFFD in
     * place of each of them. A private key mangled that way still looks like a key, so this must not happen.
     */
    @Test
    fun bytesThatAreNotValidTextSurvive() {
        val cipher = SecureEncryptO5RegistrationCipher(WorkingStore())
        val plaintext = byteArrayOf(0x00, 0xC3.toByte(), 0x28, 0xFF.toByte(), 0xFE.toByte(), 0x80.toByte())

        assertContentEquals(plaintext, cipher.decrypt(cipher.encrypt(plaintext)))
    }

    /**
     * The important one. SecureEncrypt answers with an empty string when it cannot encrypt, and
     * `SecureO5RegistrationStorage.persistEntry` does not check for that: it catches exceptions. If this returned the
     * empty string, the storage would save nothing, say it worked, and the user would lose the certificate at the next
     * app start.
     */
    @Test
    fun aKeyStoreThatCannotEncryptStopsTheCaller() {
        val cipher = SecureEncryptO5RegistrationCipher(RefusingStore())

        assertFailsWith<IllegalStateException> { cipher.encrypt("anything".encodeToByteArray()) }
    }

    /** The same for reading, for example after a restore that the key did not survive. */
    @Test
    fun aKeyStoreThatCannotDecryptStopsTheCaller() {
        val cipher = SecureEncryptO5RegistrationCipher(RefusingStore())

        assertFailsWith<IllegalStateException> { cipher.decrypt("whatever-was-stored") }
    }

    /** Empty bytes cannot be told apart from a failure once base64 has encoded them, so they are refused outright. */
    @Test
    fun thereIsNothingToEncryptIsRefused() {
        val cipher = SecureEncryptO5RegistrationCipher(WorkingStore())

        assertFailsWith<IllegalArgumentException> { cipher.encrypt(ByteArray(0)) }
    }

    @Test
    fun theKeyIsAskedForByItsAlias() {
        val store = WorkingStore()
        SecureEncryptO5RegistrationCipher(store).encrypt("x".encodeToByteArray())

        assertEquals(SecureEncryptO5RegistrationCipher.KEY_ALIAS, store.askedFor)
        assertTrue(SecureEncryptO5RegistrationCipher.KEY_ALIAS.isNotEmpty())
    }

    /** Stands in for the platform key store: it keeps the text, so a round trip can be checked without one. */
    private class WorkingStore : SecureEncrypt {

        var askedFor: String? = null
        private val kept = mutableMapOf<String, String>()

        override fun encrypt(plaintextSecret: String, keystoreAlias: String): String {
            askedFor = keystoreAlias
            val handle = "kept-${kept.size}"
            kept[handle] = plaintextSecret
            return handle
        }

        override fun decrypt(encryptedSecret: String): String = kept[encryptedSecret].orEmpty()
        override fun isValidDataString(data: String?): Boolean = data != null && kept.containsKey(data)
        override fun deleteKey(keystoreAlias: String) = Unit
    }

    /** A key store that cannot do the work: the empty answer the interface describes. */
    private class RefusingStore : SecureEncrypt {

        override fun encrypt(plaintextSecret: String, keystoreAlias: String): String = ""
        override fun decrypt(encryptedSecret: String): String = ""
        override fun isValidDataString(data: String?): Boolean = false
        override fun deleteKey(keystoreAlias: String) = Unit
    }
}
