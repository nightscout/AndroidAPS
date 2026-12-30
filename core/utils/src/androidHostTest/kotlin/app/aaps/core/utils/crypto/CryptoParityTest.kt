package app.aaps.core.utils.crypto

import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test
import org.spongycastle.crypto.engines.AESEngine
import org.spongycastle.crypto.macs.CMac
import org.spongycastle.crypto.modes.CCMBlockCipher
import org.spongycastle.crypto.params.AEADParameters
import org.spongycastle.crypto.params.KeyParameter
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement
import kotlin.random.Random
import com.google.crypto.tink.subtle.X25519 as TinkX25519

/**
 * The shared crypto against the libraries the drivers used before: spongycastle for CCM and CMAC (Omnipod, Eversense)
 * and Tink for X25519. Random keys and sizes, with a fixed seed, so a failure can be repeated.
 */
class CryptoParityTest {

    @Test
    fun aesCcmMatchesSpongycastle() {
        val random = Random(11)
        repeat(2000) { round ->
            val key = random.nextBytes(16)
            val nonce = random.nextBytes(random.nextInt(7, 14))
            val tagSize = listOf(4, 6, 8, 10, 12, 14, 16)[random.nextInt(7)]
            val associated = random.nextBytes(random.nextInt(0, 40))
            val plain = random.nextBytes(random.nextInt(0, 100))

            val expected = spongycastleCcm(true, key, nonce, associated, plain, tagSize)
            val sealed = AesCcm.seal(key, nonce, associated, plain, tagSize)
            assertWithMessage("round $round").that(sealed).isEqualTo(expected)
            assertWithMessage("round $round").that(AesCcm.open(key, nonce, associated, sealed, tagSize)).isEqualTo(plain)
        }
    }

    @Test
    fun aesCmacMatchesSpongycastle() {
        val random = Random(12)
        repeat(2000) { round ->
            val key = random.nextBytes(16)
            val data = random.nextBytes(random.nextInt(0, 100))
            val mac = CMac(AESEngine()).apply { init(KeyParameter(key)); update(data, 0, data.size) }
            val expected = ByteArray(16).also { mac.doFinal(it, 0) }
            assertWithMessage("round $round").that(AesCmac.mac(key, data)).isEqualTo(expected)
        }
    }

    @Test
    fun theLibraryX25519OfIosAndTheDesktopMatchesTink() {
        val random = Random(13)
        repeat(300) { round ->
            // Keys from Tink, from the library and plain random bytes: both must clamp the same way.
            val first = when (round % 3) {
                0    -> TinkX25519.generatePrivateKey()
                1    -> LibraryX25519.generatePrivateKey()
                else -> random.nextBytes(32)
            }
            val second = random.nextBytes(32)
            val secondPublic = TinkX25519.publicFromPrivate(second)

            assertWithMessage("round $round").that(LibraryX25519.publicFromPrivate(first)).isEqualTo(TinkX25519.publicFromPrivate(first))
            assertWithMessage("round $round").that(LibraryX25519.sharedSecret(first, secondPublic))
                .isEqualTo(TinkX25519.computeSharedSecret(first, secondPublic))
        }
    }

    /**
     * P-256 signatures against Java's own "SHA256withECDSA", in both directions: Java checks ours (raw r and s, as the
     * Omnipod 5 code sends them), and ours checks Java's in both forms. The keys come from Java, so this also checks
     * the key forms.
     */
    @Test
    fun ecdsaP256MatchesJava() {
        val random = Random(15)
        repeat(50) { round ->
            val java = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val privateKey = (java.private as ECPrivateKey).s.to32Bytes()
            val publicKey = (java.public as ECPublicKey).w.let { it.affineX.to32Bytes() + it.affineY.to32Bytes() }
            val data = random.nextBytes(random.nextInt(0, 200))

            val ours = EcdsaP256.sign(privateKey, data)
            val javaChecksOurs = Signature.getInstance("SHA256withECDSAinP1363Format").apply {
                initVerify(java.public)
                update(data)
            }.verify(ours)
            assertWithMessage("round $round, Java checks ours").that(javaChecksOurs).isTrue()

            val javaDer = Signature.getInstance("SHA256withECDSA").apply {
                initSign(java.private)
                update(data)
            }.sign()
            val javaRaw = Signature.getInstance("SHA256withECDSAinP1363Format").apply {
                initSign(java.private)
                update(data)
            }.sign()
            assertWithMessage("round $round, DER").that(EcdsaP256.verify(publicKey, data, javaDer, EcdsaP256.SignatureForm.DER)).isTrue()
            assertWithMessage("round $round, raw").that(EcdsaP256.verify(publicKey, data, javaRaw, EcdsaP256.SignatureForm.RAW)).isTrue()
            assertWithMessage("round $round, key pair").that(EcdsaP256.isKeyPair(privateKey, publicKey)).isTrue()
        }
    }

    /** The keys that [EcdsaP256.generate] makes are a pair for Java too: Java signs with the private key and checks with the public key. */
    @Test
    fun ecdsaP256GeneratedKeysWorkInJava() {
        repeat(20) { round ->
            val pair = EcdsaP256.generate()
            val params = (KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().public as ECPublicKey).params
            val javaPublic = KeyFactory.getInstance("EC").generatePublic(
                ECPublicKeySpec(ECPoint(BigInteger(1, pair.publicKey.copyOfRange(0, 32)), BigInteger(1, pair.publicKey.copyOfRange(32, 64))), params)
            )
            val javaPrivate = KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, pair.privateKey), params))
            val data = "round $round".toByteArray()
            val javaSignature = Signature.getInstance("SHA256withECDSA").apply {
                initSign(javaPrivate)
                update(data)
            }.sign()
            val verified = Signature.getInstance("SHA256withECDSA").apply {
                initVerify(javaPublic)
                update(data)
            }.verify(javaSignature)
            assertWithMessage("round $round").that(verified).isTrue()
        }
    }

    /**
     * P-256 against Java's own "ECDH", in both directions: the public key format (X and Y, no 0x04) and the secret must
     * be what the Omnipod 5 code got from `KeyAgreement`.
     */
    @Test
    fun ecdhP256MatchesJava() {
        repeat(50) { round ->
            val ours = EcdhP256.generate()
            val java = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val javaPublic = (java.public as ECPublicKey).w.let { it.affineX.to32Bytes() + it.affineY.to32Bytes() }
            val ourPublicInJava = KeyFactory.getInstance("EC").generatePublic(
                ECPublicKeySpec(
                    ECPoint(BigInteger(1, ours.publicKey.copyOfRange(0, 32)), BigInteger(1, ours.publicKey.copyOfRange(32, 64))),
                    (java.public as ECPublicKey).params
                )
            )
            val javaSecret = KeyAgreement.getInstance("ECDH").apply {
                init(java.private)
                doPhase(ourPublicInJava, true)
            }.generateSecret()

            assertWithMessage("round $round").that(ours.sharedSecret(javaPublic)).isEqualTo(javaSecret)
        }
    }

    @Test
    fun sha256MatchesJava() {
        val random = Random(14)
        repeat(500) { round ->
            val data = random.nextBytes(random.nextInt(0, 300))
            assertWithMessage("round $round").that(Sha256.digest(data)).isEqualTo(MessageDigest.getInstance("SHA-256").digest(data))
        }
    }

    private fun BigInteger.to32Bytes(): ByteArray {
        val bytes = toByteArray()
        return if (bytes.size >= 32) bytes.copyOfRange(bytes.size - 32, bytes.size) else ByteArray(32 - bytes.size) + bytes
    }

    private fun spongycastleCcm(encrypt: Boolean, key: ByteArray, nonce: ByteArray, associated: ByteArray, input: ByteArray, tagSize: Int): ByteArray {
        val cipher = CCMBlockCipher(AESEngine())
        cipher.init(encrypt, AEADParameters(KeyParameter(key), tagSize * 8, nonce, associated))
        val output = ByteArray(cipher.getOutputSize(input.size))
        val length = cipher.processPacket(input, 0, input.size, output, 0)
        return output.copyOf(length)
    }
}
