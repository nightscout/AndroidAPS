package app.aaps.pump.equil.manager

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The bytes that the Equil crypto must give, so that a new implementation sends what the pump reads.
 *
 * The values were made with Node's crypto (SHA-256, AES-256-GCM), which is not the code under test. The key of the
 * serial `0A0308040808` is also in the log of the emulator, written by the `javax.crypto` code (2026-12-12).
 * The test uses only `kotlin.test`, so it can run on every platform.
 *
 * Each encryption has its own IV. AES-GCM must never use one key with one IV twice, and the JVM provider refuses it
 * ("Cannot reuse iv for GCM encryption"). The driver makes a random IV for each message.
 */
class EquilCryptoGoldenTest {

    @Test
    fun theKeyOfAPasswordIsTwoHalvesOfSha256() {
        assertEquals(
            "B0EB6308060F79D685D6269DC048E32E674216F3E15C761EE1A5E255F0679536",
            Utils.bytesToHex(AESUtil.getEquilPassWord("1234"))
        )
        assertEquals(
            "B0EB6308060F79D685D6269DC048E32EC44298FC1C149AFBF4C8996FB92427AE",
            Utils.bytesToHex(AESUtil.getEquilPassWord(""))
        )
    }

    @Test
    fun encryptionGivesTheKnownCiphertextAndTag() {
        val model = AESUtil.aesEncrypt(Utils.hexStringToBytes(SERIAL_KEY), Utils.hexStringToBytes(PLAIN), Utils.hexStringToBytes(IV))
        assertEquals(IV, model.iv)
        assertEquals(CIPHER, model.ciphertext)
        assertEquals(TAG, model.tag)
    }

    @Test
    fun encryptionOfAPairingMessageGivesTheKnownCiphertextAndTag() {
        val model = AESUtil.aesEncrypt(Utils.hexStringToBytes(SERIAL_KEY), Utils.hexStringToBytes(PAIR_PLAIN), Utils.hexStringToBytes("0B0A09080706050403020100"))
        assertEquals("C7AAE7D567A57D15480B1CB0E825E1EF5EDDDE503C6DD44296C148C998B25E52", model.ciphertext)
        assertEquals("8D7CDC325B8F4C1E3912E79269F6D0F1", model.tag)
    }

    @Test
    fun encryptionOfNothingGivesOnlyTheTag() {
        val model = AESUtil.aesEncrypt(Utils.hexStringToBytes(SERIAL_KEY), ByteArray(0), Utils.hexStringToBytes("101112131415161718191A1B"))
        assertEquals("", model.ciphertext)
        assertEquals("1090360A9025C0F180906241A2F27B0F", model.tag)
    }

    @Test
    fun decryptionOfTheKnownValuesGivesThePlainText() {
        val model = EquilCmdModel().apply {
            iv = IV
            ciphertext = CIPHER
            tag = TAG
        }
        assertEquals(PLAIN, AESUtil.decrypt(model, Utils.hexStringToBytes(SERIAL_KEY)))
    }

    @Test
    fun decryptionWithAChangedTagFails() {
        val model = EquilCmdModel().apply {
            iv = IV
            ciphertext = CIPHER
            tag = "0" + TAG.substring(1)
        }
        assertFailsWith<Exception> { AESUtil.decrypt(model, Utils.hexStringToBytes(SERIAL_KEY)) }
    }

    @Test
    fun theRandomIvHasTwelveBytes() {
        assertEquals(24, AESUtil.aesEncrypt(Utils.hexStringToBytes(SERIAL_KEY), Utils.hexStringToBytes(PLAIN)).iv?.length)
    }

    private companion object {

        /** SHA-256 of the serial 0A0308040808, the key of a pairing message. */
        const val SERIAL_KEY = "468923E499469C6244FD9D528F77B07706D7C9CE769C4F82F09B0057AEBCADDB"
        const val IV = "000102030405060708090A0B"
        const val PLAIN = "0123456789ABCDEF0123"
        const val CIPHER = "BC15C4837942D3A425F3"
        const val TAG = "3294881C3A23502FB024FD533FEEE486"
        const val PAIR_PLAIN = "B0EB6308060F79D685D6269DC048E32E5B336E6A9619928537DF30B2E6A23765"
    }
}
