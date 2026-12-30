package app.aaps.pump.omnipod.omnipod5.bledriver.pod.security

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * The two ciphers of the Omnipod 5 registration data must name different keys. On Android both names point into the
 * same KeyStore, so with one name the cipher over `SecureEncrypt` would write over the key of the Android cipher, and
 * every user who paired on Android would lose their stored registration.
 */
class O5RegistrationKeyAliasTest {

    @Test
    fun theTwoCiphersNameDifferentKeys() {
        assertThat(SecureEncryptO5RegistrationCipher.KEY_ALIAS).isNotEqualTo(AndroidKeystoreAesCipher.DEFAULT_KEY_ALIAS)
    }

    @Test
    fun theKeyOfUsersWhoPairedOnAndroidKeepsItsName() {
        assertThat(AndroidKeystoreAesCipher.DEFAULT_KEY_ALIAS).isEqualTo("app.aaps.pump.omnipod.o5_registration_key")
    }
}
