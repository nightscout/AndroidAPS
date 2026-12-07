package app.aaps.plugins.source.sibionics

import app.aaps.core.data.model.CAL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SibionicsCalibrationAnchorTest {

    private class FakeOps : SibionicsGattClient.Ops {
        override fun connect(): Boolean = true
        override fun disconnect() = Unit
        override fun discoverServices(): Boolean = true
        override fun enableNotifications(): Boolean = true
        override fun write(bytes: ByteArray): Boolean = true
        override fun readBattery(): Boolean = true
        override fun close() = Unit
    }

    private class RecordingListener : SibionicsBleManager.Listener {
        val readings = mutableListOf<SibionicsBleManager.EmittedReading>()
        override fun onReadings(values: List<SibionicsBleManager.EmittedReading>) { readings += values }
        override fun onStatus(status: String) = Unit
        override fun onBattery(percent: Int?) = Unit
        override fun onError(message: String) = Unit
        override fun onDisconnected() = Unit
    }

    private class RecordingAnchors(private val anchors: List<SibionicsCalibrationAnchor>) : SibionicsCalibrationAnchorSource {
        val requestedStarts = mutableListOf<Long>()
        override fun anchors(sessionStartMs: Long): List<SibionicsCalibrationAnchor> {
            requestedStarts += sessionStartMs
            return anchors
        }
    }

    private val baseSeconds = 1_700_000_000L
    private val index = 5
    private val sessionStartMs = (baseSeconds - index * 60L) * 1000L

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

    private fun emitOne(
        selection: SibionicsAlgorithmSelection,
        anchors: SibionicsCalibrationAnchorSource,
    ): Pair<Float, RecordingAnchors?> {
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val record = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics_2_001")
        registry.saveAlgorithmSelection(record.sensorId, selection)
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
        val dir = File(System.getProperty("java.io.tmpdir"), "sibionics-anchor-" + System.nanoTime()).apply { mkdirs() }
        // The startup emission floor uses the injected clock: anchor it at the frame's own minute.
        val manager = SibionicsBleManager(record, registry, transport, listener, dir, anchors, post = { it.run() }, clock = { baseSeconds * 1000L })
        manager.start()
        transport.onEvent(SibionicsGattClient.Event.ConnectionState(transport.generation, 2))
        transport.onEvent(SibionicsGattClient.Event.Services(0))
        transport.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))
        transport.onEvent(SibionicsGattClient.Event.Packet(transport.generation, v120Frame(index, baseSeconds)))
        manager.stop()
        assertEquals(1, listener.readings.size)
        return listener.readings[0].glucoseMgdl to (anchors as? RecordingAnchors)
    }

    private inner class ChineseHarness(
        selection: SibionicsAlgorithmSelection,
        anchorSource: SibionicsCalibrationAnchorSource,
        savedStartMs: Long?,
    ) {
        private val prefs = FakePreferences()
        private val registry = SibionicsRegistry(prefs.prefs)
        val record = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:02", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics_2_002")
        val listener = RecordingListener()
        private val transport = SibionicsGattClient("SIBI:test", FakeOps(), object : SibionicsGattClient.Listener {
            override fun onConnected() = Unit
            override fun onServicesReady() = Unit
            override fun onPacket(bytes: ByteArray) = Unit
            override fun onWriteResult(ok: Boolean) = Unit
            override fun onBattery(percent: Int?) = Unit
            override fun onDisconnected(status: Int) = Unit
        })
        private val dir = File(System.getProperty("java.io.tmpdir"), "sibionics-anchor-batch-" + System.nanoTime()).apply { mkdirs() }
        private val manager: SibionicsBleManager

        init {
            registry.saveAlgorithmSelection(record.sensorId, selection)
            savedStartMs?.let { registry.saveStartTimeMs(record.sensorId, it) }
            manager = SibionicsBleManager(record, registry, transport, listener, dir, anchorSource, post = { it.run() }, clock = { baseSeconds * 1000L })
        }

        fun send(page: ByteArray) {
            manager.start()
            transport.onEvent(SibionicsGattClient.Event.ConnectionState(transport.generation, 2))
            transport.onEvent(SibionicsGattClient.Event.Services(0))
            transport.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))
            transport.onEvent(SibionicsGattClient.Event.Packet(transport.generation, page))
            manager.stop()
        }
    }

    private fun chineseHistoryPage(vararg indexes: Int): ByteArray {
        val raw = ByteArray(4 + indexes.size * 14 + 1)
        raw[0] = 0xAA.toByte()
        raw[1] = 0x55
        raw[2] = 0x09
        raw[3] = indexes.size.toByte()
        indexes.forEachIndexed { i, index ->
            val o = 4 + i * 14
            raw[o] = ((index shr 8) and 0xFF).toByte()
            raw[o + 1] = (index and 0xFF).toByte()
            raw[o + 6] = 0
            raw[o + 7] = 100 // 10.0 mmol/L
            raw[o + 11] = 10 // unreceived minutes: a history record, not live
        }
        raw[raw.size - 1] = SibionicsProtocol.checksum(raw, raw.size - 1)
        return raw
    }

    @Test
    fun aSessionWithoutStartDoesNotQueryAnchors() {
        val source = RecordingAnchors(listOf(SibionicsCalibrationAnchor(8f, 10f, sessionStartMs)))
        ChineseHarness(SibionicsAlgorithmSelection.STOCK_CALIBRATED, source, savedStartMs = null)
            .send(chineseHistoryPage(4))

        assertEquals(emptyList<Long>(), source.requestedStarts)
    }

    @Test
    fun anchorsAreQueriedOncePerBatch() {
        val source = RecordingAnchors(listOf(SibionicsCalibrationAnchor(8f, 10f, sessionStartMs)))
        ChineseHarness(SibionicsAlgorithmSelection.STOCK_CALIBRATED, source, savedStartMs = sessionStartMs)
            .send(chineseHistoryPage(4, 5, 6))

        assertEquals(listOf(sessionStartMs), source.requestedStarts)
    }

    @Test
    fun aCalibratedSelectionShiftsTheReadingWithAnAapsAnchor() {
        val anchor = SibionicsCalibrationAnchor(sensorMmol = 8f, referenceMmol = 10f, timestampMs = sessionStartMs + index * 60_000L)
        val (stock, _) = emitOne(SibionicsAlgorithmSelection.STOCK, RecordingAnchors(listOf(anchor)))
        val (calibrated, source) = emitOne(SibionicsAlgorithmSelection.STOCK_CALIBRATED, RecordingAnchors(listOf(anchor)))

        assertTrue("stock=$stock calibrated=$calibrated", calibrated > stock + 20f)
        assertEquals(listOf(sessionStartMs), source!!.requestedStarts)
    }

    @Test
    fun stockIgnoresTheAnchorsAndNeverQueriesThem() {
        val anchor = SibionicsCalibrationAnchor(sensorMmol = 8f, referenceMmol = 10f, timestampMs = sessionStartMs)
        val (baseline, _) = emitOne(SibionicsAlgorithmSelection.STOCK, SibionicsCalibrationAnchorSource.None)
        val (withAnchors, source) = emitOne(SibionicsAlgorithmSelection.STOCK, RecordingAnchors(listOf(anchor)))

        assertEquals(baseline, withAnchors, 0.001f)
        assertEquals(emptyList<Long>(), source!!.requestedStarts)
    }

    @Test
    fun aapsCalibrationsMapToMmolAnchorsNewestLast() {
        val cal = CAL(timestamp = 2_000L, fingerstickMgdl = 180.0, sensorMgdlAtPairing = 144.0)
        val older = CAL(timestamp = 1_000L, fingerstickMgdl = 90.0, sensorMgdlAtPairing = 72.0)
        val invalid = CAL(timestamp = 0L, fingerstickMgdl = 0.0, sensorMgdlAtPairing = 0.0)

        val anchors = SibionicsCalibrationAnchors.fromCalibrations(listOf(cal, invalid, older))

        assertEquals(listOf(1_000L, 2_000L), anchors.map { it.timestampMs })
        assertEquals(8f, anchors[1].sensorMmol, 0.001f)
        assertEquals(10f, anchors[1].referenceMmol, 0.001f)
    }
}
