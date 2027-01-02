package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.download.VerifiedFileDownloader
import app.aaps.core.interfaces.download.VerifiedFileResult
import app.aaps.core.interfaces.download.VerifiedFileSource
import app.aaps.core.interfaces.source.emulator.CgmEmulatorControl
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCerts
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** When the certificates are downloaded, and when those on the phone stay. */
class DexcomG7CertsLoaderTest {

    private val store = G7PairingCertsStore(MemoryPrefs())
    private val host: DexcomG7Host = mock<DexcomG7Host>().also { whenever(it.pairingCertsStore()).thenReturn(store) }
    private var downloads = 0
    private var answer: VerifiedFileResult = VerifiedFileResult.Ready(file(NEW))
    private val downloader = object : VerifiedFileDownloader {
        override suspend fun download(source: VerifiedFileSource): VerifiedFileResult {
            downloads++
            return answer
        }
    }

    /** A new one each time, as after a restart of the app. */
    private fun loader() = DexcomG7CertsLoader(host, downloader, AAPSLoggerTest())

    @Test
    fun `the certificates are downloaded once and then never again`() = runTest {
        assertThat(loader().isLoaded()).isFalse()
        assertThat(loader().load()).isTrue()
        assertThat(store.load()).isEqualTo(NEW)

        assertThat(loader().load()).isTrue()
        assertThat(downloads).isEqualTo(1)
    }

    @Test
    fun `a release that expects another file downloads it`() = runTest {
        store.save(OLD, fileSha256 = "0".repeat(64))
        val loader = loader()
        assertThat(loader.load()).isTrue()
        assertThat(loader.stored.value).isEqualTo(1)
        assertThat(store.load()).isEqualTo(NEW)
        assertThat(store.fileSha256()).isEqualTo(DexcomG7CertsLoader.SOURCE.sha256)
    }

    /** The QR code of an older build gave them, and nobody knows from which file. */
    @Test
    fun `certificates without a hash are used until the file is here`() = runTest {
        store.save(OLD)
        answer = VerifiedFileResult.Failed(emptyList())
        assertThat(loader().load()).isFalse()
        assertThat(loader().isLoaded()).isTrue()

        answer = VerifiedFileResult.Ready(file(NEW))
        assertThat(loader().load()).isTrue()
        assertThat(store.load()).isEqualTo(NEW)
    }

    @Test
    fun `without internet the certificates of the file before stay in use`() = runTest {
        store.save(OLD, fileSha256 = "0".repeat(64))
        answer = VerifiedFileResult.Failed(emptyList())
        assertThat(loader().load()).isFalse()
        assertThat(loader().isLoaded()).isTrue()
        assertThat(store.load()).isEqualTo(OLD)
    }

    @Test
    fun `the made-up certificates of the emulated sensors stay`() = runTest {
        whenever(host.emulatorControl).thenReturn(mock<CgmEmulatorControl>())
        store.save(OLD)
        assertThat(loader().load()).isTrue()
        assertThat(store.load()).isEqualTo(OLD)
        assertThat(downloads).isEqualTo(0)
    }

    private companion object {

        /** The right shape and no meaning. Never put real parts in a test. */
        fun part(fill: Int): ByteArray = ByteArray(203) { i -> (listOf(0x30, 0x81, 200).getOrNull(i) ?: fill).toByte() }

        fun certs(fill: Int): G7PairingCerts = requireNotNull(G7PairingCerts.of(part(fill), part(fill), part(fill)))

        val OLD = certs(fill = 1)
        val NEW = certs(fill = 2)

        fun file(certs: G7PairingCerts): ByteArray =
            ("""{"format":2,"curve":"P-256","identities":[{"label":"prod","certificateAHex":"${certs.partA.toHexString()}",""" +
                """"certificateBHex":"${certs.partB.toHexString()}","privateKeyPkcs8Hex":"${certs.partC.toHexString()}"}]}""").encodeToByteArray()
    }

    private class MemoryPrefs : G7SensorPrefs {

        private val values = mutableMapOf<String, Any>()

        override fun getString(key: String): String? = values[key] as? String
        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = values[key] as? Boolean ?: defaultValue
        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(block: G7SensorPrefs.Editor.() -> Unit) {
            object : G7SensorPrefs.Editor {
                override fun putString(key: String, value: String?) {
                    if (value == null) values.remove(key) else values[key] = value
                }

                override fun putLong(key: String, value: Long) {
                    values[key] = value
                }

                override fun putInt(key: String, value: Int) {
                    values[key] = value
                }

                override fun putBoolean(key: String, value: Boolean) {
                    values[key] = value
                }

                override fun remove(key: String) {
                    values.remove(key)
                }

                override fun clear() = values.clear()
            }.block()
        }
    }
}
