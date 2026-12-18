package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SibionicsBatteryFlowTest {

    private class FakeOps : SibionicsGattClient.Ops {
        val events = mutableListOf<String>()
        override fun connect(): Boolean = true
        override fun disconnect() = Unit
        override fun discoverServices(): Boolean = true
        override fun enableNotifications(): Boolean = true
        override fun write(bytes: ByteArray): Boolean = true
        override fun readBattery(): Boolean { events += "battery"; return true }
        override fun close() = Unit

        fun batteryReads(): Int = events.count { it == "battery" }
    }

    private class RecordingListener : SibionicsBleManager.Listener {
        val batteries = mutableListOf<Int>()
        override fun onReadings(readings: List<SibionicsBleManager.EmittedReading>) = Unit
        override fun onStatus(status: String) = Unit
        override fun onBattery(percent: Int?) { percent?.let { batteries += it } }
        override fun onError(message: String) = Unit
        override fun onDisconnected() = Unit
    }

    private class Fixture {
        var nowMs = BASE_SECONDS * 1000L
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val record = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics_2_001")
        val ops = FakeOps()
        val listener = RecordingListener()
        val transport = SibionicsGattClient("SIBI:test", ops, object : SibionicsGattClient.Listener {
            override fun onConnected() = Unit
            override fun onServicesReady() = Unit
            override fun onPacket(bytes: ByteArray) = Unit
            override fun onWriteResult(ok: Boolean) = Unit
            override fun onBattery(percent: Int?) = Unit
            override fun onDisconnected(status: Int) = Unit
        })
        val dir = File(System.getProperty("java.io.tmpdir"), "sibionics-battery-" + System.nanoTime()).apply { mkdirs() }
        val manager = SibionicsBleManager(record, registry, transport, listener, dir, post = { it.run() }, clock = { nowMs })

        init {
            manager.start()
            transport.onEvent(SibionicsGattClient.Event.ConnectionState(transport.generation, 2))
            transport.onEvent(SibionicsGattClient.Event.Services(0))
            transport.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))
        }

        fun live(index: Int) {
            nowMs = BASE_SECONDS * 1000L + index * 60_000L
            transport.onEvent(
                SibionicsGattClient.Event.Packet(
                    transport.generation,
                    v120Frame(index, BASE_SECONDS + index * 60L),
                ),
            )
        }

        fun battery(percent: Int?) {
            transport.onEvent(SibionicsGattClient.Event.Battery(transport.generation, percent))
        }
    }

    @Test
    fun aLiveReadingRequestsABatteryReadAndForwardsTheLevel() {
        val f = Fixture()
        f.live(5)
        assertEquals(1, f.ops.batteryReads())

        f.battery(61)

        assertEquals(listOf(61), f.listener.batteries)
        f.manager.stop()
    }

    @Test
    fun stabilizationStopsReadingAfterThreeCloseSamples() {
        val f = Fixture()
        f.live(5); f.battery(60)
        f.live(6); f.battery(61)
        f.live(7); f.battery(60)
        assertEquals(3, f.ops.batteryReads())

        f.live(8)
        assertEquals(3, f.ops.batteryReads())
        assertEquals(listOf(60, 61, 60), f.listener.batteries)
        f.manager.stop()
    }

    @Test
    fun aFailedReadKeepsTheLastKnownLevel() {
        val f = Fixture()
        f.live(5); f.battery(58)
        f.live(6); f.battery(null)
        f.live(7); f.battery(59)

        assertEquals(listOf(58, 59), f.listener.batteries)
        f.manager.stop()
    }

    private companion object {
        const val BASE_SECONDS = 1_700_000_000L
    }
}

private fun v120Frame(index: Int, seconds: Long, rawGlucose: Int = 100): ByteArray {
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
