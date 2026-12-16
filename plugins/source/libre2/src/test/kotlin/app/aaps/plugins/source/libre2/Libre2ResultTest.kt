package app.aaps.plugins.source.libre2

import app.aaps.plugins.source.libre2.nativelib.Libre2Result
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Libre2ResultTest {

    private fun bytes(historyCount: Int, pointsWritten: Int, state: ByteArray): ByteArray {
        val buffer = ByteBuffer.allocate(22 + pointsWritten * 6 + state.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(0)
        buffer.putInt(0xF0000001.toInt())
        buffer.putShort(1234)
        buffer.putShort(156)
        buffer.putShort(0)
        buffer.putShort((-150).toShort())
        buffer.putShort(0)
        buffer.putShort(2)
        buffer.putShort(historyCount.toShort())
        repeat(pointsWritten) {
            buffer.putShort((1200 + it).toShort())
            buffer.putShort(0)
            buffer.putShort((100 + it).toShort())
        }
        buffer.put(state)
        return buffer.array()
    }

    @Test
    fun parsesHeaderHistoryAndState() {
        val result = Libre2Result.parse(bytes(2, 2, byteArrayOf(9, 8, 7)))!!

        assertThat(result.status).isEqualTo(0)
        assertThat(result.start).isEqualTo(0xF0000001L)
        assertThat(result.minute).isEqualTo(1234)
        assertThat(result.glucose).isEqualTo(156)
        assertThat(result.rate).isEqualTo(-1.5)
        assertThat(result.trend).isEqualTo(2)
        assertThat(result.hasGlucose).isTrue()
        assertThat(result.history.map { it.minute to it.glucose }).containsExactly(1200 to 100, 1201 to 101).inOrder()
        assertThat(result.state).isEqualTo(byteArrayOf(9, 8, 7))
    }

    @Test
    fun rejectsShortOrMissingData() {
        assertThat(Libre2Result.parse(null)).isNull()
        assertThat(Libre2Result.parse(ByteArray(10))).isNull()
        assertThat(Libre2Result.parse(bytes(3, 1, ByteArray(0)))).isNull()
    }
}
