package app.aaps.pump.omnipod.omnipod5.bledriver.pod.security

import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5RegistrationData
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import java.util.Base64

/**
 * [SecureO5RegistrationStorage] with a fake cipher and a fake preference store. The real cipher needs the Android
 * Keystore, so it cannot run in a unit test. The fake cipher is base64 with a marker, so the tests also see that the
 * stored text is not the plain JSON.
 */
class SecureO5RegistrationStorageTest {

    /** Base64 with a marker in front. [failDecrypt] and [failEncrypt] make it throw, like a lost Keystore key. */
    private class FakeCipher : O5RegistrationCipher {

        var failDecrypt = false
        var failEncrypt = false

        override fun encrypt(plaintext: ByteArray): String {
            if (failEncrypt) throw IllegalStateException("no key")
            return MARKER + Base64.getEncoder().encodeToString(plaintext)
        }

        override fun decrypt(encoded: String): ByteArray {
            if (failDecrypt) throw IllegalStateException("key gone")
            require(encoded.startsWith(MARKER)) { "not encrypted by this cipher" }
            return Base64.getDecoder().decode(encoded.removePrefix(MARKER))
        }

        companion object {

            const val MARKER = "enc:"
        }
    }

    private var stored: String? = null
    private val cipher = FakeCipher()
    private val preferences: Preferences = mock {
        on { getIfExists(eq(O5StringNonPreferenceKey.RegistrationData)) } doAnswer { stored }
        on { put(eq(O5StringNonPreferenceKey.RegistrationData), any<String>()) } doAnswer { stored = it.getArgument(1) }
    }
    private val storage = SecureO5RegistrationStorage(AAPSLoggerTest(), preferences, cipher)

    private fun data(controllerId: Long, publicKeyHex: String = "0a0b") = O5RegistrationData(
        controllerId = controllerId,
        privateKeyHex = "0102",
        publicKeyHex = publicKeyHex,
        intermediateCABase64 = "AQID",
        tlsCertificateBase64 = "BAUG"
    )

    private fun storedJson(): String = String(cipher.decrypt(stored!!), Charsets.UTF_8)

    private fun clearRegistry() {
        O5RegistrationData.allValues.forEach { O5RegistrationData.remove(it.controllerId) }
    }

    @BeforeEach
    fun setUp() = clearRegistry()

    @AfterEach
    fun tearDown() = clearRegistry()

    @Test
    fun `loadAndInstallAll does nothing when nothing was stored`() {
        storage.loadAndInstallAll()

        stored = ""
        storage.loadAndInstallAll()

        assertThat(O5RegistrationData.isEmpty).isTrue()
    }

    @Test
    fun `persistEntry stores encrypted text, and loadAndInstallAll installs it again after a restart`() {
        val d = data(0x11223344L)
        assertThat(storage.persistEntry(d, O5RegistrationData.O5RegistrationSource.IMPORTED)).isTrue()

        assertThat(stored).startsWith(FakeCipher.MARKER)
        assertThat(stored).doesNotContain("0a0b")

        // A new storage object with an empty registry is like a cold start of the app.
        val afterRestart = SecureO5RegistrationStorage(AAPSLoggerTest(), preferences, cipher)
        afterRestart.loadAndInstallAll()

        assertThat(O5RegistrationData.get(0x11223344L)).isEqualTo(d)
        assertThat(O5RegistrationData.source(0x11223344L)).isEqualTo(O5RegistrationData.O5RegistrationSource.IMPORTED)
    }

    @Test
    fun `persistEntry keeps other entries and replaces the entry with the same controller id`() {
        storage.persistEntry(data(1L), O5RegistrationData.O5RegistrationSource.IMPORTED)
        storage.persistEntry(data(2L), O5RegistrationData.O5RegistrationSource.DOWNLOADED)
        storage.persistEntry(data(1L, publicKeyHex = "ffee"), O5RegistrationData.O5RegistrationSource.IMPORTED)

        storage.loadAndInstallAll()

        assertThat(O5RegistrationData.allValues.map { it.controllerId }).containsExactly(1L, 2L)
        assertThat(O5RegistrationData.get(1L)!!.publicKeyHex).isEqualTo("ffee")
        assertThat(O5RegistrationData.source(2L)).isEqualTo(O5RegistrationData.O5RegistrationSource.DOWNLOADED)
    }

    @Test
    fun `removeEntry removes only that entry from the store, not from the registry`() {
        storage.persistEntry(data(1L), O5RegistrationData.O5RegistrationSource.IMPORTED)
        storage.persistEntry(data(2L), O5RegistrationData.O5RegistrationSource.IMPORTED)
        O5RegistrationData.install(data(1L), O5RegistrationData.O5RegistrationSource.IMPORTED)

        storage.removeEntry(1L)

        assertThat(O5RegistrationData.contains(1L)).isTrue()
        clearRegistry()
        storage.loadAndInstallAll()
        assertThat(O5RegistrationData.allValues.map { it.controllerId }).containsExactly(2L)
    }

    @Test
    fun `an unknown source name in the store is read as IMPORTED`() {
        val json = """[{"controllerId":5,"privateKeyHex":"0102","publicKeyHex":"0a0b",""" +
            """"intermediateCABase64":"AQID","tlsCertificateBase64":"BAUG","sourceName":"FROM_THE_FUTURE"}]"""
        stored = cipher.encrypt(json.toByteArray(Charsets.UTF_8))

        storage.loadAndInstallAll()

        assertThat(O5RegistrationData.get(5L)).isEqualTo(data(5L))
        assertThat(O5RegistrationData.source(5L)).isEqualTo(O5RegistrationData.O5RegistrationSource.IMPORTED)
    }

    @Test
    fun `entries that Gson wrote on a phone are read`() {
        // Gson on Android writes the fields in alphabetical order, and = as \u003d.
        val json = """[{"controllerId":7,"intermediateCABase64":"AQ\u003d\u003d","privateKeyHex":"0102",""" +
            """"publicKeyHex":"0a0b","sourceName":"BUILT_IN","tlsCertificateBase64":"BAUG"}]"""
        stored = cipher.encrypt(json.toByteArray(Charsets.UTF_8))

        storage.loadAndInstallAll()

        assertThat(O5RegistrationData.get(7L)).isEqualTo(
            O5RegistrationData(controllerId = 7L, privateKeyHex = "0102", publicKeyHex = "0a0b", intermediateCABase64 = "AQ==", tlsCertificateBase64 = "BAUG")
        )
        assertThat(O5RegistrationData.source(7L)).isEqualTo(O5RegistrationData.O5RegistrationSource.BUILT_IN)
    }

    /** The fields of a stored entry, for Gson, as an older build reads them. */
    private data class GsonEntry(
        val controllerId: Long,
        val privateKeyHex: String,
        val publicKeyHex: String,
        val intermediateCABase64: String,
        val tlsCertificateBase64: String,
        val sourceName: String
    )

    @Test
    fun `an older build reads what this build stores`() {
        storage.persistEntry(data(3L).copy(intermediateCABase64 = "AQ=="), O5RegistrationData.O5RegistrationSource.IMPORTED)

        val read = Gson().fromJson(storedJson(), Array<GsonEntry>::class.java).toList()

        assertThat(read).containsExactly(GsonEntry(3L, "0102", "0a0b", "AQ==", "BAUG", "IMPORTED"))
    }

    @Test
    fun `a stored JSON null is read as no entries`() {
        stored = cipher.encrypt("null".toByteArray(Charsets.UTF_8))

        storage.loadAndInstallAll()

        assertThat(O5RegistrationData.isEmpty).isTrue()
    }

    @Test
    fun `loadAndInstallAll does not throw and installs nothing when the store cannot be decrypted`() {
        storage.persistEntry(data(1L), O5RegistrationData.O5RegistrationSource.IMPORTED)
        cipher.failDecrypt = true

        storage.loadAndInstallAll()

        assertThat(O5RegistrationData.isEmpty).isTrue()
    }

    @Test
    fun `loadAndInstallAll does not throw when the decrypted text is not JSON`() {
        stored = cipher.encrypt("this is not json".toByteArray(Charsets.UTF_8))

        storage.loadAndInstallAll()

        assertThat(O5RegistrationData.isEmpty).isTrue()
    }

    @Test
    fun `persistEntry starts a new store when the old one cannot be decrypted`() {
        // After a device restore the Keystore key is gone. The old entries cannot be read, so only the new one is kept.
        storage.persistEntry(data(1L), O5RegistrationData.O5RegistrationSource.IMPORTED)
        cipher.failDecrypt = true

        storage.persistEntry(data(2L), O5RegistrationData.O5RegistrationSource.IMPORTED)

        cipher.failDecrypt = false
        assertThat(storedJson()).contains("\"controllerId\":2")
        assertThat(storedJson()).doesNotContain("\"controllerId\":1")
    }

    @Test
    fun `persistEntry says that nothing was stored when encryption fails, and does not throw`() {
        cipher.failEncrypt = true

        assertThat(storage.persistEntry(data(1L), O5RegistrationData.O5RegistrationSource.IMPORTED)).isFalse()

        assertThat(stored).isNull()
        verify(preferences, never()).put(eq(O5StringNonPreferenceKey.RegistrationData), any<String>())
    }

    @Test
    fun `removeEntry does not throw when encryption fails, and the store stays as it was`() {
        storage.persistEntry(data(1L), O5RegistrationData.O5RegistrationSource.IMPORTED)
        val before = stored
        cipher.failEncrypt = true

        storage.removeEntry(1L)

        assertThat(stored).isEqualTo(before)
    }
}
