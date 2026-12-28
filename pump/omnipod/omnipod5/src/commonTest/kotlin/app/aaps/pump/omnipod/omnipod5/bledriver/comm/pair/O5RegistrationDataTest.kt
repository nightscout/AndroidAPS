package app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair

import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [O5RegistrationData]: the data holder and the registry for the whole process. The registry is shared by all tests of
 * the module, so each test starts and ends with an empty registry.
 */
class O5RegistrationDataTest {

    private val privateKey = byteArrayOf(0x01, 0x02, 0x7F, 0x80.toByte(), 0xFF.toByte())
    private val publicKey = byteArrayOf(0x04, 0x10, 0x20)
    private val ica = Base64.encode(byteArrayOf(9, 8, 7))
    private val tls = Base64.encode(byteArrayOf(6, 5, 4))

    private fun b64(bytes: ByteArray): String = Base64.encode(bytes)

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

    @BeforeTest
    fun setUp() = clearRegistry()

    @AfterTest
    fun tearDown() = clearRegistry()

    @Test
    fun `keys are decoded from hex and certificates from base64`() {
        val d = data()

        assertContentEquals(privateKey, d.privateKey)
        assertContentEquals(publicKey, d.publicKey)
        assertContentEquals(byteArrayOf(9, 8, 7), d.intermediateCA)
        assertContentEquals(byteArrayOf(6, 5, 4), d.tlsCertificate)
    }

    @Test
    fun `a certificate that is not base64 gives null and no exception`() {
        val d = data().copy(intermediateCABase64 = "not base64 !!", tlsCertificateBase64 = "%%%")

        assertNull(d.intermediateCA)
        assertNull(d.tlsCertificate)
    }

    @Test
    fun `a certificate without the padding at its end is read as the Java decoder read it`() {
        val d = data().copy(intermediateCABase64 = "CQg", tlsCertificateBase64 = "CQg=")

        assertContentEquals(byteArrayOf(9, 8), d.intermediateCA)
        assertContentEquals(byteArrayOf(9, 8), d.tlsCertificate)
    }

    @Test
    fun `a hex key with an odd length is refused`() {
        val d = data().copy(privateKeyHex = "abc")

        assertFailsWith<IllegalArgumentException> { d.privateKey }
    }

    @Test
    fun `controllerIdData is four bytes big endian and uses only the low 32 bits`() {
        assertContentEquals(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte()), data(0xAABBCCDDL).controllerIdData)
        assertContentEquals(byteArrayOf(0, 0, 0, 1), data(0x1_00000001L).controllerIdData)
    }

    @Test
    fun `toJsonMap and fromJsonMap give back the same data`() {
        val d = data()

        val map = d.toJsonMap()

        assertEquals(mapOf(
                "controllerId" to d.controllerId.toString(),
                "privateKey" to "01027f80ff",
                "publicKey" to "041020",
                "intermediateCA" to ica,
                "tlsCertificate" to tls
            ), map)
        assertEquals(d, O5RegistrationData.fromJsonMap(map))
    }

    @Test
    fun `fromJsonMap returns null when a field is missing or the controller id is not a number`() {
        val full = data().toJsonMap()

        for (key in full.keys) {
            assertNull(O5RegistrationData.fromJsonMap(full - key))
            assertNull(O5RegistrationData.fromJsonMap(full + (key to null)))
        }
        assertNull(O5RegistrationData.fromJsonMap(full + ("controllerId" to "0x12")))
    }

    @Test
    fun `install get source contains and remove work on the registry`() {
        val d = data(42L)
        assertTrue(O5RegistrationData.isEmpty)

        O5RegistrationData.install(d, O5RegistrationData.O5RegistrationSource.DOWNLOADED)

        assertFalse(O5RegistrationData.isEmpty)
        assertEquals(d, O5RegistrationData.get(42L))
        assertTrue(O5RegistrationData.contains(42L))
        assertFalse(O5RegistrationData.contains(43L))
        assertEquals(O5RegistrationData.O5RegistrationSource.DOWNLOADED, O5RegistrationData.source(42L))
        assertEquals(listOf(d), O5RegistrationData.allValues.toList())

        O5RegistrationData.markSource(42L, O5RegistrationData.O5RegistrationSource.BUILT_IN)
        assertEquals(O5RegistrationData.O5RegistrationSource.BUILT_IN, O5RegistrationData.source(42L))

        O5RegistrationData.remove(42L)

        assertNull(O5RegistrationData.get(42L))
        assertNull(O5RegistrationData.source(42L))
        assertTrue(O5RegistrationData.isEmpty)
    }

    @Test
    fun `install with the same controller id replaces the entry and its source`() {
        O5RegistrationData.install(data(7L), O5RegistrationData.O5RegistrationSource.BUILT_IN)
        val newer = data(7L).copy(publicKeyHex = "0a0b")

        O5RegistrationData.install(newer, O5RegistrationData.O5RegistrationSource.IMPORTED)

        assertEquals(listOf(newer), O5RegistrationData.allValues.toList())
        assertEquals(O5RegistrationData.O5RegistrationSource.IMPORTED, O5RegistrationData.source(7L))
    }

    @Test
    fun `getRandom and pickControllerId give null and 0 when the registry is empty`() {
        assertNull(O5RegistrationData.getRandom())
        assertEquals(0L, O5RegistrationData.pickControllerId)
    }

    @Test
    fun `getRandom and pickControllerId pick one of the installed entries`() {
        O5RegistrationData.install(data(1L), O5RegistrationData.O5RegistrationSource.IMPORTED)
        O5RegistrationData.install(data(2L), O5RegistrationData.O5RegistrationSource.IMPORTED)

        repeat(20) {
            assertTrue(O5RegistrationData.getRandom()!!.controllerId in listOf(1L, 2L))
            assertTrue(O5RegistrationData.pickControllerId in listOf(1L, 2L))
        }
    }

    @Test
    fun `installPacked converts the base64 keys to hex and installs as IMPORTED`() {
        val packed = "  305419896|${b64(privateKey)}|${b64(publicKey)}|$ica|$tls \n"

        assertTrue(O5RegistrationData.installPacked(packed))

        val installed = O5RegistrationData.get(305419896L)!!
        assertEquals("01027f80ff", installed.privateKeyHex)
        assertEquals("041020", installed.publicKeyHex)
        assertEquals(ica, installed.intermediateCABase64)
        assertEquals(tls, installed.tlsCertificateBase64)
        assertEquals(O5RegistrationData.O5RegistrationSource.IMPORTED, O5RegistrationData.source(305419896L))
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
            assertFalse(O5RegistrationData.installPacked(packed))
        }
        assertTrue(O5RegistrationData.isEmpty)
    }

    @Test
    fun `toPacked is the inverse of installPacked`() {
        val d = data(99L)

        val packed = O5RegistrationData.toPacked(d)

        assertEquals("99|${b64(privateKey)}|${b64(publicKey)}|$ica|$tls", packed)
        assertTrue(O5RegistrationData.installPacked(packed))
        assertEquals(d, O5RegistrationData.get(99L))
    }

    @Test
    fun `the ServiceLoader lookup runs again after a reset and finds no installer in tests`() {
        O5RegistrationData.resetOptionalDataLoadedForTesting()

        assertTrue(O5RegistrationData.isEmpty)
        assertTrue(O5RegistrationData.allValues.isEmpty())
    }
}
