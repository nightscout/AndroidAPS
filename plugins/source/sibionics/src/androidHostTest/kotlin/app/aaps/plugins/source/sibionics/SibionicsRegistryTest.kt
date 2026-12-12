package app.aaps.plugins.source.sibionics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class SibionicsRegistryTest {

    private val fake = FakePreferences()
    private val registry = SibionicsRegistry(fake.prefs)

    @Test
    fun recordsSurviveARoundTripAndOnlyOneSensorIsActive() {
        val first = registry.addSensorAndStart("06830130000001", "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics_2_001")
        val second = registry.addSensorAndStart("06830130000002", "AA:BB:CC:DD:EE:02", null, SibionicsConstants.Variant.EU, "Sibionics2_002")

        assertEquals(2, registry.persistedRecords().size)
        assertEquals(second.sensorId, registry.activeSensorId())
        assertEquals("AA:BB:CC:DD:EE:01", registry.findRecord(first.sensorId)?.address)

        val restored = SibionicsRegistry(fake.prefs)
        assertEquals(second.sensorId, restored.activeSensorId())
        assertEquals(first.sensorId, restored.findRecord(first.sensorId)?.sensorId)
    }

    @Test
    fun integratedCalibrationBaselineRoundTripsAndClears() {
        val record = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:03", null, SibionicsConstants.Variant.EU, "Sibionics2_003")
        val baseline = SibionicsRegistry.IntegratedCalibrationBaseline(
            unit = 1,
            values = floatArrayOf(5.5f, 7.75f, 9.25f),
            timestamps = longArrayOf(1_000L, 2_000L, 3_000L),
        )

        registry.saveIntegratedCalibrationBaseline(record.sensorId, baseline)

        val restored = SibionicsRegistry(fake.prefs).loadIntegratedCalibrationBaseline(record.sensorId)!!
        assertEquals(1, restored.unit)
        assertEquals(listOf(5.5f, 7.75f, 9.25f), restored.values.toList())
        assertEquals(listOf(1_000L, 2_000L, 3_000L), restored.timestamps.toList())

        registry.saveIntegratedCalibrationBaseline(record.sensorId, null)
        assertEquals(null, SibionicsRegistry(fake.prefs).loadIntegratedCalibrationBaseline(record.sensorId))
    }

    @Test
    fun algorithmCheckpointAndEmissionFloorRoundTrip() {
        val record = registry.addSensorAndStart("06830130000001", "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.EU, "Sibionics2_001")
        val state = byteArrayOf(1, 2, 3, 4, 5)
        registry.saveAlgorithmCheckpoint(record.sensorId, 42, state)
        registry.saveEmissionFloorMs(record.sensorId, 1_700_000_000_000L)

        assertEquals(42, registry.loadLastIndex(record.sensorId))
        assertTrue(state.contentEquals(registry.loadAlgorithmState(record.sensorId)!!))
        assertEquals(1_700_000_000_000L, registry.loadEmissionFloorMs(record.sensorId))
        registry.advanceEmissionFloorMs(record.sensorId, 1_600_000_000_000L)
        assertEquals(1_700_000_000_000L, registry.loadEmissionFloorMs(record.sensorId))
        registry.advanceEmissionFloorMs(record.sensorId, 1_800_000_000_000L)
        assertEquals(1_800_000_000_000L, registry.loadEmissionFloorMs(record.sensorId))
        registry.clearAlgorithmState(record.sensorId)
        assertNull(registry.loadAlgorithmState(record.sensorId))
    }

    @Test
    fun aLargeStateBlobIsParsedOnceForRepeatedReads() {
        val record = registry.addSensorAndStart("06830130000001", "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.EU, "Sibionics2_001")
        val reader = SibionicsRegistry(fake.prefs)
        fake.getCalls.set(0)

        repeat(100) { reader.loadLastIndex(record.sensorId) }

        assertEquals(1, fake.getCalls.get())
    }

    @Test
    fun concurrentWritersDoNotDropEachOthersFields() {
        val writers = 8
        val iterations = 200
        val start = CountDownLatch(1)
        val threads = (0 until writers).map { writer ->
            Thread {
                start.await()
                repeat(iterations) { registry.saveLastIndex("sensor-$writer", it) }
            }.apply { start() }
        }
        start.countDown()
        threads.forEach { it.join() }

        (0 until writers).forEach { writer ->
            assertEquals(iterations - 1, registry.loadLastIndex("sensor-$writer"))
        }
    }

    @Test
    fun invalidatePicksUpAnExternalRegistryWrite() {
        registry.saveLastIndex("sensor-x", 1)
        val reader = SibionicsRegistry(fake.prefs)
        assertEquals(1, reader.loadLastIndex("sensor-x"))

        SibionicsRegistry(fake.prefs).saveLastIndex("sensor-x", 7)
        assertEquals(1, reader.loadLastIndex("sensor-x"))

        reader.invalidate()
        assertEquals(7, reader.loadLastIndex("sensor-x"))
    }

    @Test
    fun qrGatingAcceptsTheFramedFormatAndRejectsNoise() {
        assertNotNull(registry.buildIdentity("\u001D0106972831641476112602081727080710LT46260201C\u001D21EU2VCZUQPSHD5Q", null, SibionicsConstants.Variant.EU))
        assertTrue(!registry.isSupportedQrPayload("not-a-qr"))
    }

    @Test
    fun sensitivityOverrideAndSelectionRoundTrip() {
        val record = registry.addSensorAndStart("06830130000001", "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.EU, "Sibionics2_001")
        assertEquals(SibionicsAlgorithmSelection.STOCK, registry.loadAlgorithmSelection(record.sensorId))
        registry.saveAlgorithmSelection(record.sensorId, SibionicsAlgorithmSelection.ADAPTIVE_V2)
        registry.saveAlgorithmSensitivityOverride(record.sensorId, 1.73f)
        assertEquals(SibionicsAlgorithmSelection.ADAPTIVE_V2, registry.loadAlgorithmSelection(record.sensorId))
        assertEquals(1.73f, registry.loadAlgorithmSensitivityOverride(record.sensorId)!!, 0.0001f)
    }
}
