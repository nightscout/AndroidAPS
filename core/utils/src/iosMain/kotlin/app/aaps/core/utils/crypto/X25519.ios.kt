package app.aaps.core.utils.crypto

internal actual fun platformX25519GeneratePrivateKey(): ByteArray = LibraryX25519.generatePrivateKey()

internal actual fun platformX25519PublicFromPrivate(privateKey: ByteArray): ByteArray = LibraryX25519.publicFromPrivate(privateKey)

internal actual fun platformX25519SharedSecret(privateKey: ByteArray, publicKey: ByteArray): ByteArray =
    LibraryX25519.sharedSecret(privateKey, publicKey)
