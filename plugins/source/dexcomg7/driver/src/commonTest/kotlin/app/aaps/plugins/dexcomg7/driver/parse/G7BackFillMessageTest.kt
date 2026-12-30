package app.aaps.plugins.dexcomg7.driver.parse

import app.aaps.plugins.dexcomg7.driver.LittleEndianBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class G7BackFillMessageTest {

    @Test
    fun backFillTx_layout() {
        val packet = G7BackFillTx.build(100, 400)
        assertEquals(9, packet.size)
        assertEquals(G7BackFillTx.OPCODE, packet[0])
        val buf = LittleEndianBytes(packet)
        buf.get()
        assertEquals(100, buf.int)
        assertEquals(400, buf.int)
    }

    @Test
    fun backFillStream_decodesG7Record() {
        val currentDex = 10_000
        val nowMs = 1_700_000_000_000L
        val dexTime = 9_700 // 300s ago
        val record = LittleEndianBytes(ByteArray(9))
        record.putInt(dexTime)
        record.putShort(120) // glucose
        record.put(0x06) // Ok
        record.put(0x00) // extra
        record.put(0x00) // trend
        val stream = G7BackFillStream()
        stream.pushG7(record.array())
        val samples = stream.decode(currentDexTimeSeconds = currentDex, nowMs = nowMs)
        assertEquals(1, samples.size)
        assertEquals(120.0, samples[0].mgdl)
        assertEquals(nowMs - 300_000L, samples[0].timestampMs)
    }

    @Test
    fun backFillStream_skipsWarmingUp() {
        val record = LittleEndianBytes(ByteArray(9))
        record.putInt(100)
        record.putShort(90)
        record.put(0x02) // WarmingUp
        record.put(0x00)
        record.put(0x00)
        val stream = G7BackFillStream()
        stream.pushG7(record.array())
        assertTrue(stream.decode(currentDexTimeSeconds = 200, nowMs = 1_000_000L).isEmpty())
    }

    @Test
    fun `a display-only backfill record is skipped`() {
        val record = LittleEndianBytes(ByteArray(9))
        record.putInt(9_700)
        record.putShort(120)
        record.put(0x06) // Ok
        record.put(G7GlucoseParser.DISPLAY_ONLY_FLAG.toByte())
        record.put(0x00)
        val stream = G7BackFillStream()
        stream.pushG7(record.array())
        assertTrue(stream.decode(currentDexTimeSeconds = 10_000, nowMs = 1_700_000_000_000L).isEmpty())
    }

    @Test
    fun backFillControlRx_ack() {
        assertTrue(G7BackFillControlRx.isAck(byteArrayOf(0x59, 0x00)))
        assertFalse(G7BackFillControlRx.isAck(byteArrayOf(0x4e)))
    }
}
