package app.aaps.core.utils.crypto

import com.google.crypto.tink.subtle.X25519 as TinkX25519

// Tink: Android 12 has no X25519 of its own. `X25519ParityTest` checks that Tink and LibraryX25519 agree.
internal actual fun platformX25519GeneratePrivateKey(): ByteArray = TinkX25519.generatePrivateKey()

internal actual fun platformX25519PublicFromPrivate(privateKey: ByteArray): ByteArray = TinkX25519.publicFromPrivate(privateKey)

internal actual fun platformX25519SharedSecret(privateKey: ByteArray, publicKey: ByteArray): ByteArray =
    TinkX25519.computeSharedSecret(privateKey, publicKey)
