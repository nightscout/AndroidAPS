package app.aaps.plugins.source.sibionics

import android.content.Context
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.plugins.source.sibionics.keys.SibionicsAdvancedBooleanKey
import app.aaps.plugins.source.sibionics.keys.SibionicsAdvancedDoubleKey
import app.aaps.plugins.source.sibionics.keys.SibionicsAdvancedKey
import app.aaps.plugins.source.sibionics.keys.SibionicsPluginKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SibionicsPluginTest {

    private fun plugin(
        prefs: FakePreferences,
        persistenceLayer: PersistenceLayer = mock(PersistenceLayer::class.java),
        config: Config = mock(Config::class.java),
    ): SibionicsPlugin =
        SibionicsPlugin(
            mock(Context::class.java),
            mock(AAPSLogger::class.java),
            mock(TextResolver::class.java),
            prefs.prefs,
            config,
            mock(NotificationManager::class.java),
            persistenceLayer,
            mock(ActivePlugin::class.java),
        )

    private fun sensorChange(timestamp: Long): TE =
        TE(timestamp = timestamp, type = TE.Type.SENSOR_CHANGE, glucoseUnit = GlucoseUnit.MGDL)

    @Test
    fun aComputedSessionStartIsWrittenAsASensorChange() {
        val persistence = mock(PersistenceLayer::class.java)
        val startMs = 1_700_000_000_000L
        runBlocking { whenever(persistence.getTherapyEventDataFromToTime(any(), any())).thenReturn(emptyList()) }

        plugin(FakePreferences(), persistence).let { plugin ->
            runBlocking { plugin.ensureSensorChange("SIBI:test", startMs) }
        }

        val captor = argumentCaptor<TE>()
        runBlocking {
            verify(persistence).insertPumpTherapyEventIfNewByTimestamp(
                captor.capture(),
                any(),
                eq(Action.CAREPORTAL),
                eq(Sources.Sibionics),
                anyOrNull(),
                any(),
            )
        }
        assertEquals(startMs, captor.firstValue.timestamp)
        assertEquals(TE.Type.SENSOR_CHANGE, captor.firstValue.type)
    }

    @Test
    fun anExistingSensorChangeNearTheComputedStartIsNotDuplicated() {
        val persistence = mock(PersistenceLayer::class.java)
        val startMs = 1_700_000_000_000L
        runBlocking {
            whenever(persistence.getTherapyEventDataFromToTime(any(), any()))
                .thenReturn(listOf(sensorChange(startMs + 60_000L)))
        }

        plugin(FakePreferences(), persistence).let { plugin ->
            runBlocking { plugin.ensureSensorChange("SIBI:test", startMs) }
        }

        runBlocking {
            verify(persistence, never()).insertPumpTherapyEventIfNewByTimestamp(any(), any(), any(), any(), anyOrNull(), any())
        }
    }

    @Test
    fun aFollowerDoesNotWriteSensorChanges() {
        val persistence = mock(PersistenceLayer::class.java)
        val config = mock(Config::class.java)
        whenever(config.AAPSCLIENT).thenReturn(true)

        plugin(FakePreferences(), persistence, config).let { plugin ->
            runBlocking { plugin.ensureSensorChange("SIBI:test", 1_700_000_000_000L) }
        }

        verifyNoInteractions(persistence)
    }

    @Test
    fun emittedMgdlValuesReachGlucoseValuesWithoutAnotherConversion() {
        val values = plugin(FakePreferences()).buildGlucoseValues(
            listOf(
                SibionicsBleManager.EmittedReading(
                    1_700_000_000L, 123.4f, 98.7f, 34f, 0f, 2, true,
                    trendArrow = TrendArrow.FORTY_FIVE_UP,
                    noise = 2.0,
                    noiseSigma = 7.5,
                ),
            ),
        )
        assertEquals(1, values.size)
        assertEquals(123.4, values[0].value, 0.0001)
        assertEquals(98.7, values[0].raw ?: 0.0, 0.0001)
        assertEquals(SourceSensor.SIBIONICS_NATIVE, values[0].sourceSensor)
        assertEquals(TrendArrow.FORTY_FIVE_UP, values[0].trendArrow)
        assertEquals(2.0, values[0].noise ?: 0.0, 0.0001)
    }

    @Test
    fun readingsDoNotBlockOnTheDatabaseInsert() {
        val persistence = mock(PersistenceLayer::class.java)
        val insertEntered = CountDownLatch(1)
        val release = CountDownLatch(1)
        runBlocking {
            whenever(persistence.insertCgmSourceData(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()))
                .thenAnswer {
                    insertEntered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    PersistenceLayer.TransactionResult<GV>()
                }
        }
        val prefs = FakePreferences()
        val plugin = plugin(prefs, persistence)
        plugin.startCgmInsertConsumer()
        val returned = CountDownLatch(1)
        val committed = CountDownLatch(1)

        Thread {
            plugin.handleReadings(
                "SIBI:test",
                listOf(
                    SibionicsBleManager.EmittedReading(
                        1_700_000_000L, 123.4f, 98.7f, 34f, 0f, 2, true,
                    ),
                ),
            ) { committed.countDown() }
            returned.countDown()
        }.start()

        val returnedBeforeInsert = returned.await(1, TimeUnit.SECONDS)
        release.countDown()
        assertTrue("handleReadings waited for the database insert", returnedBeforeInsert)
        assertTrue("the queued insert never ran", insertEntered.await(5, TimeUnit.SECONDS))
        assertTrue("the commit callback never ran", committed.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun postponingAResetTargetsTheActiveSensorNotAStaleRecord() {
        val prefs = FakePreferences()
        val registry = SibionicsRegistry(prefs.prefs)
        val old = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics2_001")
        val active = registry.addSensorAndStart(null, "AA:BB:CC:DD:EE:02", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics2_002")
        val plugin = plugin(prefs)

        plugin.postponeReset(1_700_000_000_000L)

        val restored = SibionicsRegistry(prefs.prefs)
        assertEquals(1_700_000_000_000L, restored.loadResetPostponedUntilMs(active.sensorId))
        assertEquals(0L, restored.loadResetPostponedUntilMs(old.sensorId))
    }

    @Test
    fun advancedSettingsAreAppliedToTheActiveSensor() {
        val prefs = FakePreferences()
        val plugin = plugin(prefs)
        val record = SibionicsRegistry(prefs.prefs).addSensorAndStart(null, "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.EU, "Sibionics2_001")
        prefs.store[SibionicsAdvancedKey.AlgorithmSelection.key] = SibionicsAlgorithmSelection.ADAPTIVE_V2.storageId.toString()
        prefs.store[SibionicsAdvancedKey.SensitivityOverride.key] = "1.73"
        prefs.store[SibionicsAdvancedKey.AutoResetDays.key] = "300"

        plugin.applyAdvancedSettings(record.sensorId)

        val registry = SibionicsRegistry(prefs.prefs)
        assertEquals(SibionicsAlgorithmSelection.ADAPTIVE_V2, registry.loadAlgorithmSelection(record.sensorId))
        assertEquals(1.73f, registry.loadAlgorithmSensitivityOverride(record.sensorId) ?: 0f, 0.0001f)
        assertEquals(300, registry.loadAutoResetDays(record.sensorId))
    }

    @Test
    fun theModelCalibrationAndSensitivityKeysComposeTheSelection() {
        val prefs = FakePreferences()
        val plugin = plugin(prefs)
        val record = SibionicsRegistry(prefs.prefs).addSensorAndStart(null, "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics2_001")
        prefs.store[SibionicsAdvancedKey.AlgorithmModel.key] = SibionicsCustomAlgorithmModel.ADAPTIVE_V2.storageBase.toString()
        prefs.store[SibionicsAdvancedBooleanKey.SensorCalibration.key] = "true"
        prefs.store[SibionicsAdvancedBooleanKey.SensitivityOverrideEnabled.key] = "true"
        prefs.store[SibionicsAdvancedDoubleKey.SensitivityValue.key] = "1.33"

        plugin.applyAdvancedSettings(record.sensorId)

        val registry = SibionicsRegistry(prefs.prefs)
        assertEquals(SibionicsAlgorithmSelection.ADAPTIVE_V2_CALIBRATED, registry.loadAlgorithmSelection(record.sensorId))
        assertEquals(1.33f, registry.loadAlgorithmSensitivityOverride(record.sensorId) ?: 0f, 0.0001f)
    }

    @Test
    fun anOutOfRangeOverrideFallsBackToAuto() {
        val prefs = FakePreferences()
        val plugin = plugin(prefs)
        val record = SibionicsRegistry(prefs.prefs).addSensorAndStart(null, "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics2_001")
        prefs.store[SibionicsAdvancedBooleanKey.SensitivityOverrideEnabled.key] = "true"
        prefs.store[SibionicsAdvancedDoubleKey.SensitivityValue.key] = "3.5"

        plugin.applyAdvancedSettings(record.sensorId)

        assertEquals(null, SibionicsRegistry(prefs.prefs).loadAlgorithmSensitivityOverride(record.sensorId))
    }

    @Test
    fun theLegacySelectionAndSensitivityKeysStillApply() {
        val prefs = FakePreferences()
        val plugin = plugin(prefs)
        val record = SibionicsRegistry(prefs.prefs).addSensorAndStart(null, "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.SIBIONICS2, "Sibionics2_001")
        prefs.store[SibionicsAdvancedKey.AlgorithmSelection.key] = SibionicsAlgorithmSelection.STOCK_CALIBRATED.storageId.toString()
        prefs.store[SibionicsAdvancedKey.SensitivityOverride.key] = "1.73"

        plugin.applyAdvancedSettings(record.sensorId)

        val registry = SibionicsRegistry(prefs.prefs)
        assertEquals(SibionicsAlgorithmSelection.STOCK_CALIBRATED, registry.loadAlgorithmSelection(record.sensorId))
        assertEquals(1.73f, registry.loadAlgorithmSensitivityOverride(record.sensorId) ?: 0f, 0.0001f)
    }

    @Test
    fun defaultAlgorithmSelectionIsStock() {
        val prefs = FakePreferences()
        val record = SibionicsRegistry(prefs.prefs).addSensorAndStart(null, "AA:BB:CC:DD:EE:01", null, SibionicsConstants.Variant.EU, "Sibionics2_001")
        assertEquals(SibionicsAlgorithmSelection.STOCK, SibionicsRegistry(prefs.prefs).loadAlgorithmSelection(record.sensorId))
        assertTrue(SibionicsPluginKey.QrPayload.key == "sibionics_qr_payload")
    }
}
