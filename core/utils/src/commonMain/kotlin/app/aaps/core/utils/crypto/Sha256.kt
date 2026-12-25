package app.aaps.core.utils.crypto

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256

/** SHA-256, as Java's `MessageDigest` "SHA-256". */
object Sha256 {

    fun digest(data: ByteArray): ByteArray = CryptographyProvider.Default.get(SHA256).hasher().hashBlocking(data)
}
