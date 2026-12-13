package app.aaps.plugins.dexcomoneplus.pairing

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.jupiter.api.Test

/**
 * The codes here are written the way xDrip+ writes them (`QRcodeUtils` and `DisplayQRCode`), with made
 * up parts. The code in the xDrip+ guide was read with this layout on 2026-12-13: format `xdp2:`, three
 * settings `b__keks_p3`, `b__keks_p2` and `b__keks_p1` with 138, 465 and 494 bytes.
 */
class OnePlusPairingCertsQrTest {

    private val parts = mapOf(
        "keks_p1" to MadeUpPairingCerts.partA,
        "keks_p2" to MadeUpPairingCerts.partB,
        "keks_p3" to MadeUpPairingCerts.partC,
    )

    private fun base64(bytes: ByteArray): String = Base64.getEncoder().withoutPadding().encodeToString(bytes)

    private fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    private fun binary(settings: Map<String, ByteArray>, count: Int = settings.size): ByteArray =
        ByteArrayOutputStream().also { out ->
            val data = DataOutputStream(out)
            data.writeShort(count)
            settings.forEach { (name, value) ->
                val nameBytes = name.encodeToByteArray()
                data.writeShort(nameBytes.size)
                data.write(nameBytes)
                data.writeShort(value.size)
                data.write(value)
            }
        }.toByteArray()

    private fun binaryCode(settings: Map<String, ByteArray> = parts.mapKeys { "b__" + it.key }, count: Int = settings.size): String =
        "xdp2:" + base64(gzip(binary(settings, count)))

    private fun jsonCode(json: String): String =
        "xdpref:" + base64(ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(json.encodeToByteArray()) } }.toByteArray())

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02X".format(it) }

    @Test
    fun `the binary format is read`() {
        assertThat(OnePlusPairingCertsQr.parse(binaryCode())).isEqualTo(MadeUpPairingCerts.certs)
    }

    @Test
    fun `the text format is read`() {
        val json = parts.entries.joinToString(prefix = "{", postfix = "}") { (name, value) -> "\"$name\":\"${hex(value)}\"" }
        assertThat(OnePlusPairingCertsQr.parse(jsonCode(json))).isEqualTo(MadeUpPairingCerts.certs)
    }

    @Test
    fun `other settings in the code are ignored`() {
        val settings = parts.mapKeys { "b__" + it.key } + mapOf("units" to "mmol".encodeToByteArray(), "b__other" to ByteArray(5))
        assertThat(OnePlusPairingCertsQr.parse(binaryCode(settings))).isEqualTo(MadeUpPairingCerts.certs)

        val json = parts.entries.joinToString(prefix = "{\"a\":1,\"b\":{\"c\":true},", postfix = "}") { (name, value) -> "\"$name\":\"${hex(value)}\"" }
        assertThat(OnePlusPairingCertsQr.parse(jsonCode(json))).isEqualTo(MadeUpPairingCerts.certs)
    }

    @Test
    fun `another code in front of the camera is no certificate code`() {
        listOf("", "1234", "https://example.org", "xdp2:", "xdp2:!!!", "xdpref:AAAA", "\u001d0100386270004888211234\u001d2408408").forEach {
            assertThat(OnePlusPairingCertsQr.parse(it)).isNull()
        }
        assertThat(OnePlusPairingCertsQr.parse(jsonCode("[1,2]"))).isNull()
        assertThat(OnePlusPairingCertsQr.parse(jsonCode("no json"))).isNull()
        assertThat(OnePlusPairingCertsQr.parse(jsonCode("{\"keks_p1\":\"xyz\"}"))).isNull()
    }

    @Test
    fun `a code without one of the parts is refused`() {
        parts.keys.forEach { missing ->
            assertThat(OnePlusPairingCertsQr.parse(binaryCode((parts - missing).mapKeys { "b__" + it.key }))).isNull()
        }
    }

    @Test
    fun `a code that ends too early or states a wrong count is refused`() {
        val packed = gzip(binary(parts.mapKeys { "b__" + it.key }))
        assertThat(OnePlusPairingCertsQr.parse("xdp2:" + base64(packed.copyOf(packed.size / 2)))).isNull()
        assertThat(OnePlusPairingCertsQr.parse(binaryCode(count = 4))).isNull()
        assertThat(OnePlusPairingCertsQr.parse(binaryCode(count = 0))).isNull()
    }

    /** A few bytes of packed data can unpack to gigabytes. */
    @Test
    fun `data that unpacks to far too much is refused`() {
        val packed = gzip(ByteArray(10_000_000))
        assertThat(OnePlusPairingCertsQr.parse("xdp2:" + base64(packed))).isNull()
    }
}
