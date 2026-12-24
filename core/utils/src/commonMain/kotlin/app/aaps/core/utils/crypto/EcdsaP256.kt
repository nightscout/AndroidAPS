package app.aaps.core.utils.crypto

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.SHA256

/**
 * ECDSA signatures on the curve P-256 (secp256r1) with SHA-256, as Java's `Signature` "SHA256withECDSA" makes them.
 *
 * A private key is its number in 32 bytes, big endian. A public key is the 64 bytes of X and Y, each big endian, without
 * the leading 0x04 of the uncompressed form, as in [EcdhP256].
 */
object EcdsaP256 {

    const val PRIVATE_KEY_SIZE = 32
    const val PUBLIC_KEY_SIZE = 64

    /** The size of a signature in the [SignatureForm.RAW] form. */
    const val RAW_SIGNATURE_SIZE = 64

    private const val UNCOMPRESSED: Byte = 0x04
    private const val DER_SEQUENCE: Byte = 0x30
    private const val DER_INTEGER: Byte = 0x02
    private const val NUMBER_SIZE = 32

    /** How the two numbers r and s of a signature are written. */
    enum class SignatureForm {

        /** r, then s, 32 bytes each, big endian. */
        RAW,

        /** The ASN.1 DER `SEQUENCE { INTEGER r, INTEGER s }`, as Java's `Signature` writes it. */
        DER
    }

    /** A key pair in the forms that this object uses. */
    class KeyPair(val privateKey: ByteArray, val publicKey: ByteArray)

    private fun ecdsa(): ECDSA = CryptographyProvider.Default.get(ECDSA)

    /** A new random key pair. */
    fun generate(): KeyPair {
        val pair = ecdsa().keyPairGenerator(EC.Curve.P256).generateKeyBlocking()
        return KeyPair(
            privateKey = pair.privateKey.encodeToByteArrayBlocking(EC.PrivateKey.Format.RAW),
            publicKey = pair.publicKey.encodeToByteArrayBlocking(EC.PublicKey.Format.RAW).withoutPrefix()
        )
    }

    /**
     * Signs [data] with [privateKey] and returns the signature in the [SignatureForm.RAW] form. Each signature is
     * random: two signatures of the same data differ, and both are valid.
     */
    fun sign(privateKey: ByteArray, data: ByteArray): ByteArray {
        require(privateKey.size == PRIVATE_KEY_SIZE) { "A P-256 private key has $PRIVATE_KEY_SIZE bytes, not ${privateKey.size}" }
        val key = ecdsa().privateKeyDecoder(EC.Curve.P256).decodeFromByteArrayBlocking(EC.PrivateKey.Format.RAW, privateKey)
        return key.signatureGenerator(SHA256, ECDSA.SignatureFormat.RAW).generateSignatureBlocking(data)
    }

    /**
     * True when [signature], written in [form], is a signature of [data] by the owner of [publicKey]. False for a wrong
     * signature, and also when [signature] is not written in [form] or [publicKey] is not a point of the curve.
     *
     * The provider gets only the [SignatureForm.RAW] form. A DER signature is read here first ([derToRaw]), because the
     * Apple provider stops the app on DER that it cannot read, where the JVM throws.
     */
    fun verify(publicKey: ByteArray, data: ByteArray, signature: ByteArray, form: SignatureForm): Boolean {
        if (publicKey.size != PUBLIC_KEY_SIZE) return false
        val raw = when (form) {
            SignatureForm.RAW -> signature.takeIf { it.size == RAW_SIGNATURE_SIZE }
            SignatureForm.DER -> derToRaw(signature)
        } ?: return false
        return try {
            val key = ecdsa().publicKeyDecoder(EC.Curve.P256).decodeFromByteArrayBlocking(EC.PublicKey.Format.RAW, byteArrayOf(UNCOMPRESSED) + publicKey)
            key.signatureVerifier(SHA256, ECDSA.SignatureFormat.RAW).tryVerifySignatureBlocking(data, raw)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * r and s of the DER `SEQUENCE { INTEGER r, INTEGER s }` in [der] as the 64 bytes of the [SignatureForm.RAW] form.
     * Null when [der] is not that, written in strict DER, with r and s above 0 and at most 32 bytes each. Strict as Java:
     * a long length, a negative number, a 0 byte that is not necessary or bytes after the sequence make it null.
     */
    internal fun derToRaw(der: ByteArray): ByteArray? {
        // The content of a P-256 signature is at most 70 bytes, so the length of the sequence is always one byte.
        if (der.size < 2 || der[0] != DER_SEQUENCE || der[1] < 0 || der[1].toInt() != der.size - 2) return null
        val raw = ByteArray(RAW_SIGNATURE_SIZE)
        var at = 2
        for (half in 0..1) {
            if (at + 2 > der.size || der[at] != DER_INTEGER) return null
            val length = der[at + 1].toInt()
            at += 2
            if (length !in 1..NUMBER_SIZE + 1 || at + length > der.size) return null
            val first = der[at].toInt() and 0xFF
            if (first >= 0x80) return null // a negative number
            val leadingZero = first == 0 && length > 1
            if (leadingZero && der[at + 1].toInt() and 0x80 == 0) return null // a 0 byte that is not necessary
            val number = der.copyOfRange(if (leadingZero) at + 1 else at, at + length)
            if (number.size > NUMBER_SIZE || number.all { it == 0.toByte() }) return null
            number.copyInto(raw, half * NUMBER_SIZE + NUMBER_SIZE - number.size)
            at += length
        }
        return if (at == der.size) raw else null
    }

    /**
     * True when [publicKey] belongs to [privateKey]. This signs a fixed text and checks the signature with [publicKey],
     * because Java cannot get the public key from a private key without BouncyCastle.
     */
    fun isKeyPair(privateKey: ByteArray, publicKey: ByteArray): Boolean {
        val probe = "AAPS key pair check".encodeToByteArray()
        return verify(publicKey, probe, sign(privateKey, probe), SignatureForm.RAW)
    }

    private fun ByteArray.withoutPrefix(): ByteArray {
        check(size == PUBLIC_KEY_SIZE + 1 && this[0] == UNCOMPRESSED) { "Not an uncompressed P-256 point" }
        return copyOfRange(1, size)
    }
}
