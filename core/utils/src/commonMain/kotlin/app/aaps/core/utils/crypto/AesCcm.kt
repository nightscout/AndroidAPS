package app.aaps.core.utils.crypto

/**
 * AES-CCM (RFC 3610): encryption with a check value (the tag) that also covers the associated data.
 *
 * Built on [AesBlock], because the crypto of some Android versions has no CCM. The Eversense 365 and the Omnipod pods
 * use it, each with its own nonce and tag size.
 */
object AesCcm {

    /**
     * Encrypts [plain] and returns the encrypted bytes followed by the tag of [tagSize] bytes.
     *
     * @param nonce 7 to 13 bytes. Never use the same nonce twice with one key.
     * @param associated data that is checked but not encrypted. It must be shorter than 0xFF00 bytes.
     * @param tagSize 4, 6, 8, 10, 12, 14 or 16
     */
    fun seal(key: ByteArray, nonce: ByteArray, associated: ByteArray, plain: ByteArray, tagSize: Int): ByteArray {
        check(nonce, associated, plain.size, tagSize)
        val aes = AesBlock(key)
        val tag = mac(aes, plain, associated, nonce, tagSize)
        val stream = keyStream(aes, nonce, plain.size)
        val cipherText = ByteArray(plain.size) { (plain[it].toInt() xor stream[AesBlock.SIZE + it].toInt()).toByte() }
        val sealedTag = ByteArray(tagSize) { (tag[it].toInt() xor stream[it].toInt()).toByte() }
        return cipherText + sealedTag
    }

    /**
     * Decrypts [sealed], the encrypted bytes followed by the tag, as [seal] made them.
     *
     * @return the plain bytes, or null when the tag does not match (wrong key, nonce or associated data, or changed bytes)
     */
    fun open(key: ByteArray, nonce: ByteArray, associated: ByteArray, sealed: ByteArray, tagSize: Int): ByteArray? {
        if (sealed.size < tagSize) return null
        val length = sealed.size - tagSize
        check(nonce, associated, length, tagSize)
        val aes = AesBlock(key)
        val stream = keyStream(aes, nonce, length)
        val plain = ByteArray(length) { (sealed[it].toInt() xor stream[AesBlock.SIZE + it].toInt()).toByte() }
        val received = ByteArray(tagSize) { (sealed[length + it].toInt() xor stream[it].toInt()).toByte() }
        val expected = mac(aes, plain, associated, nonce, tagSize)
        return if (sameBytes(received, expected)) plain else null
    }

    private fun check(nonce: ByteArray, associated: ByteArray, messageSize: Int, tagSize: Int) {
        require(nonce.size in 7..13) { "A CCM nonce has 7 to 13 bytes, not ${nonce.size}" }
        require(tagSize in 4..16 && tagSize % 2 == 0) { "A CCM tag has 4 to 16 bytes, an even number, not $tagSize" }
        require(associated.size < 0xFF00) { "Associated data of 0xFF00 bytes or more is not supported" }
        val lengthSize = 15 - nonce.size
        require(lengthSize >= 8 || messageSize.toLong() < (1L shl (8 * lengthSize))) {
            "A message of $messageSize bytes does not fit a nonce of ${nonce.size} bytes"
        }
    }

    /** CBC-MAC over B0, the associated data and the message, cut to [tagSize] bytes. */
    private fun mac(aes: AesBlock, message: ByteArray, associated: ByteArray, nonce: ByteArray, tagSize: Int): ByteArray {
        val lengthSize = 15 - nonce.size
        val flags = (if (associated.isNotEmpty()) 0x40 else 0) or (((tagSize - 2) / 2) shl 3) or (lengthSize - 1)
        var input = byteArrayOf(flags.toByte()) + nonce + bigEndian(message.size.toLong(), lengthSize)
        if (associated.isNotEmpty()) {
            // Associated data shorter than 0xFF00 bytes carries a 2 byte length.
            input = padToBlock(input + bigEndian(associated.size.toLong(), 2) + associated)
        }
        val blocks = padToBlock(input + message)
        var chain = ByteArray(AesBlock.SIZE)
        for (offset in blocks.indices step AesBlock.SIZE) {
            chain = aes.encrypt(ByteArray(AesBlock.SIZE) { (chain[it].toInt() xor blocks[offset + it].toInt()).toByte() })
        }
        return chain.copyOf(tagSize)
    }

    /** The counter blocks A0, A1, ... encrypted: A0 seals the tag, A1 onwards the message. */
    private fun keyStream(aes: AesBlock, nonce: ByteArray, length: Int): ByteArray {
        val lengthSize = 15 - nonce.size
        val blocks = 1 + (length + AesBlock.SIZE - 1) / AesBlock.SIZE
        val counters = ByteArray(blocks * AesBlock.SIZE)
        for (counter in 0 until blocks) {
            val block = byteArrayOf((lengthSize - 1).toByte()) + nonce + bigEndian(counter.toLong(), lengthSize)
            block.copyInto(counters, counter * AesBlock.SIZE)
        }
        return aes.encrypt(counters)
    }

    private fun padToBlock(bytes: ByteArray): ByteArray {
        val rest = bytes.size % AesBlock.SIZE
        return if (rest == 0) bytes else bytes + ByteArray(AesBlock.SIZE - rest)
    }

    private fun bigEndian(value: Long, width: Int): ByteArray = ByteArray(width) { position ->
        if (width - 1 - position >= 8) 0 else (value ushr ((width - 1 - position) * 8)).toByte()
    }
}

/** Compares the whole length, so the time taken does not tell where a forged tag differs. */
internal fun sameBytes(a: ByteArray, b: ByteArray): Boolean {
    if (a.size != b.size) return false
    var difference = 0
    for (index in a.indices) difference = difference or (a[index].toInt() xor b[index].toInt())
    return difference == 0
}
