package app.aaps.plugins.sync.nsclientV3.workers

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkContinuation
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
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
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mock
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import kotlin.reflect.KClass
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

internal class LoadProfileStoreWorkerTest : TestBaseWithProfile() {

    @Mock lateinit var nsAndroidClient: NSAndroidClient
    @Mock lateinit var dataSyncSelectorV3: DataSyncSelectorV3
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var receiverStatusStore: ReceiverStatusStore
    @Mock lateinit var workManager: WorkManager
    @Mock lateinit var workContinuation: WorkContinuation
    @Mock lateinit var storeDataForDb: StoreDataForDb
    @Mock lateinit var nsIncomingDataProcessor: NsIncomingDataProcessor
    @Mock lateinit var l: L
    @Mock lateinit var nsClientSource: NSClientSource
    @Mock lateinit var nsClientRepository: NSClientRepository
    @Mock lateinit var fullSyncSources: FullSyncSources
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var uel: UserEntryLogger

    private lateinit var nsClientV3Plugin: NSClientV3Plugin
    private lateinit var receiverDelegate: ReceiverDelegate
    private lateinit var sut: LoadProfileStoreWorker

    private fun buildSut(): LoadProfileStoreWorker =
        TestListenableWorkerBuilder<LoadProfileStoreWorker>(context)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                    LoadProfileStoreWorker(appContext, workerParameters, aapsLogger, fabricPrivacy, LoadProfileStoreRunner(aapsLogger, nsClientV3Plugin, dateUtil, nsIncomingDataProcessor, nsClientRepository, fullSyncSources))
            })
            .build()

    @BeforeEach
    fun setUp() {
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
    fun `notInitializedAndroidClient returns failure`() = runTest(timeout = 30.seconds) {
        sut = buildSut()

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Failure>(result)
        assertThat(result.outputData.getString("Error")).isEqualTo("AndroidClient is null")
    }

    @Test
    fun `first load uses getLastProfileStore`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.profile = 0L // First load
        nsClientV3Plugin.newestDataOnServer?.collections?.profile = Long.MAX_VALUE
        sut = buildSut()

        val profile = buildJsonObject {
            put("defaultProfile", "Default")
            put("store", buildJsonObject { })
            put("srvModified", now - 1000)
        }
        whenever(nsAndroidClient.getLastProfileStore())
            .thenReturn(NSAndroidClient.ReadResponse(200, now - 1000, listOf(profile)))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verify(nsAndroidClient).getLastProfileStore()
        verify(nsAndroidClient, never()).getProfileModifiedSince(anyLong())
    }

    @Test
    fun `subsequent load uses getProfileModifiedSince`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.profile = now - 2000 // Not first load
        nsClientV3Plugin.newestDataOnServer?.collections?.profile = now
        sut = buildSut()

        val profile = buildJsonObject {
            put("defaultProfile", "Default")
            put("store", buildJsonObject { })
        }
        whenever(nsAndroidClient.getProfileModifiedSince(anyLong()))
            .thenReturn(NSAndroidClient.ReadResponse(200, now - 1000, listOf(profile)))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verify(nsAndroidClient).getProfileModifiedSince(anyLong())
        verify(nsAndroidClient, never()).getLastProfileStore()
    }

    @Test
    fun `updates lastLoadedSrvModified from response`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.profile = now - 2000
        nsClientV3Plugin.newestDataOnServer?.collections?.profile = now
        sut = buildSut()

        val profile = buildJsonObject {
            put("defaultProfile", "Default")
            put("store", buildJsonObject { })
        }
        whenever(nsAndroidClient.getProfileModifiedSince(anyLong()))
            .thenReturn(NSAndroidClient.ReadResponse(200, now - 1000, listOf(profile)))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        assertThat(nsClientV3Plugin.lastLoadedSrvModified.collections.profile).isEqualTo(now - 1000)
    }

    @Test
    fun `updates lastLoadedSrvModified from record when not in response`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.profile = now - 2000
        nsClientV3Plugin.newestDataOnServer?.collections?.profile = now
        sut = buildSut()

        val profile = buildJsonObject {
            put("defaultProfile", "Default")
            put("store", buildJsonObject { })
            put("srvModified", now - 500)
        }
        whenever(nsAndroidClient.getProfileModifiedSince(anyLong()))
            .thenReturn(NSAndroidClient.ReadResponse(200, null, listOf(profile)))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        assertThat(nsClientV3Plugin.lastLoadedSrvModified.collections.profile).isEqualTo(now - 500)
    }

    @Test
    fun `updates lastLoadedSrvModified from created_at when srvModified not available`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.profile = now - 2000
        nsClientV3Plugin.newestDataOnServer?.collections?.profile = now
        sut = buildSut()

        val createdAt = dateUtil.toISOString(now - 300)
        val profile = buildJsonObject {
            put("defaultProfile", "Default")
            put("store", buildJsonObject { })
            put("created_at", createdAt)
        }
        whenever(nsAndroidClient.getProfileModifiedSince(anyLong()))
            .thenReturn(NSAndroidClient.ReadResponse(200, null, listOf(profile)))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        assertThat(nsClientV3Plugin.lastLoadedSrvModified.collections.profile).isEqualTo(now - 300)
    }

    @Test
    fun `no load when server has no newer data`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.profile = now - 1000
        nsClientV3Plugin.newestDataOnServer?.collections?.profile = now - 2000 // Older than lastLoaded
        sut = buildSut()

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verify(nsAndroidClient, never()).getLastProfileStore()
        verify(nsAndroidClient, never()).getProfileModifiedSince(anyLong())
    }

    @Test
    fun `handles empty profile list`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.profile = now - 2000
        nsClientV3Plugin.newestDataOnServer?.collections?.profile = now
        sut = buildSut()

        whenever(nsAndroidClient.getProfileModifiedSince(anyLong()))
            .thenReturn(NSAndroidClient.ReadResponse(200, null, emptyList()))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verifyBlocking(nsIncomingDataProcessor, never()) { processProfile(org.mockito.kotlin.any(), anyBoolean()) }
    }

    @Test
    fun `processes only last profile when multiple returned`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.profile = now - 2000
        nsClientV3Plugin.newestDataOnServer?.collections?.profile = now
        sut = buildSut()

        val profile1 = buildJsonObject {
            put("defaultProfile", "Profile1")
            put("store", buildJsonObject { })
            put("srvModified", now - 1000)
        }
        val profile2 = buildJsonObject {
            put("defaultProfile", "Profile2")
            put("store", buildJsonObject { })
            put("srvModified", now - 500)
        }
        whenever(nsAndroidClient.getProfileModifiedSince(anyLong()))
            .thenReturn(NSAndroidClient.ReadResponse(200, now - 500, listOf(profile1, profile2)))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verifyBlocking(nsIncomingDataProcessor) {
            processProfile(
                org.mockito.kotlin.argThat { this["defaultProfile"]?.jsonPrimitive?.content == "Profile2" },
                anyBoolean()
            )
        }
    }

    @Test
    fun `error handling returns failure`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.profile = now - 2000
        nsClientV3Plugin.newestDataOnServer?.collections?.profile = now
        sut = buildSut()
        val errorMessage = "Network error"
        whenever(nsAndroidClient.getProfileModifiedSince(anyLong()))
            .thenThrow(RuntimeException(errorMessage))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Failure>(result)
        assertThat(result.outputData.getString("Error")).isEqualTo(errorMessage)
    }

    @Test
    fun `passes doingFullSync flag to processProfile`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.profile = now - 2000
        nsClientV3Plugin.newestDataOnServer?.collections?.profile = now
        nsClientV3Plugin.doingFullSync = true
        sut = buildSut()

        val profile = buildJsonObject {
            put("defaultProfile", "Default")
            put("store", buildJsonObject { })
        }
        whenever(nsAndroidClient.getProfileModifiedSince(anyLong()))
            .thenReturn(NSAndroidClient.ReadResponse(200, now - 1000, listOf(profile)))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verifyBlocking(nsIncomingDataProcessor) { processProfile(org.mockito.kotlin.any(), org.mockito.kotlin.eq(true)) }
    }
}
