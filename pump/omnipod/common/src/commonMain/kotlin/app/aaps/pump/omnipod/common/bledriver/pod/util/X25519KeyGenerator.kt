package app.aaps.pump.omnipod.common.bledriver.pod.util

import app.aaps.core.utils.crypto.X25519


class X25519KeyGenerator {

    fun generatePrivateKey(): ByteArray = X25519.generatePrivateKey()
    fun publicFromPrivate(privateKey: ByteArray): ByteArray = X25519.publicFromPrivate(privateKey)
    fun computeSharedSecret(privateKey: ByteArray, publicKey: ByteArray): ByteArray =
        X25519.computeSharedSecret(privateKey, publicKey)
}
