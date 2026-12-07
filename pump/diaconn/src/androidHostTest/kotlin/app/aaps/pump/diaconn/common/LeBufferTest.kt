package app.aaps.pump.diaconn.common

import app.aaps.pump.diaconn.pumplog.PumpLogUtil
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone
import kotlin.random.Random

/**
 * The driver read and wrote its packets with `java.nio.ByteBuffer` in little-endian order, and turned log times into
 * text with `SimpleDateFormat`. Both are JVM only. They are kept here as the reference for what replaced them.
 */
class LeBufferTest {

    @Test
    fun readsAsByteBufferInLittleEndianOrder() {
        val random = Random(42)
        repeat(200) {
            val bytes = random.nextBytes(20)
            val reference = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).apply { position(4) }
            val buffer = LeBuffer.wrap(bytes).position(4)
            assertThat(buffer.get()).isEqualTo(reference.get())
            assertThat(buffer.getShort()).isEqualTo(reference.getShort())
            assertThat(buffer.getInt()).isEqualTo(reference.getInt())
            assertThat(buffer.getShort()).isEqualTo(reference.getShort())
            assertThat(buffer.position()).isEqualTo(reference.position())
        }
    }

    @Test
    fun writesAsByteBufferInLittleEndianOrder() {
        val random = Random(7)
        repeat(200) {
            val byte = random.nextInt().toByte()
            val short = random.nextInt().toShort()
            val int = random.nextInt()
            val long = random.nextLong()
            val reference = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).put(byte).putShort(short).putInt(int).putLong(long)
            val buffer = LeBuffer.allocate(20).put(byte).putShort(short).putInt(int).putLong(long)
            assertThat(buffer.array()).isEqualTo(reference.array())
            assertThat(buffer.position()).isEqualTo(reference.position())
        }
    }

    @Test
    fun readingPastTheEndThrows() {
        val buffer = LeBuffer.wrap(ByteArray(3)).position(2)
        assertThrows(IndexOutOfBoundsException::class.java) { buffer.getShort() }
    }

    /** The old `getDttm`, kept as the reference: 4 bytes little-endian, seconds since 1970 written as UTC. */
    private fun referenceDttm(bytes: ByteArray): String {
        val pumpTime = String.format("%02x%02x%02x%02x", bytes[3], bytes[2], bytes[1], bytes[0]).toLong(16)
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(pumpTime * 1000))
    }

    @Test
    fun aLogTimeIsTheSameTextAsBefore() {
        val random = Random(2026)
        // A real G8 (2026-11-11) logged a stop at 18:55:12 local time as 10 ba f4 6a.
        val samples = listOf(byteArrayOf(0x10, 0xba.toByte(), 0xf4.toByte(), 0x6a)) +
            List(500) { random.nextBytes(4) } + listOf(ByteArray(4), ByteArray(4) { 0xFF.toByte() })
        for (bytes in samples) {
            val hex = bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') } + "00".repeat(8)
            assertThat(PumpLogUtil.getDttm(hex)).isEqualTo(referenceDttm(bytes))
            assertThat(PumpLogUtil.getDttm(LeBuffer.wrap(bytes))).isEqualTo(referenceDttm(bytes))
        }
        assertThat(PumpLogUtil.getDttm(samples.first().let { LeBuffer.wrap(it) })).isEqualTo("2026-11-11 18:55:12")
    }
}
