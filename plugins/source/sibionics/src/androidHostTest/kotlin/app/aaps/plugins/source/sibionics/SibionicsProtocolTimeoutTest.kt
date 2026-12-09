package app.aaps.plugins.source.sibionics

import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration

/**
 * Stage timeouts, the Chinese poll loop and the unrequested-page counter are timer-driven, so
 * they need a real (Robolectric) main looper to advance instead of the stubbed one the plain
 * host tests get.
 */
@RunWith(RobolectricTestRunner::class)
class SibionicsProtocolTimeoutTest {

    private class FakeOps : SibionicsGattClient.Ops {
        val writes = mutableListOf<ByteArray>()
        var connects = 0
        var closes = 0
        override fun connect(): Boolean { connects++; return true }
        override fun disconnect() = Unit
        override fun discoverServices(): Boolean = true
        override fun enableNotifications(): Boolean = true
        override fun write(bytes: ByteArray): Boolean { writes += bytes.copyOf(); return true }
        override fun readBattery(): Boolean = true
        override fun close() { closes++ }
    }

    private class RecordingListener : SibionicsBleManager.Listener {
        val statuses = mutableListOf<String>()
        override fun onReadings(readings: List<SibionicsBleManager.EmittedReading>) = Unit
        override fun onStatus(status: String) { statuses += status }
        override fun onBattery(percent: Int?) = Unit
        override fun onError(message: String) = Unit
        override fun onDisconnected() = Unit
    }

    private class Fixture(variant: SibionicsConstants.Variant, protocolMode: SibionicsConstants.ProtocolMode?) {
        var nowMs = BASE_SECONDS * 1000L
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val record: SibionicsRegistry.SensorRecord
        val ops = FakeOps()
        val listener = RecordingListener()
        val transport: SibionicsGattClient
        val dir = File(System.getProperty("java.io.tmpdir"), "sibionics-timeout-" + System.nanoTime()).apply { mkdirs() }
        val manager: SibionicsBleManager

        init {
            record = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:02", null, variant, "Sibionics_test_001")
            protocolMode?.let { registry.saveProtocolMode(record.sensorId, it) }
            transport = SibionicsGattClient(record.sensorId, ops, object : SibionicsGattClient.Listener {
                override fun onConnected() = Unit
                override fun onServicesReady() = Unit
                override fun onPacket(bytes: ByteArray) = Unit
                override fun onWriteResult(ok: Boolean) = Unit
                override fun onBattery(percent: Int?) = Unit
                override fun onDisconnected(status: Int) = Unit
            })
            manager = SibionicsBleManager(
                record,
                registry,
                transport,
                listener,
                dir,
                post = { it.run() },
                clock = { nowMs },
            )
            manager.start()
        }

        val sensorId: String
            get() = record.sensorId

        fun ready() {
            transport.onEvent(SibionicsGattClient.Event.ConnectionState(transport.generation, 2))
            transport.onEvent(SibionicsGattClient.Event.Services(0))
            transport.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))
        }

        fun packet(bytes: ByteArray) {
            transport.onEvent(SibionicsGattClient.Event.Packet(transport.generation, bytes))
        }

        fun page(index: Int, seconds: Long = nowMs / 1000) = packet(v120PageFrame(index, seconds))

        fun handshake(code: Int) = packet(v120HandshakeFrame(code))

        fun ack() {
            transport.onEvent(SibionicsGattClient.Event.WriteResult(transport.generation, 0))
        }

        fun disconnect() {
            transport.onEvent(SibionicsGattClient.Event.ConnectionState(transport.generation, 0))
        }

        fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    @Test
    fun anUnansweredAuthWalksTheVariantKeyGroups() {
        val f = Fixture(SibionicsConstants.Variant.EU, SibionicsConstants.ProtocolMode.V120)
        f.ready()
        f.ack()
        assertEquals(1, f.ops.writes.size)
        assertEquals(26, f.ops.writes[0].size)

        f.idle(SibionicsBleManager.AUTH_TIMEOUT_MS + 1)

        assertEquals(2, f.ops.writes.size)
        assertFalse(f.ops.writes[0].contentEquals(f.ops.writes[1]))
    }

    @Test
    fun anUnansweredChineseProbeFallsBackToV120() {
        val f = Fixture(SibionicsConstants.Variant.EU, null)
        f.ready()
        f.ack()
        assertEquals(1, f.ops.writes.size)
        assertEquals(0xAA.toByte(), f.ops.writes[0][0])

        f.idle(SibionicsBleManager.CHINESE_PROBE_TIMEOUT_MS + 1)

        assertEquals(2, f.ops.writes.size)
        assertEquals(26, f.ops.writes[1].size)
        assertEquals(SibionicsConstants.ProtocolMode.V120, f.registry.loadProtocolMode(f.sensorId))
    }

    @Test
    fun aSilentStreamingLinkReconnects() {
        val f = Fixture(SibionicsConstants.Variant.EU, SibionicsConstants.ProtocolMode.V120)
        f.ready()
        f.ack()
        f.handshake(DATA_REQUESTED)
        f.ack()
        f.page(index = 5)
        assertEquals(1, f.ops.connects)

        f.nowMs += SibionicsBleManager.STREAMING_TIMEOUT_MS + 60_000
        f.idle(SibionicsBleManager.STREAMING_TIMEOUT_MS + 1)

        assertEquals(1, f.ops.closes)
        f.idle(SibionicsBleManager.RECONNECT_DELAY_MS + 1)
        assertEquals(2, f.ops.connects)
    }

    @Test
    fun repeatedFailedReconnectsBackOffExponentially() {
        val f = Fixture(SibionicsConstants.Variant.EU, SibionicsConstants.ProtocolMode.V120)
        f.ready()
        assertEquals(1, f.ops.connects)

        f.disconnect()
        f.idle(SibionicsBleManager.RECONNECT_DELAY_MS + 1)
        assertEquals(2, f.ops.connects)

        f.disconnect()
        f.idle(SibionicsBleManager.RECONNECT_DELAY_MS + 1)
        assertEquals(2, f.ops.connects)
        f.idle(SibionicsBleManager.RECONNECT_DELAY_MS + 1)
        assertEquals(3, f.ops.connects)
    }

    @Test
    fun chineseStreamingPollsTheSensorEveryMinute() {
        val f = Fixture(SibionicsConstants.Variant.CHINESE, SibionicsConstants.ProtocolMode.CHINESE)
        f.ready()
        f.ack()
        assertEquals(1, f.ops.writes.size)

        f.packet(chineseDataFrame(index = 3))
        f.transport.onEvent(SibionicsGattClient.Event.Battery(f.transport.generation, 60))
        assertEquals(1, f.ops.writes.size)

        f.idle(SibionicsBleManager.CHINESE_POLL_INTERVAL_MS + 1)

        assertEquals(2, f.ops.writes.size)
    }

    @Test
    fun aPageAheadOfTheCursorIsReRequestedAndEventuallyRehydrates() {
        val f = Fixture(SibionicsConstants.Variant.EU, SibionicsConstants.ProtocolMode.V120)
        f.ready()
        f.ack()
        f.handshake(DATA_REQUESTED)
        f.ack()
        f.page(index = 10)
        assertEquals(11, f.registry.loadLastIndex(f.sensorId))

        repeat(8) { i ->
            f.page(index = 40 + i)
            if (i < 7) {
                f.idle(SibionicsBleManager.BACKLOG_RECONNECT_DELAY_MS + 1)
                f.ready()
                f.ack()
                f.handshake(DATA_REQUESTED)
                f.ack()
            }
        }

        assertEquals(1, f.registry.loadLastIndex(f.sensorId))
        assertTrue(f.listener.statuses.any { it.startsWith("rehydrate-from-1") })
    }

    private companion object {
        const val BASE_SECONDS = 1_700_000_000L
        const val DATA_REQUESTED = 0x03
    }
}

private fun v120PageFrame(index: Int, seconds: Long, rawGlucose: Int = 100): ByteArray {
    val plain = ByteArray(18)
    plain[0] = 17
    plain[1] = 0x08
    plain[2] = 1
    plain[3] = (index and 0xFF).toByte()
    plain[4] = ((index shr 8) and 0xFF).toByte()
    for (i in 0..3) plain[5 + i] = (seconds shr (8 * i)).toByte()
    plain[13] = (rawGlucose and 0xFF).toByte()
    plain[14] = ((rawGlucose shr 8) and 0xFF).toByte()
    plain[15] = 0x20
    plain[17] = SibionicsProtocol.checksum(plain, 17)
    return SibionicsProtocol.encrypt(plain)
}

private fun v120HandshakeFrame(code: Int): ByteArray {
    val plain = ByteArray(5)
    plain[0] = 4
    plain[1] = code.toByte()
    plain[4] = SibionicsProtocol.checksum(plain, 4)
    return SibionicsProtocol.encrypt(plain)
}

private fun chineseDataFrame(index: Int, rawGlucose: Int = 100): ByteArray {
    val frame = ByteArray(19)
    frame[0] = 0xAA.toByte()
    frame[1] = 0x55.toByte()
    frame[2] = 0x09
    frame[3] = 1
    fun put(offset: Int, value: Int) {
        frame[offset] = ((value shr 8) and 0xFF).toByte()
        frame[offset + 1] = (value and 0xFF).toByte()
    }
    put(4, index)
    put(6, 250)
    put(8, 500)
    put(10, rawGlucose)
    put(12, 0)
    put(14, 0)
    put(16, 0)
    frame[18] = SibionicsProtocol.checksum(frame, 18)
    return frame
}
