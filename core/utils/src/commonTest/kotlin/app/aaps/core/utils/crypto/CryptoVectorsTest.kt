package app.aaps.core.utils.crypto

import app.aaps.core.utils.hexStringToByteArray
import app.aaps.core.utils.toHex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The published test vectors of each algorithm. They run on every target (the JVM, Android and iOS), so they show that
 * the platform crypto under each one gives the standard result.
 */
class CryptoVectorsTest {

    private fun hex(text: String): ByteArray = text.replace(" ", "").hexStringToByteArray()

    @Test
    fun aesBlockFips197() {
        // FIPS-197, appendix C.1 (AES-128).
        val key = hex("000102030405060708090a0b0c0d0e0f")
        assertEquals("69c4e0d86a7b0430d8cdb78070b4c55a", AesBlock(key).encrypt(hex("00112233445566778899aabbccddeeff")).toHex())
    }

    @Test
    fun aesCcmRfc3610PacketVector1() {
        val key = hex("C0C1C2C3C4C5C6C7C8C9CACBCCCDCECF")
        val nonce = hex("00000003020100A0A1A2A3A4A5")
        val header = hex("0001020304050607")
        val payload = hex("08090A0B0C0D0E0F101112131415161718191A1B1C1D1E")
        val expected = hex("588C979A61C663D2F066D0C2C0F989806D5F6B61DAC384 17E8D12CFDF926E0")

        assertContentEquals(expected, AesCcm.seal(key, nonce, header, payload, tagSize = 8))
        assertContentEquals(payload, AesCcm.open(key, nonce, header, expected, tagSize = 8))
    }

    @Test
    fun aesCcmRefusesAChangedMessage() {
        val key = hex("C0C1C2C3C4C5C6C7C8C9CACBCCCDCECF")
        val nonce = hex("00000003020100A0A1A2A3A4A5")
        val header = hex("0001020304050607")
        val sealed = AesCcm.seal(key, nonce, header, hex("08090A0B0C0D0E0F"), tagSize = 8)

        val changed = sealed.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertNull(AesCcm.open(key, nonce, header, changed, tagSize = 8))
        assertNull(AesCcm.open(key, nonce, hex("0001020304050608"), sealed, tagSize = 8))
        assertNull(AesCcm.open(key, nonce, header, sealed.copyOf(4), tagSize = 8))
    }

    @Test
    fun aesCmacRfc4493() {
        val key = hex("2b7e151628aed2a6abf7158809cf4f3c")
        val message = hex(
            "6bc1bee22e409f96e93d7e117393172a ae2d8a571e03ac9c9eb76fac45af8e51 " +
                "30c81c46a35ce411e5fbc1191a0a52ef f69f2445df4f9b17ad2b417be66c3710"
        )
        assertEquals("bb1d6929e95937287fa37d129b756746", AesCmac.mac(key, ByteArray(0)).toHex())
        assertEquals("070a16b46b4d4144f79bdd9dd04a287c", AesCmac.mac(key, message.copyOf(16)).toHex())
        assertEquals("dfa66747de9ae63030ca32611497c827", AesCmac.mac(key, message.copyOf(40)).toHex())
        assertEquals("51f0bebf7e3b9d92fc49741779363cfe", AesCmac.mac(key, message).toHex())
    }

    @Test
    fun x25519Rfc7748() {
        // RFC 7748, section 6.1.
        val alicePrivate = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val alicePublic = "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a"
        val bobPrivate = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val bobPublic = "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f"
        val shared = "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742"

        assertEquals(alicePublic, X25519.publicFromPrivate(alicePrivate).toHex())
        assertEquals(bobPublic, X25519.publicFromPrivate(bobPrivate).toHex())
        assertEquals(shared, X25519.computeSharedSecret(alicePrivate, hex(bobPublic)).toHex())
        assertEquals(shared, X25519.computeSharedSecret(bobPrivate, hex(alicePublic)).toHex())
    }

    @Test
    fun x25519NewKeysAgree() {
        val a = X25519.generatePrivateKey()
        val b = X25519.generatePrivateKey()
        assertEquals(X25519.KEY_SIZE, a.size)
        assertContentEquals(
            X25519.computeSharedSecret(a, X25519.publicFromPrivate(b)),
            X25519.computeSharedSecret(b, X25519.publicFromPrivate(a))
        )
    }

    @Test
    fun sha256Fips180() {
        // FIPS 180-2, appendix B.1 and B.2.
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.digest("abc".encodeToByteArray()).toHex())
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            Sha256.digest("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()).toHex()
        )
    }

    /** Two P-256 key pairs get the same secret, each from its own private key and the public key of the other. */
    @Test
    fun ecdhP256BothSidesGetTheSameSecret() {
        val a = EcdhP256.generate()
        val b = EcdhP256.generate()
        assertEquals(EcdhP256.PUBLIC_KEY_SIZE, a.publicKey.size)
        assertEquals(32, a.sharedSecret(b.publicKey).size)
        assertContentEquals(a.sharedSecret(b.publicKey), b.sharedSecret(a.publicKey))
    }

    @Test
    fun randomBytesHaveTheSizeAskedFor() {
        assertEquals(16, CryptoRandom.nextBytes(16).size)
        assertEquals(0, CryptoRandom.nextBytes(0).size)
    }

    // RFC 6979, appendix A.2.5: the key of P-256 and its signatures with SHA-256. The RFC gives the signatures of its
    // fixed k, so they check the verification. A signature made here is random and is checked by verifying it.
    private val rfc6979Private = hex("C9AFA9D845BA75166B5C215767B1D6934E50C3DB36E89B127B8A622B120F6721")
    private val rfc6979Public = hex(
        "60FED4BA255A9D31C961EB74C6356D68C049B8923B61FA6CE669622E60F29FB6" +
            "7903FE1008B8BC99A41AE9E95628BC64F2F1B20C2D7E9F5177A3C294D4462299"
    )
    private val rfc6979SampleSignature = hex(
        "EFD48B2AACB6A8FD1140DD9CD45E81D69D2C877B56AAF991C34D0EA84EAF3716" +
            "F7CB1C942D657C41D436C7A1B6E29F65F3E900DBB9AFF4064DC4AB2F843ACDA8"
    )

    @Test
    fun ecdsaP256Rfc6979SignatureVerifies() {
        val sample = "sample".encodeToByteArray()
        assertTrue(EcdsaP256.verify(rfc6979Public, sample, rfc6979SampleSignature, EcdsaP256.SignatureForm.RAW))
        assertFalse(EcdsaP256.verify(rfc6979Public, "test".encodeToByteArray(), rfc6979SampleSignature, EcdsaP256.SignatureForm.RAW))
        val changed = rfc6979SampleSignature.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertFalse(EcdsaP256.verify(rfc6979Public, sample, changed, EcdsaP256.SignatureForm.RAW))
    }

    @Test
    fun ecdsaP256SignsWithTheRfc6979Key() {
        val data = "AAPS".encodeToByteArray()
        val signature = EcdsaP256.sign(rfc6979Private, data)
        assertEquals(EcdsaP256.RAW_SIGNATURE_SIZE, signature.size)
        assertTrue(EcdsaP256.verify(rfc6979Public, data, signature, EcdsaP256.SignatureForm.RAW))
        assertTrue(EcdsaP256.isKeyPair(rfc6979Private, rfc6979Public))
    }

    @Test
    fun ecdsaP256RefusesWhatIsNotAKeyOrASignature() {
        val data = "sample".encodeToByteArray()
        val other = EcdsaP256.generate()
        assertFalse(EcdsaP256.isKeyPair(rfc6979Private, other.publicKey))
        assertTrue(EcdsaP256.isKeyPair(other.privateKey, other.publicKey))
        // Not a point of the curve, a short key, a short signature, and r and s read as DER.
        assertFalse(EcdsaP256.verify(ByteArray(64) { 5 }, data, rfc6979SampleSignature, EcdsaP256.SignatureForm.RAW))
        assertFalse(EcdsaP256.verify(rfc6979Public.copyOf(63), data, rfc6979SampleSignature, EcdsaP256.SignatureForm.RAW))
        assertFalse(EcdsaP256.verify(rfc6979Public, data, rfc6979SampleSignature.copyOf(63), EcdsaP256.SignatureForm.RAW))
        assertFalse(EcdsaP256.verify(rfc6979Public, data, rfc6979SampleSignature, EcdsaP256.SignatureForm.DER))
    }

    /** The RFC 6979 sample signature in DER: r and s both start with a byte of 0x80 or more, so each has a 0 byte first. */
    private val rfc6979SampleSignatureDer = hex(
        "3046" +
            "022100EFD48B2AACB6A8FD1140DD9CD45E81D69D2C877B56AAF991C34D0EA84EAF3716" +
            "022100F7CB1C942D657C41D436C7A1B6E29F65F3E900DBB9AFF4064DC4AB2F843ACDA8"
    )

    @Test
    fun ecdsaP256ReadsADerSignature() {
        assertContentEquals(rfc6979SampleSignature, EcdsaP256.derToRaw(rfc6979SampleSignatureDer))
        assertTrue(EcdsaP256.verify(rfc6979Public, "sample".encodeToByteArray(), rfc6979SampleSignatureDer, EcdsaP256.SignatureForm.DER))
        // Short numbers are put at the end of their 32 bytes.
        val small = EcdsaP256.derToRaw(hex("3006 020101 020102"))
        assertContentEquals(ByteArray(31) + byteArrayOf(1) + ByteArray(31) + byteArrayOf(2), small)
    }

    /**
     * The Apple provider stopped the iOS test process for DER that it could not read (the raw r and s, 2026-12-19). Now
     * no DER goes to the provider, and each of these is only false, on every platform.
     */
    @Test
    fun ecdsaP256RefusesWhatIsNotStrictDer() {
        val data = "sample".encodeToByteArray()
        val notDer = listOf(
            "empty" to ByteArray(0),
            "raw r and s" to rfc6979SampleSignature,
            "one byte short" to rfc6979SampleSignatureDer.copyOf(rfc6979SampleSignatureDer.size - 1),
            "one byte after the sequence" to rfc6979SampleSignatureDer + byteArrayOf(0),
            "one byte after s, inside the sequence" to hex("3047") + rfc6979SampleSignatureDer.copyOfRange(2, rfc6979SampleSignatureDer.size) + byteArrayOf(0),
            "not a sequence" to hex("31") + rfc6979SampleSignatureDer.copyOfRange(1, rfc6979SampleSignatureDer.size),
            "a long length" to hex("308146") + rfc6979SampleSignatureDer.copyOfRange(2, rfc6979SampleSignatureDer.size),
            "a negative r" to hex("3006 020181 020102"),
            "a 0 byte that is not necessary" to hex("3007 02020001 020102"),
            "r is 0" to hex("3006 020100 020102"),
            "r has 33 bytes" to hex("3026 022101") + ByteArray(32) { 1 } + hex("020102"),
            "s is missing" to hex("3003 020101")
        )
        for ((case, signature) in notDer) {
            assertNull(EcdsaP256.derToRaw(signature), case)
            assertFalse(EcdsaP256.verify(rfc6979Public, data, signature, EcdsaP256.SignatureForm.DER), case)
        }
    }
}
