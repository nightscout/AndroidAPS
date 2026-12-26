package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SibionicsJournalBackfillTest {

    private class FakeOps : SibionicsGattClient.Ops {
        var connects = 0
        val writes = mutableListOf<ByteArray>()
        override fun connect(): Boolean {
            connects++
            return true
        }

        override fun disconnect() = Unit
        override fun discoverServices(): Boolean = true
        override fun enableNotifications(): Boolean = true
        override fun write(bytes: ByteArray): Boolean {
            writes += bytes
            return true
        }

        override fun readBattery(): Boolean = true
        override fun close() = Unit
    }

    private class RecordingListener : SibionicsBleManager.Listener {
        val readings = mutableListOf<SibionicsBleManager.EmittedReading>()
        val statuses = mutableListOf<String>()
        override fun onReadings(readings: List<SibionicsBleManager.EmittedReading>) {
            this.readings += readings
        }

        override fun onStatus(status: String) {
            statuses += status
        }

        override fun onBattery(percent: Int?) = Unit
        override fun onError(message: String) = Unit
        override fun onDisconnected() = Unit
    }

    private class Fixture(cursor: Int, vararg seeded: IntRange) {
        var nowMs = START_MS + 60 * SibionicsConstants.READING_INTERVAL_MS
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val record = registry.addSensorAndStart(
            null,
            "AA:BB:CC:DD:EE:01",
            null,
            SibionicsConstants.Variant.SIBIONICS2,
            "Sibionics_2_001",
        )
        val filesDir = File(System.getProperty("java.io.tmpdir"), "sibionics-backfill-" + System.nanoTime()).apply { mkdirs() }
        val ops = FakeOps()
        val listener = RecordingListener()
        val transport = SibionicsGattClient("SIBI:test", ops, object : SibionicsGattClient.Listener {
            override fun onConnected() = Unit
            override fun onServicesReady() = Unit
            override fun onPacket(bytes: ByteArray) = Unit
            override fun onWriteResult(ok: Boolean) = Unit
            override fun onBattery(percent: Int?) = Unit
            override fun onDisconnected(status: Int) = Unit
        }, scheduler = { _, block -> block() })
        val manager: SibionicsBleManager

        init {
            registry.saveStartTimeMs(record.sensorId, START_MS)
            registry.saveLastIndex(record.sensorId, cursor)
            seeded.forEach(::seed)
            manager = SibionicsBleManager(
                record,
                registry,
                transport,
                listener,
                filesDir,
                post = { it.run() },
                clock = { nowMs },
            )
            manager.start()
        }

        private fun journalFile(): File =
            File(filesDir, "sibionics-managed/${SibionicsJournalPath.directoryFor(record.sensorId)}/source-samples-v1.bin")

        fun seed(indices: IntRange) {
            val journal = SibionicsSampleJournal(journalFile())
            indices.forEach { index ->
                journal.append(
                    SibionicsSourceSample(
                        index = index,
                        timestampMs = START_MS + index * SibionicsConstants.READING_INTERVAL_MS,
                        rawMmol = 5.5f,
                        temperatureC = 34f,
                        impedance = 0f,
                        variantId = SibionicsConstants.Variant.SIBIONICS2.ordinal,
                    ),
                )
            }
        }

        fun journalledIndices(): Set<Int> = SibionicsSampleJournal(journalFile()).snapshot().map { it.index }.toSet()

        fun ready() {
            transport.onEvent(SibionicsGattClient.Event.ConnectionState(transport.generation, 2))
            transport.onEvent(SibionicsGattClient.Event.Services(0))
            transport.onEvent(SibionicsGattClient.Event.NotificationsEnabled(0))
        }

        fun page(baseIndex: Int, count: Int) {
            transport.onEvent(
                SibionicsGattClient.Event.Packet(
                    transport.generation,
                    v120Page(baseIndex, START_MS / 1000 + baseIndex * 60L, count),
                ),
            )
        }

        fun live(index: Int) {
            transport.onEvent(
                SibionicsGattClient.Event.Packet(
                    transport.generation,
                    v120Page(index, nowMs / 1000, 1),
                ),
            )
        }

        val sensorId: String
            get() = record.sensorId
    }

    @Test
    fun aJournalGapIsFetchedFromTheSensorAndLiveSamplesKeepFlowing() {
        val f = Fixture(26, 1..10, 20..25)
        // The manager was constructed above with lastIndex=26 and no checkpoint, so the gap is
        // discovered at once.
        assertEquals(26, f.registry.loadLastIndex(f.sensorId))
        assertTrue(f.listener.statuses.contains("restore-failed-backfill-11"))

        f.ready()
        assertEquals(11, f.manager.nextDataRequestIndex())
        assertEquals(26, f.manager.nextDataRequestIndex())

        f.page(baseIndex = 11, count = 4)

        assertEquals((1..14).toSet() + (20..25).toSet(), f.journalledIndices())
        assertTrue(f.listener.readings.isEmpty())
        assertEquals(15, f.manager.nextDataRequestIndex())

        val connectionsBefore = f.ops.connects
        f.live(index = 60)

        assertEquals(listOf(60), f.listener.readings.map { it.index })
        assertEquals(connectionsBefore + 1, f.ops.connects)
        f.manager.stop()
    }

    @Test
    fun theRebuildRunsOnceTheJournalCoversTheCursor() {
        val f = Fixture(26, 1..10, 20..25)
        assertTrue(f.listener.statuses.contains("restore-failed-backfill-11"))

        f.ready()
        f.page(baseIndex = 11, count = 15)

        assertTrue(f.listener.statuses.contains("journal-backfill-complete-25"))
        assertTrue(f.listener.statuses.any { it.startsWith("rebuilt-") })
        assertNotNull(f.registry.loadAlgorithmState(f.sensorId))
        assertTrue(f.listener.readings.isEmpty())
        f.manager.stop()
    }

    private companion object {
        const val START_MS = 1_700_000_000_000L
    }
}

private fun v120Page(baseIndex: Int, baseSeconds: Long, count: Int): ByteArray {
    val length = 9 + count * 8
    val plain = ByteArray(length + 1)
    plain[0] = length.toByte()
    plain[1] = 0x08
    plain[2] = count.toByte()
    plain[3] = (baseIndex and 0xFF).toByte()
    plain[4] = ((baseIndex shr 8) and 0xFF).toByte()
    for (i in 0..3) plain[5 + i] = ((baseSeconds shr (8 * i)) and 0xFF).toByte()
    for (i in 0 until count) {
        val o = 9 + i * 8
        plain[o] = (340 and 0xFF).toByte()
        plain[o + 1] = ((340 shr 8) and 0xFF).toByte()
        plain[o + 4] = (100 and 0xFF).toByte()
        plain[o + 5] = ((100 shr 8) and 0xFF).toByte()
    }
    plain[length] = SibionicsProtocol.checksum(plain, length)
    return SibionicsProtocol.encrypt(plain)
}
