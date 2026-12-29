package app.aaps.core.interfaces.download

import kotlin.test.Test
import kotlin.test.assertFailsWith

class VerifiedFileSourceTest {

    private val hash = "ab".repeat(32)

    private fun source(
        id: String = "my_file",
        urls: List<String> = listOf("https://a.example/x"),
        sha256: String = hash,
        maxDownloadBytes: Int = 1024,
    ) = VerifiedFileSource(id, urls, sha256, VerifiedFileSource.Compression.XZ, maxDownloadBytes = maxDownloadBytes)

    @Test
    fun acceptsAValidSource() {
        source()
        source(id = "file_2", urls = listOf("https://a.example/x", "https://b.example/x"))
    }

    @Test
    fun refusesAnIdWithOtherCharacters() {
        assertFailsWith<IllegalArgumentException> { source(id = "") }
        assertFailsWith<IllegalArgumentException> { source(id = "My_file") }
        assertFailsWith<IllegalArgumentException> { source(id = "my-file") }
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
