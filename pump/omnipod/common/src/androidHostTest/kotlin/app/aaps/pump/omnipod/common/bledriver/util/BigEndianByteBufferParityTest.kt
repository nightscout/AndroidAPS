package app.aaps.pump.omnipod.common.bledriver.util

import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import kotlin.random.Random

/**
 * [BigEndianByteBuffer] took the place of `java.nio.ByteBuffer` in the pod code. Random calls on both must give the
 * same values, the same exceptions (whether one is thrown, not its type), the same position and limit and the same
 * bytes.
 */
class BigEndianByteBufferParityTest {

    private class Pair(val java: ByteBuffer, val javaArray: ByteArray, val common: BigEndianByteBuffer, val commonArray: ByteArray)

    @Test
    fun `random calls give the same result as java nio`() {
        val random = Random(20261218)
        repeat(2000) { round ->
            val pair = newPair(random)
            val log = StringBuilder("round $round:")
            repeat(40) {
                val step = random.nextInt(16)
                log.append(" $step")
                // Both take their arguments from the same seed
                val seed = random.nextLong()
                val javaResult = runCatching { javaStep(step, pair.java, seed) }
                val commonResult = runCatching { commonStep(step, pair.common, seed) }
                assertWithMessage("$log throws").that(commonResult.isFailure).isEqualTo(javaResult.isFailure)
                if (javaResult.isSuccess) assertWithMessage("$log value").that(commonResult.getOrNull()).isEqualTo(javaResult.getOrNull())
                assertWithMessage("$log position").that(pair.common.position()).isEqualTo(pair.java.position())
                assertWithMessage("$log limit").that(pair.common.limit()).isEqualTo(pair.java.limit())
                assertWithMessage("$log remaining").that(pair.common.remaining()).isEqualTo(pair.java.remaining())
                assertWithMessage("$log bytes").that(pair.commonArray).isEqualTo(pair.javaArray)
                assertWithMessage("$log array").that(pair.common.array()).isEqualTo(pair.java.array())
            }
        }
    }

    private fun newPair(random: Random): Pair {
        val size = random.nextInt(0, 24)
        return when (random.nextInt(3)) {
            0    -> {
                val java = ByteBuffer.allocate(size)
                val common = BigEndianByteBuffer.allocate(size)
                Pair(java, java.array(), common, common.array())
            }

            1    -> {
                val start = random.nextBytes(size)
                val javaArray = start.copyOf()
                val commonArray = start.copyOf()
                Pair(ByteBuffer.wrap(javaArray), javaArray, BigEndianByteBuffer.wrap(commonArray), commonArray)
            }

            else -> {
                val start = random.nextBytes(size)
                val offset = random.nextInt(0, size + 1)
                val length = random.nextInt(0, size - offset + 1)
                val javaArray = start.copyOf()
                val commonArray = start.copyOf()
                Pair(ByteBuffer.wrap(javaArray, offset, length), javaArray, BigEndianByteBuffer.wrap(commonArray, offset, length), commonArray)
            }
        }
    }

    private fun javaStep(step: Int, buffer: ByteBuffer, seed: Long): Any? {
        val random = Random(seed)
        return when (step) {
            0    -> buffer.put(random.nextInt().toByte()).let { null }
            1    -> buffer.put(random.nextBytes(random.nextInt(0, 10))).let { null }
            2    -> buffer.putShort(random.nextInt().toShort()).let { null }
            3    -> buffer.putInt(random.nextInt()).let { null }
            4    -> buffer.putLong(random.nextLong()).let { null }
            5    -> buffer.get()
            6    -> ByteArray(random.nextInt(0, 10)).also { buffer.get(it) }.toList()
            7    -> {
                val destination = ByteArray(random.nextInt(0, 10))
                buffer.get(destination, random.nextInt(-1, 11), random.nextInt(-1, 11))
                destination.toList()
            }

            8    -> buffer.short
            9    -> buffer.int
            10   -> buffer.long
            11   -> buffer.position(random.nextInt(-2, buffer.limit() + 3)).let { null }
            12   -> buffer.flip().let { null }
            13   -> buffer.position()
            14   -> buffer.remaining()
            else -> buffer.limit()
        }
    }

    private fun commonStep(step: Int, buffer: BigEndianByteBuffer, seed: Long): Any? {
        val random = Random(seed)
        return when (step) {
            0    -> buffer.put(random.nextInt().toByte()).let { null }
            1    -> buffer.put(random.nextBytes(random.nextInt(0, 10))).let { null }
            2    -> buffer.putShort(random.nextInt().toShort()).let { null }
            3    -> buffer.putInt(random.nextInt()).let { null }
            4    -> buffer.putLong(random.nextLong()).let { null }
            5    -> buffer.get()
            6    -> ByteArray(random.nextInt(0, 10)).also { buffer.get(it) }.toList()
            7    -> {
                val destination = ByteArray(random.nextInt(0, 10))
                buffer.get(destination, random.nextInt(-1, 11), random.nextInt(-1, 11))
                destination.toList()
            }

            8    -> buffer.getShort()
            9    -> buffer.getInt()
            10   -> buffer.getLong()
            11   -> buffer.position(random.nextInt(-2, buffer.limit() + 3)).let { null }
            12   -> buffer.flip().let { null }
            13   -> buffer.position()
            14   -> buffer.remaining()
            else -> buffer.limit()
        }
    }
}
