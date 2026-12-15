package app.aaps.implementation.protection

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.protection.encryptedSecretAlias
import app.aaps.core.interfaces.protection.reencrypt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Encrypting and decrypting secrets on iOS.
 *
 * The Keychain is faked, which is the reason it sits behind an interface: a test binary has no
 * keychain entitlements, so reaching the real one would make the cipher untestable. Everything else
 * here - the AES-GCM, the format, the header hash - is the production path.
 */
class IosSecureEncryptTest {

    private object SilentLogger : AAPSLogger {

        override fun debug(message: String) {}
        override fun debug(enable: Boolean, tag: LTag, message: String) {}
        override fun debug(tag: LTag, message: String) {}
        override fun debug(tag: LTag, accessor: () -> String) {}
        override fun debug(tag: LTag, format: String, vararg arguments: Any?) {}
        override fun warn(tag: LTag, message: String) {}
        override fun warn(tag: LTag, format: String, vararg arguments: Any?) {}
        override fun info(tag: LTag, message: String) {}
        override fun info(tag: LTag, format: String, vararg arguments: Any?) {}
        override fun error(tag: LTag, message: String) {}
        override fun error(tag: LTag, message: String, throwable: Throwable) {}
        override fun error(tag: LTag, format: String, vararg arguments: Any?) {}
        override fun error(message: String) {}
        override fun error(message: String, throwable: Throwable) {}
        override fun error(format: String, vararg arguments: Any?) {}
        override fun debug(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {}
        override fun info(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {}
        override fun warn(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {}
        override fun error(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {}
    }

    private val keychain = FakeKeychain()
    private val secure = IosSecureEncrypt(SilentLogger, keychain)

    // ---- the round trip --------------------------------------------------------------------------

    @Test
    fun `a secret survives encryption and decryption`() {
        val encrypted = secure.encrypt("my nightscout token", "alias1")

        assertEquals("my nightscout token", secure.decrypt(encrypted))
    }

    @Test
    fun `a unicode secret survives`() {
        val secret = "hÄ›slo-Ð¿Ð°Ñ€Ð¾Ð»ÑŒ-🔑"

        assertEquals(secret, secure.decrypt(secure.encrypt(secret, "alias1")))
    }

    @Test
    fun `an empty secret is not encrypted`() {
        assertEquals("", secure.encrypt("", "alias1"))
        assertEquals("", secure.decrypt(""))
    }

    /**
     * A fresh IV every time.
     *
     * Encrypting the same secret twice must not produce the same ciphertext - reusing an IV under
     * one GCM key is the classic way to leak what the plaintexts have in common.
     */
    @Test
    fun `the same secret encrypts differently each time`() {
        val first = secure.encrypt("same", "alias1")
        val second = secure.encrypt("same", "alias1")

        assertNotEquals(first, second)
        assertEquals("same", secure.decrypt(first))
        assertEquals("same", secure.decrypt(second))
    }

    // ---- the envelope ----------------------------------------------------------------------------

    @Test
    fun `the stored string carries its alias`() {
        val encrypted = secure.encrypt("secret", "myAlias")

        assertEquals("myAlias", encrypted.split(":")[1])
    }

    @Test
    fun `a valid string validates`() {
        assertTrue(secure.isValidDataString(secure.encrypt("secret", "alias1")))
    }

    @Test
    fun `rubbish does not validate`() {
        assertFalse(secure.isValidDataString(null))
        assertFalse(secure.isValidDataString(""))
        assertFalse(secure.isValidDataString("no separator here"))
        assertFalse(secure.isValidDataString(":"))
    }

    /**
     * The header hash is what turns a tampered or truncated string into a refusal.
     *
     * The last hex digit is changed to a different one. Writing a fixed "ff" over the last byte, as
     * this test did, changed nothing when that byte was already 0xFF - 1 run in 256 - and the test failed.
     */
    @Test
    fun `a tampered body no longer validates`() {
        val encrypted = secure.encrypt("secret", "alias1")
        val tampered = encrypted.dropLast(1) + if (encrypted.last() == '0') '1' else '0'

        assertNotEquals(encrypted, tampered)
        assertFalse(secure.isValidDataString(tampered))
        assertEquals("", secure.decrypt(tampered))
    }

    // ---- keys ------------------------------------------------------------------------------------

    /** Two aliases are two keys, so one cannot read the other's secret. */
    @Test
    fun `a secret cannot be read back under a different alias`() {
        val encrypted = secure.encrypt("secret", "alias1")
        val movedToOtherAlias = encrypted.replaceFirst(":alias1:", ":alias2:")

        // The header no longer matches the body, so it is refused before the key is even consulted.
        assertEquals("", secure.decrypt(movedToOtherAlias))
    }

    /** After the key is deleted the old ciphertext is unreadable. */
    @Test
    fun `deleting the key makes old data undecryptable`() {
        val encrypted = secure.encrypt("secret", "alias1")
        secure.deleteKey("alias1")

        assertEquals("", secure.decrypt(encrypted))
    }

    /** Decrypting only reads: a new key could not read the secret anyway. */
    @Test
    fun `decrypting does not make a key`() {
        val encrypted = secure.encrypt("secret", "alias1")
        secure.deleteKey("alias1")

        assertEquals("", secure.decrypt(encrypted))
        assertNull(keychain.load("alias1"))
    }

    /**
     * A Keychain that cannot be read but still takes a write. The key is only out of reach, so a new key must not be
     * stored over it: every secret under the old one would be lost.
     */
    @Test
    fun `a Keychain that cannot be read gets no new key`() {
        val encrypted = secure.encrypt("secret", "alias1")
        val oldKey = keychain.load("alias1")
        val unreadable = UnreadableKeychain(keychain)
        val cut = IosSecureEncrypt(SilentLogger, unreadable)

        assertEquals("", cut.encrypt("other secret", "alias1"))
        assertEquals("", cut.decrypt(encrypted))

        assertEquals(0, unreadable.stores)
        assertTrue(oldKey.contentEquals(keychain.load("alias1")))
        assertEquals("secret", secure.decrypt(encrypted))
    }

    @Test
    fun `a key is created once and reused`() {
        secure.encrypt("first", "alias1")
        val key = keychain.load("alias1")
        secure.encrypt("second", "alias1")

        assertTrue(key.contentEquals(keychain.load("alias1")))
    }

    // ---- moving to a new alias (#5674) -----------------------------------------------------------

    /**
     * The client-control secrets and the export password move to a new alias at start. The shared code reads the alias
     * out of the stored string, so this checks that the iOS string names it where that code looks, and that the old key
     * can go once the secret is moved.
     */
    @Test
    fun `a secret moves to a new alias and still decrypts when the old key is gone`() {
        val old = secure.encrypt("client secret", "OldAlias")

        val moved = assertNotNull(secure.reencrypt(old, "NewAlias"), "the secret was not moved")
        secure.deleteKey("OldAlias")

        assertEquals("NewAlias", encryptedSecretAlias(moved))
        assertEquals("client secret", secure.decrypt(moved))
    }

    @Test
    fun `a secret already on the alias is not moved`() {
        assertNull(secure.reencrypt(secure.encrypt("client secret", "NewAlias"), "NewAlias"))
    }

    /** The caller keeps the old string then, and keeps the old key: nothing is lost. */
    @Test
    fun `a secret the old key cannot read is not moved`() {
        val old = secure.encrypt("client secret", "OldAlias")
        secure.deleteKey("OldAlias")

        assertNull(secure.reencrypt(old, "NewAlias"))
    }

    /** Before the first unlock the Keychain does not answer. The move waits for the next start, the secret is kept. */
    @Test
    fun `a Keychain that does not answer moves nothing and the secret survives`() {
        val old = secure.encrypt("client secret", "OldAlias")
        keychain.unavailableStatus = ERR_SEC_INTERACTION_NOT_ALLOWED

        assertNull(secure.reencrypt(old, "NewAlias"))

        keychain.unavailableStatus = null
        assertEquals("client secret", secure.decrypt(old))
    }

    /** Reads fail the way [AppleKeychain] fails them, writes go through to [inner] and are counted. */
    private class UnreadableKeychain(private val inner: FakeKeychain) : Keychain {

        var stores = 0

        override fun load(alias: String): ByteArray? = null
        override fun loadStrict(alias: String): ByteArray? = throw KeychainUnavailableException(ERR_SEC_INTERACTION_NOT_ALLOWED)
        override fun store(alias: String, key: ByteArray) {
            stores++
            inner.store(alias, key)
        }

        override fun delete(alias: String): Boolean = inner.delete(alias)
    }

    private companion object {

        /** `errSecInteractionNotAllowed`: the phone has not been unlocked since it started. */
        const val ERR_SEC_INTERACTION_NOT_ALLOWED = -25308
    }
}
