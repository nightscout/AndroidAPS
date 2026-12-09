package app.aaps.implementation.protection

import app.aaps.core.objects.crypto.CryptoUtil
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The Android Keystore does not exist on the test platform, so every Keystore call fails here. */
class SecureEncryptImplTest : TestBase() {

    private val cryptoUtil = CryptoUtil(aapsLogger)
    private val sut = SecureEncryptImpl(aapsLogger, cryptoUtil)

    private val testData = "My secret data"
    private val secretData = "6072f90e56e607f8e54fa5f434d149b5e84b2813ff13be1691f9819f5d04a7f9:UnattendedExportAlias:17fafca82f1c8e58b4b78eb6:335573ff96c60dc7b1766b49c0c0fd57276d2f"

    @Test
    fun aFailedEncryptIsEmpty() {
        // Not a string without cipher text: that one looked like a stored secret (#5674).
        assertThat(sut.encrypt(plaintextSecret = testData, keystoreAlias = "TestAlias")).isEmpty()
    }

    @Test
    fun aFailedDecryptIsEmpty() {
        assertThat(sut.decrypt(encryptedSecret = secretData)).isEmpty()
    }

    @Test
    fun aStringWithoutCipherTextDecryptsToEmpty() {
        // What a failed encrypt of 4.0.0 stored.
        val data = "TestAlias:17fafca82f1c8e58b4b78eb6:"
        val stored = cryptoUtil.sha256(data) + ":" + data
        assertThat(sut.isValidDataString(stored)).isTrue()
        assertThat(sut.decrypt(stored)).isEmpty()
    }

    @Test
    fun isValidDataString() {
        assertThat(sut.isValidDataString(secretData)).isTrue()
        assertThat(sut.isValidDataString(secretData.replace("UnattendedExportAlias", "OtherAlias"))).isFalse()
        assertThat(sut.isValidDataString("")).isFalse()
    }
}
