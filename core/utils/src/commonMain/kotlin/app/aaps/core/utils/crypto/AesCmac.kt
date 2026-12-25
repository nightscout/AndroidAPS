package app.aaps.core.utils.crypto

/**
 * AES-CMAC (RFC 4493): a 16 byte check value of a message, made with a key.
 *
 * Built on [AesBlock], because the crypto of some Android versions has no CMAC. The Omnipod pods use it to derive their
 * keys at pairing.
 */
object AesCmac {

    /** The CMAC of [data] with [key]: 16 bytes. */
    fun mac(key: ByteArray, data: ByteArray): ByteArray {
        val aes = AesBlock(key)
        val l = aes.encrypt(ByteArray(AesBlock.SIZE))
        val k1 = shiftLeftXorRb(l)
        val k2 = shiftLeftXorRb(k1)

        val blockCount = if (data.isEmpty()) 1 else (data.size + AesBlock.SIZE - 1) / AesBlock.SIZE
        val lastIsComplete = data.isNotEmpty() && data.size % AesBlock.SIZE == 0
        val lastStart = (blockCount - 1) * AesBlock.SIZE
        val last = if (lastIsComplete) {
            xor(data.copyOfRange(lastStart, lastStart + AesBlock.SIZE), k1)
        } else {
            // Padding: one 0x80 byte, then zeros up to the end of the block.
            val padded = ByteArray(AesBlock.SIZE)
            data.copyInto(padded, 0, lastStart, data.size)
            padded[data.size - lastStart] = 0x80.toByte()
            xor(padded, k2)
        }

        var chain = ByteArray(AesBlock.SIZE)
        for (block in 0 until blockCount - 1) {
            val start = block * AesBlock.SIZE
            chain = aes.encrypt(xor(chain, data.copyOfRange(start, start + AesBlock.SIZE)))
        }
        return aes.encrypt(xor(chain, last))
    }

    /** One bit to the left over all 16 bytes; when the top bit fell out, 0x87 into the last byte (RFC 4493, 2.3). */
    private fun shiftLeftXorRb(block: ByteArray): ByteArray {
        val shifted = ByteArray(AesBlock.SIZE) { index ->
            val next = if (index + 1 < AesBlock.SIZE) (block[index + 1].toInt() and 0xFF) ushr 7 else 0
            ((block[index].toInt() shl 1) or next).toByte()
        }
        if (block[0].toInt() and 0x80 != 0) shifted[AesBlock.SIZE - 1] = (shifted[AesBlock.SIZE - 1].toInt() xor 0x87).toByte()
        return shifted
    }

    private fun xor(a: ByteArray, b: ByteArray): ByteArray = ByteArray(a.size) { (a[it].toInt() xor b[it].toInt()).toByte() }
}
