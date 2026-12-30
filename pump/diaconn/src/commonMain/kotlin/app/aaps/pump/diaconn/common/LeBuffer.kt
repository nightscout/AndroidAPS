package app.aaps.pump.diaconn.common

/**
 * A little-endian reader and writer over a byte array, as the Diaconn G8 numbers are. It does what the driver did with
 * `java.nio.ByteBuffer` in little-endian order, with the same names, and runs on every platform.
 */
class LeBuffer private constructor(private val bytes: ByteArray, private var position: Int) {

    /** The bytes, also those not read or written yet. */
    fun array(): ByteArray = bytes

    /** Where the next byte is read or written. */
    fun position(): Int = position

    /** Moves to [newPosition], which must be in the buffer. */
    fun position(newPosition: Int): LeBuffer {
        require(newPosition in 0..bytes.size) { "Position $newPosition is outside the ${bytes.size} bytes" }
        position = newPosition
        return this
    }

    /** The bytes after [position]. */
    fun remaining(): Int = bytes.size - position

    fun get(): Byte = take(1).let { bytes[it] }

    fun getShort(): Short = take(2).let { ((bytes[it].toInt() and 0xFF) or ((bytes[it + 1].toInt() and 0xFF) shl 8)).toShort() }

    fun getInt(): Int = take(4).let {
        (bytes[it].toInt() and 0xFF) or ((bytes[it + 1].toInt() and 0xFF) shl 8) or
            ((bytes[it + 2].toInt() and 0xFF) shl 16) or ((bytes[it + 3].toInt() and 0xFF) shl 24)
    }

    fun put(value: Byte): LeBuffer {
        bytes[take(1)] = value
        return this
    }

    fun putShort(value: Short): LeBuffer {
        val at = take(2)
        bytes[at] = value.toByte()
        bytes[at + 1] = (value.toInt() shr 8).toByte()
        return this
    }

    fun putInt(value: Int): LeBuffer {
        val at = take(4)
        for (i in 0 until 4) bytes[at + i] = (value shr (8 * i)).toByte()
        return this
    }

    fun putLong(value: Long): LeBuffer {
        val at = take(8)
        for (i in 0 until 8) bytes[at + i] = (value shr (8 * i)).toByte()
        return this
    }

    /** Reserves [count] bytes at [position] and moves past them. Past the end it throws, as `ByteBuffer` did. */
    private fun take(count: Int): Int {
        if (remaining() < count) throw IndexOutOfBoundsException("$count bytes wanted, ${remaining()} left")
        val at = position
        position += count
        return at
    }

    companion object {

        /** A buffer over [bytes], at their start. Writes go into [bytes]. */
        fun wrap(bytes: ByteArray): LeBuffer = LeBuffer(bytes, 0)

        /** A buffer of [size] zero bytes. */
        fun allocate(size: Int): LeBuffer = LeBuffer(ByteArray(size), 0)
    }
}
