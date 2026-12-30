package app.aaps.pump.omnipod.omnipod5.di

import app.aaps.pump.omnipod.omnipod5.bledriver.pod.security.O5RegistrationCipher
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.security.SecureEncryptO5RegistrationCipher
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides

/**
 * What keeps the controller certificates on iOS: `SecureEncrypt`, which is the Keychain there.
 *
 * Android has `AndroidKeystoreAesCipher` for this, which contributes itself.
 * [SecureEncryptO5RegistrationCipher] deliberately does not, because it would then be the cipher on Android as well
 * and every user who paired before would lose the registration their old key encrypted. So the platform that wants it
 * asks for it, here.
 *
 * Not contributed by itself either: [O5IosRegistration] includes it, so the driver appears on iOS only when every port
 * it needs is there.
 */
@BindingContainer
object O5SecurityIosBindings {

    // No scope, as on Android: the cipher holds nothing but the key store it asks.
    @Provides
    fun provideRegistrationCipher(cipher: SecureEncryptO5RegistrationCipher): O5RegistrationCipher = cipher
}
