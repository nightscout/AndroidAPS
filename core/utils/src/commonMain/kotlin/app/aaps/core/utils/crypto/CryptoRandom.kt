package app.aaps.core.utils.crypto

import dev.whyoleg.cryptography.random.CryptographyRandom

/** Random numbers for keys, nonces and other secrets, from the platform's secure source (`SecureRandom` on the JVM). */
object CryptoRandom {

    fun nextBytes(size: Int): ByteArray = CryptographyRandom.nextBytes(size)

    fun nextInt(): Int = CryptographyRandom.nextInt()
}
