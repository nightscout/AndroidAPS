package app.aaps.pump.omnipod.common.bledriver.util

/**
 * The part of `java.nio.ByteBuffer` that the pod code uses, for every platform. It keeps the rules of the Java class
 * (`BigEndianByteBufferParityTest` compares the two): numbers are big-endian, a read or a write goes from the position
 * and stops at the limit, a read or a write past the limit throws and changes nothing, and [array] gives the whole
 * array, also the part before the position.
 */
class BigEndianByteBuffer private constructor(private val bytes: ByteArray, private var position: Int, private var limit: Int) {

    fun position(): Int = position

    fun position(newPosition: Int): BigEndianByteBuffer {
        if (newPosition < 0 || newPosition > limit) throw IllegalArgumentException("position $newPosition, limit $limit")
        position = newPosition
        return this
    }

    fun limit(): Int = limit

    fun remaining(): Int = limit - position

    /** The limit becomes the position, and the position 0: what was written can now be read. */
    fun flip(): BigEndianByteBuffer {
        limit = position
        position = 0
        return this
    }

    /** The whole array, not only the part up to the position. A wrapped array is given back as it is, not a copy. */
    fun array(): ByteArray = bytes

    fun put(value: Byte): BigEndianByteBuffer {
        need(1, overflow = true)
        bytes[position++] = value
        return this
    }

    fun put(source: ByteArray): BigEndianByteBuffer {
        need(source.size, overflow = true)
        source.copyInto(bytes, position)
        position += source.size
        return this
    }

    fun putShort(value: Short): BigEndianByteBuffer = putNumber(value.toLong(), 2)

    fun putInt(value: Int): BigEndianByteBuffer = putNumber(value.toLong(), 4)

    fun putLong(value: Long): BigEndianByteBuffer = putNumber(value, 8)

    fun get(): Byte {
        need(1, overflow = false)
        return bytes[position++]
    }

    fun get(destination: ByteArray): BigEndianByteBuffer = get(destination, 0, destination.size)

    fun get(destination: ByteArray, offset: Int, length: Int): BigEndianByteBuffer {
        if (offset < 0 || length < 0 || offset > destination.size - length) {
            throw IndexOutOfBoundsException("offset $offset, length $length, array ${destination.size}")
        }
        need(length, overflow = false)
        bytes.copyInto(destination, offset, position, position + length)
        position += length
        return this
    }

    fun getShort(): Short = getNumber(2).toShort()

    fun getInt(): Int = getNumber(4).toInt()

    fun getLong(): Long = getNumber(8)

    private fun putNumber(value: Long, size: Int): BigEndianByteBuffer {
        need(size, overflow = true)
        for (i in 0 until size) bytes[position + i] = (value shr (8 * (size - 1 - i))).toByte()
        position += size
        return this
    }

    private fun getNumber(size: Int): Long {
        need(size, overflow = false)
        var value = 0L
        for (i in 0 until size) value = (value shl 8) or (bytes[position + i].toLong() and 0xff)
        position += size
        return value
    }

    private fun need(size: Int, overflow: Boolean) {
        if (size > limit - position) {
            throw IndexOutOfBoundsException("${if (overflow) "write" else "read"} of $size bytes at $position, limit $limit")
        }
    }

    companion object {

        fun allocate(capacity: Int): BigEndianByteBuffer {
            if (capacity < 0) throw IllegalArgumentException("capacity $capacity")
            return BigEndianByteBuffer(ByteArray(capacity), 0, capacity)
        }

        fun wrap(array: ByteArray): BigEndianByteBuffer = BigEndianByteBuffer(array, 0, array.size)

        /** Reads and writes start at [offset] and stop after [length] bytes. [array] gives the whole array. */
        fun wrap(array: ByteArray, offset: Int, length: Int): BigEndianByteBuffer {
            if (offset < 0 || length < 0 || offset > array.size - length) {
                throw IndexOutOfBoundsException("offset $offset, length $length, array ${array.size}")
            }
            return BigEndianByteBuffer(array, offset, offset + length)
        }
    }
}
