package app.aaps.core.utils.crypto

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES

/**
 * AES on whole 16 byte blocks with no chaining (ECB). It is the building block of [AesCcm], [AesCmac] and the
 * Milenage functions of the Omnipod pods, not a mode to encrypt data with.
 *
 * Every platform has plain AES, while CCM and CMAC are missing in the crypto of some Android versions. So the modes
 * are built on this block, and they give the same result on every platform.
 */
@OptIn(DelicateCryptographyApi::class)
class AesBlock(key: ByteArray) {

    init {
        require(key.size == 16 || key.size == 24 || key.size == 32) { "An AES key has 16, 24 or 32 bytes, not ${key.size}" }
    }

    private val cipher = CryptographyProvider.Default.get(AES.ECB).keyDecoder()
        .decodeFromByteArrayBlocking(AES.Key.Format.RAW, key)
        .cipher(padding = false)

    /** Encrypts each 16 byte block of [blocks] on its own. The size of [blocks] must be a multiple of 16. */
    fun encrypt(blocks: ByteArray): ByteArray {
        require(blocks.size % SIZE == 0) { "AES blocks have 16 bytes, ${blocks.size} is not a multiple of 16" }
        return cipher.encryptBlocking(blocks)
    }

    companion object {

        /** The size of one AES block in bytes. */
        const val SIZE = 16
    }
}
