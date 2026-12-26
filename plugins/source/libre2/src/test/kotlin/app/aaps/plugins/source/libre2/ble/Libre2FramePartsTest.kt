package app.aaps.plugins.source.libre2.ble

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2FramePartsTest {

    private val dropped = mutableListOf<String>()
    private val parts = Libre2FrameParts { dropped += it }

    private val frame = ByteArray(Libre2FrameParts.FRAME_SIZE) { it.toByte() }
    private val first = frame.copyOfRange(0, 20)
    private val second = frame.copyOfRange(20, 38)
    private val last = frame.copyOfRange(38, 46)

    @Test
    fun theThreePartsGiveTheFrame() {
        assertThat(parts.add(first)).isNull()
        assertThat(parts.add(second)).isNull()
        assertThat(parts.add(last)).isEqualTo(frame)
        assertThat(dropped).isEmpty()
    }

    @Test
    fun aPartWithoutTheOnesBeforeItIsDropped() {
        assertThat(parts.add(second)).isNull()
        assertThat(parts.add(last)).isNull()
        parts.add(first)
        assertThat(parts.add(last)).isNull()
        assertThat(dropped).hasSize(3)
        // The first part is still there.
        parts.add(second)
        assertThat(parts.add(last)).isEqualTo(frame)
    }

    /** The end of a frame was lost: the next frame must not be mixed with it. */
    @Test
    fun aNewFirstPartStartsAgain() {
        parts.add(ByteArray(20) { 99 })
        parts.add(ByteArray(18) { 99 })
        parts.add(first)
        assertThat(parts.add(last)).isNull()
        parts.add(second)
        assertThat(parts.add(last)).isEqualTo(frame)
    }

    @Test
    fun theLastPartEndsTheFrame() {
        parts.add(first)
        parts.add(second)
        parts.add(last)
        assertThat(parts.add(last)).isNull()
        assertThat(parts.add(second)).isNull()
        assertThat(dropped).hasSize(2)
    }

    @Test
    fun aPartOfAnotherLengthIsDropped() {
        parts.add(first)
        assertThat(parts.add(ByteArray(5))).isNull()
        assertThat(dropped).hasSize(1)
        parts.add(second)
        assertThat(parts.add(last)).isEqualTo(frame)
    }
}
