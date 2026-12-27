package app.aaps.plugins.source.libre2.ble

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class Libre2FramePartsTest {

    private val dropped = mutableListOf<String>()
    private val parts = Libre2FrameParts { dropped += it }

    private val frame = ByteArray(Libre2FrameParts.FRAME_SIZE) { it.toByte() }
    private val first = frame.copyOfRange(0, 20)
    private val second = frame.copyOfRange(20, 38)
    private val last = frame.copyOfRange(38, 46)

    @Test
    fun theThreePartsGiveTheFrame() {
        assertNull(parts.add(first))
        assertNull(parts.add(second))
        assertContentEquals(frame, parts.add(last))
        assertEquals(emptyList(), dropped)
    }

    @Test
    fun aPartWithoutTheOnesBeforeItIsDropped() {
        assertNull(parts.add(second))
        assertNull(parts.add(last))
        parts.add(first)
        assertNull(parts.add(last))
        assertEquals(3, dropped.size)
        // The first part is still there.
        parts.add(second)
        assertContentEquals(frame, parts.add(last))
    }

    /** The end of a frame was lost: the next frame must not be mixed with it. */
    @Test
    fun aNewFirstPartStartsAgain() {
        parts.add(ByteArray(20) { 99 })
        parts.add(ByteArray(18) { 99 })
        parts.add(first)
        assertNull(parts.add(last))
        parts.add(second)
        assertContentEquals(frame, parts.add(last))
    }

    @Test
    fun theLastPartEndsTheFrame() {
        parts.add(first)
        parts.add(second)
        parts.add(last)
        assertNull(parts.add(last))
        assertNull(parts.add(second))
        assertEquals(2, dropped.size)
    }

    @Test
    fun aPartOfAnotherLengthIsDropped() {
        parts.add(first)
        assertNull(parts.add(ByteArray(5)))
        assertEquals(1, dropped.size)
        parts.add(second)
        assertContentEquals(frame, parts.add(last))
    }
}
