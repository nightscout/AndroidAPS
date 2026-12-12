package app.aaps.pump.equil.manager

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom

/**
 * The Equil crypto: AES-256-GCM with a 12-byte IV and a 16-byte tag. The pump gets the IV, the tag and the ciphertext
 * as separate fields, so the IV is given to the cipher, not put in front of the ciphertext (`encryptWithIvBlocking`).
 */
@OptIn(DelicateCryptographyApi::class)
object AESUtil {

    private const val TAG_BYTES = 16

    private val sha256Hasher by lazy { CryptographyProvider.Default.get(SHA256).hasher() }
    private val aesKeyDecoder by lazy { CryptographyProvider.Default.get(AES.GCM).keyDecoder() }

    private fun generateAESKeyFromPassword(password: String): ByteArray =
        sha256(password.encodeToByteArray()).copyOfRange(2, 18)

    fun getEquilPassWord(password: String): ByteArray =
        Utils.concat(generateAESKeyFromPassword("Equil"), generateAESKeyFromPassword(password))

    /** SHA-256 of [data]. The pairing key of a pump is the SHA-256 of its serial. */
    fun sha256(data: ByteArray): ByteArray = sha256Hasher.hashBlocking(data)

    fun generateRandomIV(length: Int): ByteArray = CryptographyRandom.nextBytes(length)

    /** [iv] is random for every message. A test gives a fixed one to compare the bytes with known values. */
    fun aesEncrypt(pwd: ByteArray?, data: ByteArray?, iv: ByteArray = generateRandomIV(12)): EquilCmdModel {
        val key = aesKeyDecoder.decodeFromByteArrayBlocking(AES.Key.Format.RAW, checkNotNull(pwd))
        val sealed = key.cipher().encryptWithIvBlocking(iv, checkNotNull(data))
        val equilCmdModel = EquilCmdModel()
        equilCmdModel.tag = Utils.bytesToHex(sealed.copyOfRange(sealed.size - TAG_BYTES, sealed.size))
        equilCmdModel.iv = Utils.bytesToHex(iv)
        equilCmdModel.ciphertext = Utils.bytesToHex(sealed.copyOfRange(0, sealed.size - TAG_BYTES))
        return equilCmdModel
    }

    fun decrypt(equilCmdModel: EquilCmdModel, keyBytes: ByteArray): String {
        val iv = equilCmdModel.iv ?: throw IllegalStateException()
        val ciphertext = equilCmdModel.ciphertext ?: throw IllegalStateException()
        val authenticationTag = equilCmdModel.tag ?: throw IllegalStateException()
        val key = aesKeyDecoder.decodeFromByteArrayBlocking(AES.Key.Format.RAW, keyBytes)
        val decrypted = key.cipher().decryptWithIvBlocking(
            Utils.hexStringToBytes(iv),
            Utils.concat(Utils.hexStringToBytes(ciphertext), Utils.hexStringToBytes(authenticationTag))
        )
        return Utils.bytesToHex(decrypted)
    }
}
