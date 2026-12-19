package app.aaps.pump.omnipod.common.bledriver.util

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BigEndianByteBufferTest {

    @Test
    fun numbersAreWrittenWithTheHighByteFirst() {
        val bytes = BigEndianByteBuffer.allocate(15)
            .put(0x01)
            .putShort(0x0203)
            .putInt(0x04050607)
            .putLong(0x08090A0B0C0D0E0FL)
            .array()
        assertContentEquals(ByteArray(15) { (it + 1).toByte() }, bytes)
    }

    @Test
    fun numbersAreReadWithTheirSign() {
        val buffer = BigEndianByteBuffer.wrap(byteArrayOf(0x80.toByte(), 0x01, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFE.toByte()))
        assertEquals((-32767).toShort(), buffer.getShort())
        assertEquals(-2, buffer.getInt())
        assertEquals(0, buffer.remaining())
    }

    @Test
    fun aWrappedPartStartsAtItsOffsetAndEndsAfterItsLength() {
        val array = byteArrayOf(9, 0x12, 0x34, 9)
        val buffer = BigEndianByteBuffer.wrap(array, 1, 2)
        assertEquals(1, buffer.position())
        assertEquals(3, buffer.limit())
        assertEquals(0x1234.toShort(), buffer.getShort())
        assertFailsWith<IndexOutOfBoundsException> { buffer.get() }
        assertContentEquals(array, buffer.array())
    }

    @Test
    fun aWritePastTheLimitThrowsAndChangesNothing() {
        val buffer = BigEndianByteBuffer.allocate(3).put(7)
        assertFailsWith<IndexOutOfBoundsException> { buffer.putInt(1) }
        assertFailsWith<IndexOutOfBoundsException> { buffer.put(byteArrayOf(1, 2, 3)) }
        assertEquals(1, buffer.position())
        assertContentEquals(byteArrayOf(7, 0, 0), buffer.array())
    }

    @Test
    fun flipReadsBackWhatWasWritten() {
        val buffer = BigEndianByteBuffer.allocate(8).put(byteArrayOf(1, 2, 3))
        val written = ByteArray(buffer.position())
        buffer.flip()
        buffer.get(written)
        assertContentEquals(byteArrayOf(1, 2, 3), written)
        assertEquals(0, buffer.remaining())
    }

    @Test
    fun aReadIntoAPartOfAnArrayKeepsTheRest() {
        val buffer = BigEndianByteBuffer.wrap(byteArrayOf(5, 6))
        val destination = byteArrayOf(1, 1, 1, 1)
        buffer.get(destination, 1, 2)
        assertContentEquals(byteArrayOf(1, 5, 6, 1), destination)
        assertFailsWith<IndexOutOfBoundsException> { buffer.get(destination, 3, 2) }
    }
}
