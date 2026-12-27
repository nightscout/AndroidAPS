package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SibionicsRestoreRebuildTest {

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
        val statuses = mutableListOf<String>()
        override fun onReadings(readings: List<SibionicsBleManager.EmittedReading>) = Unit
        override fun onStatus(status: String) { statuses += status }
        override fun onBattery(percent: Int?) = Unit
        override fun onError(message: String) = Unit
        override fun onDisconnected() = Unit
    }

    private class Fixture(journalIndices: IntRange, nextIndex: Int) {
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val record = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics_2_001")
        val dir = File(System.getProperty("java.io.tmpdir"), "sibionics-rebuild-" + System.nanoTime()).apply { mkdirs() }
        val listener = RecordingListener()
        val ops = FakeOps()
        val transport = SibionicsGattClient("SIBI:test", ops, object : SibionicsGattClient.Listener {
            override fun onConnected() = Unit
            override fun onServicesReady() = Unit
            override fun onPacket(bytes: ByteArray) = Unit
            override fun onWriteResult(ok: Boolean) = Unit
            override fun onBattery(percent: Int?) = Unit
            override fun onDisconnected(status: Int) = Unit
        })

        init {
            registry.saveStartTimeMs(record.sensorId, BASE_MS)
            registry.saveAlgorithmCheckpoint(record.sensorId, nextIndex, byteArrayOf(9, 9, 9))
            val journal = SibionicsSampleJournal(
                File(dir, "sibionics-managed/${SibionicsJournalPath.directoryFor(record.sensorId)}/source-samples-v1.bin"),
            )
            journal.appendAll(journalIndices.map {
                SibionicsSourceSample(
                    index = it,
                    timestampMs = BASE_MS + it * 60_000L,
                    rawMmol = 7.5f + it * 0.1f,
                    temperatureC = 25f,
                    impedance = 500f,
                    variantId = record.variant.ordinal,
                )
            })
        }

        val manager = SibionicsBleManager(record, registry, transport, listener, dir, post = { it.run() })
    }

    @Test
    fun anUnreadableCheckpointWithAContiguousJournalIsRebuiltNotReset() {
        val f = Fixture(1..5, nextIndex = 6)

        assertTrue("statuses=" + f.listener.statuses, f.listener.statuses.contains("restore-failed-rebuilding-5"))
        assertTrue("statuses=" + f.listener.statuses, f.listener.statuses.contains("rebuilt-5"))
        assertEquals(6, f.registry.loadLastIndex(f.record.sensorId))

        val sensitivity = f.registry.loadAlgorithmSensitivityOverride(f.record.sensorId)
            ?: SibionicsSensitivity.sensitivityFor(f.record.shortCode, f.record.variant, f.registry.loadProbeCode(f.record.sensorId))
        val restored = SibionicsAlgorithmContext(f.record.sensorId).also {
            it.configure(f.record.shortCode, sensitivity, f.record.variant, SibionicsAlgorithmSelection.STOCK)
        }
        assertTrue("rebuilt checkpoint must be restorable", restored.restore(f.registry.loadAlgorithmState(f.record.sensorId)))
        f.manager.stop()
    }

    @Test
    fun aJournalFromAnotherSessionIsNotMixedAndTheCursorResets() {
        val f = Fixture(10..14, nextIndex = 6)

        assertTrue("statuses=" + f.listener.statuses, f.listener.statuses.contains("restore-failed-reset"))
        assertEquals(0, f.registry.loadLastIndex(f.record.sensorId))
        assertNull(f.registry.loadAlgorithmState(f.record.sensorId))
        f.manager.stop()
    }

    private companion object {
        const val BASE_MS = 1_700_000_000_000L
    }
}
