package app.aaps.plugins.dexcomg7.driver

/** Writes and reads the numbers of a packet one after the other, the lowest byte first, as the sensor does. */
internal class LittleEndianBytes(private val bytes: ByteArray) {

    private var position = 0

    val int: Int get() = read(4)

    fun get(): Byte = bytes[position++]

    fun put(value: Byte) = write(value.toInt(), 1)
    fun putShort(value: Short) = write(value.toInt(), 2)
    fun putInt(value: Int) = write(value, 4)

    fun array(): ByteArray = bytes

    private fun write(value: Int, size: Int) = repeat(size) { bytes[position++] = (value shr (8 * it)).toByte() }

    private fun read(size: Int): Int = (0 until size).fold(0) { sum, i -> sum or ((bytes[position++].toInt() and 0xFF) shl (8 * i)) }
}
