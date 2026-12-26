package app.aaps.plugins.source.sibionics

import app.aaps.core.data.model.TrendArrow
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SibionicsEmissionFloorTest {

    private class FakeOps : SibionicsGattClient.Ops {
        override fun connect(): Boolean = true
        override fun disconnect() = Unit
        override fun discoverServices(): Boolean = true
        override fun enableNotifications(): Boolean = true
        override fun write(bytes: ByteArray): Boolean = true
        override fun readBattery(): Boolean = true
        override fun close() = Unit
    }

    private open class RecordingListener : SibionicsBleManager.Listener {
        val readings = mutableListOf<SibionicsBleManager.EmittedReading>()
        override fun onReadings(values: List<SibionicsBleManager.EmittedReading>) { readings += values }
        override fun onStatus(status: String) = Unit
        override fun onBattery(percent: Int?) = Unit
        override fun onError(message: String) = Unit
        override fun onDisconnected() = Unit
    }

    private class CommittingListener(
        private val registry: SibionicsRegistry,
        private val sensorId: String,
    ) : RecordingListener() {
        override fun onReadings(readings: List<SibionicsBleManager.EmittedReading>) {
            super.onReadings(readings)
            registry.saveEmissionFloorMs(sensorId, readings.maxOf { it.sampleMs })
        }
    }

    private inner class Harness(
        registry: SibionicsRegistry,
        record: SibionicsRegistry.SensorRecord,
        dir: File,
        clockMs: Long,
        val listener: RecordingListener = RecordingListener(),
    ) {
        private val transport = SibionicsGattClient("SIBI:test", FakeOps(), object : SibionicsGattClient.Listener {
            override fun onConnected() = Unit
            override fun onServicesReady() = Unit
            override fun onPacket(bytes: ByteArray) = Unit
            override fun onWriteResult(ok: Boolean) = Unit
            override fun onBattery(percent: Int?) = Unit
            override fun onDisconnected(status: Int) = Unit
        })
        private val manager = SibionicsBleManager(record, registry, transport, listener, dir, post = { it.run() }, clock = { clockMs })

        fun connect() {
            manager.start()
            transport.onEvent(SibionicsGattClient.Event.ConnectionState(transport.generation, 2))
            transport.onEvent(SibionicsGattClient.Event.Services(0))
            transport.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))
        }

        fun send(index: Int, seconds: Long, rawGlucose: Int = 100) {
            transport.onEvent(SibionicsGattClient.Event.Packet(transport.generation, v120Frame(index, seconds, rawGlucose)))
        }

        fun stop() = manager.stop()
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

    @Test
    fun aRestartEmitsTheMinutesDeliveredWhileTheAppWasDeadWithoutDuplicates() {
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val record = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:03", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics_2_003")
        val dir = File(System.getProperty("java.io.tmpdir"), "sibionics-floor-" + System.nanoTime()).apply { mkdirs() }
        val baseSeconds = 1_700_000_000L

        val first = Harness(registry, record, dir, baseSeconds * 1000L, CommittingListener(registry, record.sensorId))
        first.connect()
        first.send(5, baseSeconds)
        assertEquals(listOf(5), first.listener.readings.map { it.index })

        val restarted = Harness(registry, record, dir, (baseSeconds + 240L) * 1000L)
        restarted.connect()
        restarted.send(5, baseSeconds)
        restarted.send(6, baseSeconds + 60L)
        restarted.send(7, baseSeconds + 120L)
        restarted.stop()

        assertEquals(listOf(6, 7), restarted.listener.readings.map { it.index })
    }

    @Test
    fun aCleanStopDoesNotBackfillTheOffPeriod() {
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val record = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:06", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics_2_006")
        val dir = File(System.getProperty("java.io.tmpdir"), "sibionics-toggle-" + System.nanoTime()).apply { mkdirs() }
        val baseSeconds = 1_700_000_000L

        val first = Harness(registry, record, dir, baseSeconds * 1000L, CommittingListener(registry, record.sensorId))
        first.connect()
        first.send(5, baseSeconds)
        first.stop()

        val reenabled = Harness(registry, record, dir, (baseSeconds + 240L) * 1000L)
        reenabled.connect()
        reenabled.send(6, baseSeconds + 60L)
        reenabled.send(7, baseSeconds + 120L)
        reenabled.send(8, baseSeconds + 180L)
        reenabled.send(9, baseSeconds + 240L)
        reenabled.stop()

        assertEquals(listOf(9), reenabled.listener.readings.map { it.index })
    }

    @Test
    fun aFutureFloorDoesNotBlockTheNextReading() {
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val record = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:07", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics_2_007")
        val dir = File(System.getProperty("java.io.tmpdir"), "sibionics-future-floor-" + System.nanoTime()).apply { mkdirs() }
        val baseSeconds = 1_700_000_000L
        registry.saveEmissionFloorMs(record.sensorId, (baseSeconds + 5L * 3600L) * 1000L)

        val harness = Harness(registry, record, dir, (baseSeconds + 60L) * 1000L)
        harness.connect()
        harness.send(5, baseSeconds + 60L)
        harness.stop()

        assertEquals(listOf(5), harness.listener.readings.map { it.index })
    }

    @Test
    fun aRateAcrossALongSilenceFallsBackToTheDeviceTrend() {
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val record = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:05", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics_2_005")
        val dir = File(System.getProperty("java.io.tmpdir"), "sibionics-rate-" + System.nanoTime()).apply { mkdirs() }
        val baseSeconds = 1_700_000_000L
        registry.saveEmissionFloorMs(record.sensorId, baseSeconds * 1000L)

        val harness = Harness(registry, record, dir, (baseSeconds + 600L) * 1000L)
        harness.connect()
        harness.send(5, baseSeconds, rawGlucose = 100)
        harness.send(6, baseSeconds + 600L, rawGlucose = 200)
        harness.stop()

        assertEquals(listOf(5, 6), harness.listener.readings.map { it.index })
        assertEquals(TrendArrow.FLAT, harness.listener.readings[1].trendArrow)
    }
}
