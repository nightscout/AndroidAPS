package app.aaps.plugins.sync.nsclientV3.workers

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkContinuation
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.IDs
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.L
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.nsclient.StoreDataForDb
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.remotemodel.LastModified
import app.aaps.plugins.sync.nsclientV3.DataSyncSelectorV3
import app.aaps.plugins.sync.nsclientV3.FullSyncSources
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import app.aaps.plugins.sync.nsclientV3.NsIncomingDataProcessor
import app.aaps.plugins.sync.nsclientV3.ReceiverDelegate
import app.aaps.plugins.sync.nsclientV3.extensions.toNSSvgV3
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mock
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.reflect.KClass
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

internal class LoadBgWorkerTest : TestBaseWithProfile() {

    @Mock lateinit var nsAndroidClient: NSAndroidClient
    @Mock lateinit var dataSyncSelectorV3: DataSyncSelectorV3
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var receiverStatusStore: ReceiverStatusStore
    @Mock lateinit var nsClientSource: NSClientSource
    @Mock lateinit var workManager: WorkManager
    @Mock lateinit var workContinuation: WorkContinuation
    @Mock lateinit var storeDataForDb: StoreDataForDb
    @Mock lateinit var l: L
    @Mock lateinit var nsIncomingDataProcessor: NsIncomingDataProcessor
    @Mock lateinit var nsClientRepository: NSClientRepository
    @Mock lateinit var fullSyncSources: FullSyncSources
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var uel: UserEntryLogger

    private lateinit var nsClientV3Plugin: NSClientV3Plugin
    private lateinit var receiverDelegate: ReceiverDelegate
    private lateinit var sut: LoadBgWorker

    private fun buildSut(): LoadBgWorker =
        TestListenableWorkerBuilder<LoadBgWorker>(context)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                    LoadBgWorker(
                        appContext, workerParameters, aapsLogger, fabricPrivacy,
                        LoadBgRunner(aapsLogger, dateUtil,
                        nsClientV3Plugin, nsClientSource, nsIncomingDataProcessor, storeDataForDb, nsClientRepository, fullSyncSources)
                    )
            })
            .build()

    @BeforeEach
    fun setUp() {
        whenever(nsClientSource.isEnabled()).thenReturn(true)
        whenever(persistenceLayer.observeChanges(anyOrNull<KClass<*>>())).thenReturn(emptyFlow())
        whenever(persistenceLayer.observeAnyChange()).thenReturn(emptyFlow())
        whenever(receiverStatusStore.networkStatusFlow).thenReturn(MutableStateFlow(null))
        whenever(receiverStatusStore.chargingStatusFlow).thenReturn(MutableStateFlow(null))
        receiverDelegate = ReceiverDelegate(aapsLogger, rh, preferences, receiverStatusStore)
        nsClientV3Plugin = NSClientV3Plugin(
            aapsLogger, rh, preferences, rxBus,
            receiverDelegate, config, dateUtil, dataSyncSelectorV3, persistenceLayer,
            nsClientSource, storeDataForDb, decimalFormatter, l, nsClientRepository, uel, mock(), mock(), mock(), mock(), mock(), mock(), profileRepository, mock(), mock(), mock(), mock(), mock()
        )
        nsClientV3Plugin.newestDataOnServer = LastModified(LastModified.Collections())
    }

    // The plugin starts a coroutine scope on the IO dispatcher the moment it is constructed, so a
    // plugin built per test keeps background work alive after the test method ends. Mockito then
    // disables the mocks, the leftover coroutine touches one, and the throw lands on whatever test
    // runs next as UncaughtExceptionsBeforeTest. onStop cancels that scope and waits for it.
    @AfterEach
    fun stopPlugin() {
        runBlocking { nsClientV3Plugin.shutdownForTest() }
    }

    @Test
    fun notInitializedAndroidClient() = runTest(timeout = 30.seconds) {
        sut = buildSut()

        val result = sut.doWorkAndLog()
        assertIs<ListenableWorker.Result.Failure>(result)
    }

    /** A master with another BG source takes no BG from Nightscout, outside a Full sync. */
    @Test
    fun notEnabledNSClientSource() = runTest(timeout = 30.seconds) {
        sut = buildSut()
        whenever(nsClientSource.isEnabled()).thenReturn(false)

        val result = sut.doWorkAndLog()
        assertIs<ListenableWorker.Result.Success>(result)
        assertThat(result.outputData.getString("Result")).isEqualTo("Load not enabled")
    }

    @Test
    fun testThereAreNewerDataFirstLoadEmptyReturn() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.entries = 0L // first load
        nsClientV3Plugin.firstLoadContinueTimestamp.collections.entries = now - 1000
        sut = buildSut()
        whenever(nsAndroidClient.getSgvsNewerThan(anyLong(), anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, emptyList()))

        val result = sut.doWorkAndLog()
        assertThat(nsClientV3Plugin.lastLoadedSrvModified.collections.entries).isEqualTo(now - 1000)
        assertIs<ListenableWorker.Result.Success>(result)
    }

    @Test
    fun testThereAreNewerDataFirstLoadListReturn() = runTest(timeout = 30.seconds) {

        val glucoseValue = GV(
            timestamp = 10000,
            isValid = true,
            raw = 101.0,
            value = 99.0,
            trendArrow = TrendArrow.DOUBLE_UP,
            noise = 1.0,
            sourceSensor = SourceSensor.DEXCOM_G6,
            ids = IDs(
                nightscoutId = "nightscoutId"
            )
        )

        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.entries = 0L // first load
        nsClientV3Plugin.firstLoadContinueTimestamp.collections.entries = now - 1000
        sut = buildSut()
        whenever(nsAndroidClient.getSgvsNewerThan(anyLong(), anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, listOf(glucoseValue.toNSSvgV3())))

        val result = sut.doWorkAndLog()
        assertIs<ListenableWorker.Result.Success>(result)
    }

    @Test
    fun testNoLoadNeeded() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.firstLoadContinueTimestamp.collections.entries = now - 1000
        nsClientV3Plugin.newestDataOnServer?.collections?.entries = now - 2000
        sut = buildSut()
        whenever(nsAndroidClient.getSgvsNewerThan(anyLong(), anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, emptyList()))

        val result = sut.doWorkAndLog()
        assertThat(nsClientV3Plugin.lastLoadedSrvModified.collections.entries).isEqualTo(now - 1000)
        assertIs<ListenableWorker.Result.Success>(result)
    }

    @Test
    fun testSubsequentLoadWithData() = runTest(timeout = 30.seconds) {
        val glucoseValue = GV(
            timestamp = 10000,
            isValid = true,
            raw = 101.0,
            value = 99.0,
            trendArrow = TrendArrow.DOUBLE_UP,
            noise = 1.0,
            sourceSensor = SourceSensor.DEXCOM_G6,
            ids = IDs(nightscoutId = "nightscoutId")
        )

        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.entries = now - 2000 // Not first load
        nsClientV3Plugin.newestDataOnServer?.collections?.entries = now
        sut = buildSut()
        whenever(nsAndroidClient.getSgvsModifiedSince(anyLong(), anyInt()))
            .thenReturn(NSAndroidClient.ReadResponse(200, now - 1000, listOf(glucoseValue.toNSSvgV3())))

        val result = sut.doWorkAndLog()

        assertThat(nsClientV3Plugin.lastLoadedSrvModified.collections.entries).isEqualTo(now - 1000)
        assertIs<ListenableWorker.Result.Success>(result)
    }

    @Test
    fun testSubsequentLoadWithEmptyReturn() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.entries = now - 2000 // Not first load
        nsClientV3Plugin.newestDataOnServer?.collections?.entries = now
        sut = buildSut()
        whenever(nsAndroidClient.getSgvsModifiedSince(anyLong(), anyInt()))
            .thenReturn(NSAndroidClient.ReadResponse(200, now - 1000, emptyList()))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
    }

    @Test
    fun testErrorHandling() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.entries = 0L
        nsClientV3Plugin.firstLoadContinueTimestamp.collections.entries = now - 1000
        nsClientV3Plugin.newestDataOnServer?.collections?.entries = Long.MAX_VALUE
        sut = buildSut()
        val errorMessage = "Network error"
        whenever(nsAndroidClient.getSgvsNewerThan(anyLong(), anyInt()))
            .thenThrow(RuntimeException(errorMessage))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Failure>(result)
        assertThat(result.outputData.getString("Error")).isEqualTo(errorMessage)
        assertThat(nsClientV3Plugin.lastOperationError).isEqualTo(errorMessage)
    }

    @Test
    fun testSuccessfulLoadClearsLastOperationError() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.entries = 0L
        nsClientV3Plugin.firstLoadContinueTimestamp.collections.entries = now - 1000
        nsClientV3Plugin.lastOperationError = "Previous error"
        sut = buildSut()
        whenever(nsAndroidClient.getSgvsNewerThan(anyLong(), anyInt()))
            .thenReturn(NSAndroidClient.ReadResponse(200, 0, emptyList()))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        assertThat(nsClientV3Plugin.lastOperationError).isNull()
    }

    @Test
    fun testLoadEnabledWhenNsClientIsBgSource() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        sut = buildSut()
        whenever(nsClientSource.isEnabled()).thenReturn(true)
        nsClientV3Plugin.doingFullSync = false
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.entries = 0L
        nsClientV3Plugin.firstLoadContinueTimestamp.collections.entries = now - 1000
        // Newer data on the server, so the load really asks for it.
        nsClientV3Plugin.newestDataOnServer?.collections?.entries = now
        whenever(nsAndroidClient.getSgvsNewerThan(anyLong(), anyInt()))
            .thenReturn(NSAndroidClient.ReadResponse(200, 0, emptyList()))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        // Should not return early with "Load not enabled"
        assertThat(result.outputData.getString("Result")).isNull()
        verify(nsAndroidClient).getSgvsNewerThan(anyLong(), anyInt())
    }

    /** A Full sync takes BG from Nightscout also on a master with another BG source. */
    @Test
    fun testLoadEnabledDuringFullSync() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        sut = buildSut()
        whenever(nsClientSource.isEnabled()).thenReturn(false)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.entries = 0L
        nsClientV3Plugin.firstLoadContinueTimestamp.collections.entries = now - 1000
        nsClientV3Plugin.doingFullSync = true
        whenever(nsAndroidClient.getSgvsNewerThan(anyLong(), anyInt()))
            .thenReturn(NSAndroidClient.ReadResponse(200, 0, emptyList()))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        // Should not return early with "Load not enabled"
        assertThat(result.outputData.getString("Result")).isNull()
    }

    @Test
    fun testStoreGlucoseValuesToDbIsCalled() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.entries = 0L
        nsClientV3Plugin.firstLoadContinueTimestamp.collections.entries = now - 1000
        sut = buildSut()
        whenever(nsAndroidClient.getSgvsNewerThan(anyLong(), anyInt()))
            .thenReturn(NSAndroidClient.ReadResponse(200, 0, emptyList()))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verify(storeDataForDb).storeGlucoseValuesToDb()
    }

    @Test
    fun test304ResponseStopsLoading() = runTest(timeout = 30.seconds) {
        val glucoseValue = GV(
            timestamp = 10000,
            isValid = true,
            raw = 101.0,
            value = 99.0,
            trendArrow = TrendArrow.DOUBLE_UP,
            noise = 1.0,
            sourceSensor = SourceSensor.DEXCOM_G6,
            ids = IDs(nightscoutId = "nightscoutId")
        )

        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.entries = now - 2000
        nsClientV3Plugin.newestDataOnServer?.collections?.entries = now
        sut = buildSut()
        // 304 = Not Modified response
        whenever(nsAndroidClient.getSgvsModifiedSince(anyLong(), anyInt()))
            .thenReturn(NSAndroidClient.ReadResponse(304, now - 1000, listOf(glucoseValue.toNSSvgV3())))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        // Should only call once, not continue loading
        verify(nsAndroidClient, times(1)).getSgvsModifiedSince(anyLong(), anyInt())
    }
}
