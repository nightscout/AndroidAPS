package app.aaps.core.utils.crypto

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.XDH

/**
 * X25519 key agreement (RFC 7748) with raw 32 byte keys. The Omnipod Dash pods use it at pairing.
 *
 * Android 12, the oldest version AAPS runs on, has no X25519 of its own, so Android uses Tink. iOS and the desktop use
 * the platform's crypto through [LibraryX25519].
 */
object X25519 {

    const val KEY_SIZE = 32

    /** A new random private key. */
    fun generatePrivateKey(): ByteArray = platformX25519GeneratePrivateKey()

    /** The public key that belongs to [privateKey]. */
    fun publicFromPrivate(privateKey: ByteArray): ByteArray {
        require(privateKey.size == KEY_SIZE) { "An X25519 private key has $KEY_SIZE bytes, not ${privateKey.size}" }
        return platformX25519PublicFromPrivate(privateKey)
    }

    /** The secret that both sides compute: one side's private key with the other side's public key. */
    fun computeSharedSecret(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
        require(privateKey.size == KEY_SIZE) { "An X25519 private key has $KEY_SIZE bytes, not ${privateKey.size}" }
        require(publicKey.size == KEY_SIZE) { "An X25519 public key has $KEY_SIZE bytes, not ${publicKey.size}" }
        return platformX25519SharedSecret(privateKey, publicKey)
    }
}

internal expect fun platformX25519GeneratePrivateKey(): ByteArray
internal expect fun platformX25519PublicFromPrivate(privateKey: ByteArray): ByteArray
internal expect fun platformX25519SharedSecret(privateKey: ByteArray, publicKey: ByteArray): ByteArray

/** X25519 of the multiplatform crypto library, which uses the platform's crypto. */
internal object LibraryX25519 {

    private val xdh = CryptographyProvider.Default.get(XDH)

    fun generatePrivateKey(): ByteArray =
        xdh.keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking().privateKey.encodeToByteArrayBlocking(XDH.PrivateKey.Format.RAW)

    /**
     * X25519 of the key with the base point 9 (RFC 7748, section 6.1). The library cannot derive the public key of a
     * private key on the desktop JVM, and the key agreement gives the same.
     */
    fun publicFromPrivate(privateKey: ByteArray): ByteArray = sharedSecret(privateKey, BASE_POINT)

    fun sharedSecret(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
        val other = xdh.publicKeyDecoder(XDH.Curve.X25519).decodeFromByteArrayBlocking(XDH.PublicKey.Format.RAW, publicKey)
        return decodePrivate(privateKey).sharedSecretGenerator().generateSharedSecretToByteArrayBlocking(other)
    }

    private fun decodePrivate(privateKey: ByteArray): XDH.PrivateKey =
        xdh.privateKeyDecoder(XDH.Curve.X25519).decodeFromByteArrayBlocking(XDH.PrivateKey.Format.RAW, privateKey)

    private val BASE_POINT = ByteArray(X25519.KEY_SIZE).also { it[0] = 9 }
}
