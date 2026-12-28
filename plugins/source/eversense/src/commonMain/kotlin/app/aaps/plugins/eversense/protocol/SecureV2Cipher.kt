package app.aaps.plugins.eversense.protocol

import app.aaps.core.utils.crypto.AesCcm

/**
 * Stateless authenticated encryption; session identity and sequence ownership stay with the caller.
 * A failure (for a decrypt: the frame does not pass its check) gives null; the caller logs it.
 *
 * The 365 uses AES-CCM (RFC 3610) with an 8 byte nonce, an 8 byte tag and the 2 byte frame prefix as associated data.
 * No platform library offers CCM on both Android and iOS, so the shared [AesCcm] builds it from the plain AES block, which
 * they all have. `SecureChannelGoldenTest` checks it byte for byte against what the first version of the driver sent.
 */
internal object SecureV2Cipher {

    fun prefix(sequence: Long): ByteArray = BinaryFields.littleEndian(sequence shl 2, 2)

    fun nonce(seed: ByteArray, sequence: Long): ByteArray {
        val original = BinaryFields.unsigned(seed.toUByteArray(), 0, 8)
        return BinaryFields.littleEndian((original and -16384L) or sequence, 8)
    }

    fun encrypt(data: ByteArray, key: ByteArray, prefix: ByteArray, nonce: ByteArray): ByteArray? = try {
        prefix + AesCcm.seal(key, nonce, prefix, data, tagSize = nonce.size)
    } catch (_: Exception) {
        null
    }

    fun decrypt(data: ByteArray, key: ByteArray, prefix: ByteArray, nonce: ByteArray): ByteArray? = try {
        AesCcm.open(key, nonce, prefix, data, tagSize = nonce.size)
    } catch (_: Exception) {
        null
    }
}
