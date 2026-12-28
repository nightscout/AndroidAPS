package app.aaps.core.interfaces.remotekeys

import kotlin.test.Test
import kotlin.test.assertFailsWith

class RemoteKeySourceTest {

    private val hash = "ab".repeat(32)

    private fun source(
        id: String = "sensor_name",
        urls: List<String> = listOf("https://a.example/x"),
        sha256: String = hash,
        maxDownloadBytes: Int = 1024,
    ) = RemoteKeySource(id, urls, sha256, RemoteKeySource.Compression.XZ, maxDownloadBytes = maxDownloadBytes)

    @Test
    fun acceptsAValidSource() {
        source()
        source(id = "dexcom_g7", urls = listOf("https://a.example/x", "https://b.example/x"))
    }

    @Test
    fun refusesAnIdThatCannotBeASettingsKey() {
        assertFailsWith<IllegalArgumentException> { source(id = "") }
        assertFailsWith<IllegalArgumentException> { source(id = "Sensor_name") }
        assertFailsWith<IllegalArgumentException> { source(id = "sensor-name") }
        assertFailsWith<IllegalArgumentException> { source(id = "a".repeat(41)) }
    }

    @Test
    fun refusesNoAddressOrAnAddressWithoutHttps() {
        assertFailsWith<IllegalArgumentException> { source(urls = emptyList()) }
        assertFailsWith<IllegalArgumentException> { source(urls = listOf("https://a.example/x", "http://b.example/x")) }
    }

    @Test
    fun refusesAHashThatIsNotSha256InLowerCaseHex() {
        assertFailsWith<IllegalArgumentException> { source(sha256 = "ab".repeat(31)) }
        assertFailsWith<IllegalArgumentException> { source(sha256 = "AB".repeat(32)) }
        assertFailsWith<IllegalArgumentException> { source(sha256 = "zz".repeat(32)) }
    }

    @Test
    fun refusesALimitOfZero() {
        assertFailsWith<IllegalArgumentException> { source(maxDownloadBytes = 0) }
    }
}
