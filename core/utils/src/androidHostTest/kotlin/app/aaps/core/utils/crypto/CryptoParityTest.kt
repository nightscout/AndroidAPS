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
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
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
