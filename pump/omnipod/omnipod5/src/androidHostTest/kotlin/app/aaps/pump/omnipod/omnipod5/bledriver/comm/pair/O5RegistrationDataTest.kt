package app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.Base64

/**
 * [O5RegistrationData]: the data holder and the registry for the whole process. The registry is shared by all tests of
 * the module, so each test starts and ends with an empty registry.
 */
class O5RegistrationDataTest {

    private val privateKey = byteArrayOf(0x01, 0x02, 0x7F, 0x80.toByte(), 0xFF.toByte())
    private val publicKey = byteArrayOf(0x04, 0x10, 0x20)
    private val ica = Base64.getEncoder().encodeToString(byteArrayOf(9, 8, 7))
    private val tls = Base64.getEncoder().encodeToString(byteArrayOf(6, 5, 4))

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun data(controllerId: Long = 0x01020304L) = O5RegistrationData(
        controllerId = controllerId,
        privateKeyHex = "01027f80ff",
        publicKeyHex = "041020",
        intermediateCABase64 = ica,
        tlsCertificateBase64 = tls
    )

    private fun clearRegistry() {
        O5RegistrationData.allValues.forEach { O5RegistrationData.remove(it.controllerId) }
    }

    @BeforeEach
    fun setUp() = clearRegistry()

    @AfterEach
    fun tearDown() = clearRegistry()

    @Test
    fun `keys are decoded from hex and certificates from base64`() {
        val d = data()

        assertThat(d.privateKey).isEqualTo(privateKey)
        assertThat(d.publicKey).isEqualTo(publicKey)
        assertThat(d.intermediateCA).isEqualTo(byteArrayOf(9, 8, 7))
        assertThat(d.tlsCertificate).isEqualTo(byteArrayOf(6, 5, 4))
    }

    @Test
    fun `a certificate that is not base64 gives null, not an exception`() {
        val d = data().copy(intermediateCABase64 = "not base64 !!", tlsCertificateBase64 = "%%%")

        assertThat(d.intermediateCA).isNull()
        assertThat(d.tlsCertificate).isNull()
    }

    @Test
    fun `a certificate without the padding at its end is read, as Java's decoder read it`() {
        val d = data().copy(intermediateCABase64 = "CQg", tlsCertificateBase64 = "CQg=")

        assertThat(d.intermediateCA).isEqualTo(byteArrayOf(9, 8))
        assertThat(d.tlsCertificate).isEqualTo(byteArrayOf(9, 8))
    }

    @Test
    fun `a hex key with an odd length is refused`() {
        val d = data().copy(privateKeyHex = "abc")

        assertThrows(IllegalArgumentException::class.java) { d.privateKey }
    }

    @Test
    fun `controllerIdData is four bytes, big endian, and uses only the low 32 bits`() {
        assertThat(data(0xAABBCCDDL).controllerIdData)
            .isEqualTo(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte()))
        assertThat(data(0x1_00000001L).controllerIdData).isEqualTo(byteArrayOf(0, 0, 0, 1))
    }

    @Test
    fun `toJsonMap and fromJsonMap give back the same data`() {
        val d = data()

        val map = d.toJsonMap()

        assertThat(map).containsExactly(
            "controllerId", d.controllerId.toString(),
            "privateKey", "01027f80ff",
            "publicKey", "041020",
            "intermediateCA", ica,
            "tlsCertificate", tls
        )
        assertThat(O5RegistrationData.fromJsonMap(map)).isEqualTo(d)
    }

    @Test
    fun `fromJsonMap returns null when a field is missing or the controller id is not a number`() {
        val full = data().toJsonMap()

        for (key in full.keys) {
            assertThat(O5RegistrationData.fromJsonMap(full - key)).isNull()
            assertThat(O5RegistrationData.fromJsonMap(full + (key to null))).isNull()
        }
        assertThat(O5RegistrationData.fromJsonMap(full + ("controllerId" to "0x12"))).isNull()
    }

    @Test
    fun `install, get, source, contains and remove work on the registry`() {
        val d = data(42L)
        assertThat(O5RegistrationData.isEmpty).isTrue()

        O5RegistrationData.install(d, O5RegistrationData.O5RegistrationSource.DOWNLOADED)

        assertThat(O5RegistrationData.isEmpty).isFalse()
        assertThat(O5RegistrationData.get(42L)).isEqualTo(d)
        assertThat(O5RegistrationData.contains(42L)).isTrue()
        assertThat(O5RegistrationData.contains(43L)).isFalse()
        assertThat(O5RegistrationData.source(42L)).isEqualTo(O5RegistrationData.O5RegistrationSource.DOWNLOADED)
        assertThat(O5RegistrationData.allValues).containsExactly(d)

        O5RegistrationData.markSource(42L, O5RegistrationData.O5RegistrationSource.BUILT_IN)
        assertThat(O5RegistrationData.source(42L)).isEqualTo(O5RegistrationData.O5RegistrationSource.BUILT_IN)

        O5RegistrationData.remove(42L)

        assertThat(O5RegistrationData.get(42L)).isNull()
        assertThat(O5RegistrationData.source(42L)).isNull()
        assertThat(O5RegistrationData.isEmpty).isTrue()
    }

    @Test
    fun `install with the same controller id replaces the entry and its source`() {
        O5RegistrationData.install(data(7L), O5RegistrationData.O5RegistrationSource.BUILT_IN)
        val newer = data(7L).copy(publicKeyHex = "0a0b")

        O5RegistrationData.install(newer, O5RegistrationData.O5RegistrationSource.IMPORTED)

        assertThat(O5RegistrationData.allValues).containsExactly(newer)
        assertThat(O5RegistrationData.source(7L)).isEqualTo(O5RegistrationData.O5RegistrationSource.IMPORTED)
    }

    @Test
    fun `getRandom and pickControllerId give null and 0 when the registry is empty`() {
        assertThat(O5RegistrationData.getRandom()).isNull()
        assertThat(O5RegistrationData.pickControllerId).isEqualTo(0L)
    }

    @Test
    fun `getRandom and pickControllerId pick one of the installed entries`() {
        O5RegistrationData.install(data(1L), O5RegistrationData.O5RegistrationSource.IMPORTED)
        O5RegistrationData.install(data(2L), O5RegistrationData.O5RegistrationSource.IMPORTED)

        repeat(20) {
            assertThat(O5RegistrationData.getRandom()!!.controllerId).isAnyOf(1L, 2L)
            assertThat(O5RegistrationData.pickControllerId).isAnyOf(1L, 2L)
        }
    }

    @Test
    fun `installPacked converts the base64 keys to hex and installs as IMPORTED`() {
        val packed = "  305419896|${b64(privateKey)}|${b64(publicKey)}|$ica|$tls \n"

        assertThat(O5RegistrationData.installPacked(packed)).isTrue()

        val installed = O5RegistrationData.get(305419896L)!!
        assertThat(installed.privateKeyHex).isEqualTo("01027f80ff")
        assertThat(installed.publicKeyHex).isEqualTo("041020")
        assertThat(installed.intermediateCABase64).isEqualTo(ica)
        assertThat(installed.tlsCertificateBase64).isEqualTo(tls)
        assertThat(O5RegistrationData.source(305419896L)).isEqualTo(O5RegistrationData.O5RegistrationSource.IMPORTED)
    }

    @Test
    fun `installPacked refuses bad input and installs nothing`() {
        val priv = b64(privateKey)
        val pub = b64(publicKey)
        val bad = listOf(
            "",
            "1|$priv|$pub|$ica",                 // 4 fields
            "1|$priv|$pub|$ica|$tls|extra",     // 6 fields
            "abc|$priv|$pub|$ica|$tls",         // controller id is not a number
            "1|not base64!!|$pub|$ica|$tls",    // private key is not base64
            "1|$priv|***|$ica|$tls"             // public key is not base64
        )

        for (packed in bad) {
            assertThat(O5RegistrationData.installPacked(packed)).isFalse()
        }
        assertThat(O5RegistrationData.isEmpty).isTrue()
    }

    @Test
    fun `toPacked is the inverse of installPacked`() {
        val d = data(99L)

        val packed = O5RegistrationData.toPacked(d)

        assertThat(packed).isEqualTo("99|${b64(privateKey)}|${b64(publicKey)}|$ica|$tls")
        assertThat(O5RegistrationData.installPacked(packed)).isTrue()
        assertThat(O5RegistrationData.get(99L)).isEqualTo(d)
    }

    @Test
    fun `the ServiceLoader lookup runs again after a reset and finds no installer in tests`() {
        O5RegistrationData.resetOptionalDataLoadedForTesting()

        assertThat(O5RegistrationData.isEmpty).isTrue()
        assertThat(O5RegistrationData.allValues).isEmpty()
    }
}
