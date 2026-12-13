package app.aaps.plugins.dexcomoneplus.pairing

/**
 * Certificate parts for tests: the right shape and the right sizes, and no meaning at all.
 *
 * Never put real parts in a test. The sizes are those of the real ones (494, 465 and 138 bytes), so
 * the tests also cover both ways a length is written in DER.
 */
internal object MadeUpPairingCerts {

    val partA: ByteArray = part(size = 494, fill = 1)
    val partB: ByteArray = part(size = 465, fill = 2)
    val partC: ByteArray = part(size = 138, fill = 3)

    val certs: OnePlusPairingCerts = requireNotNull(OnePlusPairingCerts.of(partA, partB, partC))

    /** One DER sequence of [size] bytes in all, filled with [fill]. */
    fun part(size: Int, fill: Int): ByteArray {
        val head = if (size <= 258) listOf(0x30, 0x81, size - 3) else listOf(0x30, 0x82, (size - 4) shr 8, (size - 4) and 0xFF)
        return ByteArray(size) { i -> (head.getOrNull(i) ?: fill).toByte() }
    }
}
