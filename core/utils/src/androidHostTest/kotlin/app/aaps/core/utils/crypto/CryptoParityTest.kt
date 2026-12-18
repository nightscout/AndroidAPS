package app.aaps.core.utils.crypto

import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test
import org.spongycastle.crypto.engines.AESEngine
import org.spongycastle.crypto.macs.CMac
import org.spongycastle.crypto.modes.CCMBlockCipher
import org.spongycastle.crypto.params.AEADParameters
import org.spongycastle.crypto.params.KeyParameter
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

    private fun spongycastleCcm(encrypt: Boolean, key: ByteArray, nonce: ByteArray, associated: ByteArray, input: ByteArray, tagSize: Int): ByteArray {
        val cipher = CCMBlockCipher(AESEngine())
        cipher.init(encrypt, AEADParameters(KeyParameter(key), tagSize * 8, nonce, associated))
        val output = ByteArray(cipher.getOutputSize(input.size))
        val length = cipher.processPacket(input, 0, input.size, output, 0)
        return output.copyOf(length)
    }
}
