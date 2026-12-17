package app.aaps.plugins.source.libre2.nativelib

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Parsed result of [Libre2Native.processScan] and [Libre2Native.processStream].
 *
 * Layout, little endian:
 * int32 status, uint32 start, uint16 minute, uint16 glucose, uint16 quality, int16 rateHundredths,
 * uint16 rateQuality, uint16 trend, uint16 historyCount, historyCount x (uint16 minute,
 * uint16 quality, uint16 glucose), then the new algorithm state.
 */
class Libre2Result(
    /** 0 = a normal result, 1 = only a first state was made (no glucose yet). */
    val status: Int,
    /** Sensor start in algorithm seconds. */
    val start: Long,
    /** Sensor minute of the current reading. */
    val minute: Int,
    /** mg/dL, 0 when there is no value. */
    val glucose: Int,
    val quality: Int,
    val rateHundredths: Int,
    val rateQuality: Int,
    /** 1 = falling fast, 2 = falling, 3 = flat, 4 = rising, 5 = rising fast, 0 = unknown. */
    val trend: Int,
    val history: List<HistoryPoint>,
    val state: ByteArray
) {

    class HistoryPoint(val minute: Int, val quality: Int, val glucose: Int) {

        val isValid: Boolean get() = quality == 0 && glucose != 0
    }

    val hasGlucose: Boolean get() = status == 0 && quality == 0 && glucose != 0

    /** mg/dL per minute, or null when the sensor gives no rate. */
    val rate: Double? get() = if (rateQuality == 0) rateHundredths / 100.0 else null

    companion object {

        private const val HEADER_SIZE = 22
        private const val POINT_SIZE = 6

        fun parse(bytes: ByteArray?): Libre2Result? {
            if (bytes == null || bytes.size < HEADER_SIZE) return null
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val status = buffer.int
            val start = buffer.int.toLong() and 0xffffffffL
            val minute = buffer.short.toInt() and 0xffff
            val glucose = buffer.short.toInt() and 0xffff
            val quality = buffer.short.toInt() and 0xffff
            val rate = buffer.short.toInt()
            val rateQuality = buffer.short.toInt() and 0xffff
            val trend = buffer.short.toInt() and 0xffff
            val count = buffer.short.toInt() and 0xffff
            if (buffer.remaining() < count * POINT_SIZE) return null
            val history = List(count) {
                val m = buffer.short.toInt() and 0xffff
                val q = buffer.short.toInt() and 0xffff
                val g = buffer.short.toInt() and 0xffff
                HistoryPoint(m, q, g)
            }
            val state = ByteArray(buffer.remaining()).also { buffer.get(it) }
            return Libre2Result(status, start, minute, glucose, quality, rate, rateQuality, trend, history, state)
        }
    }
}
