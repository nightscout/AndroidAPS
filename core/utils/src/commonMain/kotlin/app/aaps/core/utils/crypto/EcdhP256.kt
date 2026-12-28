package app.aaps.core.utils.crypto

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH

/**
 * One key pair for Diffie-Hellman on the curve P-256 (secp256r1), as Java's `KeyAgreement` "ECDH" does it.
 *
 * A public key is the 64 bytes of X and Y, each big endian, without the leading 0x04 of the uncompressed form. The
 * shared secret is the 32 bytes of X of the shared point.
 */
class EcdhP256 private constructor(private val keyPair: ECDH.KeyPair) {

    /** The public key of this pair, X and Y. */
    val publicKey: ByteArray = keyPair.publicKey.encodeToByteArrayBlocking(EC.PublicKey.Format.RAW).let { uncompressed ->
        check(uncompressed.size == PUBLIC_KEY_SIZE + 1 && uncompressed[0] == UNCOMPRESSED) { "Not an uncompressed P-256 point" }
        uncompressed.copyOfRange(1, uncompressed.size)
    }

    /** The secret this pair shares with the owner of [peerPublicKey], which is X and Y of the other side. */
    fun sharedSecret(peerPublicKey: ByteArray): ByteArray {
        require(peerPublicKey.size == PUBLIC_KEY_SIZE) { "A P-256 public key has $PUBLIC_KEY_SIZE bytes, not ${peerPublicKey.size}" }
        val peer = ecdh().publicKeyDecoder(EC.Curve.P256).decodeFromByteArrayBlocking(EC.PublicKey.Format.RAW, byteArrayOf(UNCOMPRESSED) + peerPublicKey)
        return keyPair.privateKey.sharedSecretGenerator().generateSharedSecretToByteArrayBlocking(peer)
    }

    companion object {

        const val PUBLIC_KEY_SIZE = 64
        private const val UNCOMPRESSED: Byte = 0x04

        private fun ecdh(): ECDH = CryptographyProvider.Default.get(ECDH)

        /** A new random key pair. */
        fun generate(): EcdhP256 = EcdhP256(ecdh().keyPairGenerator(EC.Curve.P256).generateKeyBlocking())
    }
}
