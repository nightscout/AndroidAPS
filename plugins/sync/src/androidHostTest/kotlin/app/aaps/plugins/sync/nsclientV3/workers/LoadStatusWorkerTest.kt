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
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.nsclient.StoreDataForDb
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.nssdk.exceptions.InvalidAccessTokenException
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.ApiPermission
import app.aaps.core.nssdk.localmodel.ApiPermissions
import app.aaps.core.nssdk.localmodel.Status
import app.aaps.core.nssdk.localmodel.Storage
import app.aaps.core.nssdk.remotemodel.LastModified
import app.aaps.plugins.sync.SyncStringsValues
import app.aaps.plugins.sync.nsclientV3.DataSyncSelectorV3
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import app.aaps.plugins.sync.nsclientV3.ReceiverDelegate
import app.aaps.plugins.sync.nsclientV3.clientcontrol.ClientTokenNotice
import app.aaps.plugins.sync.nsclientV3.compose.NSClientRepositoryImpl
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import kotlin.reflect.KClass
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

internal class LoadStatusWorkerTest : TestBaseWithProfile() {

    @Mock lateinit var nsAndroidClient: NSAndroidClient
    @Mock lateinit var dataSyncSelectorV3: DataSyncSelectorV3
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var receiverStatusStore: ReceiverStatusStore
    @Mock lateinit var workManager: WorkManager
    @Mock lateinit var workContinuation: WorkContinuation
    @Mock lateinit var storeDataForDb: StoreDataForDb
    @Mock lateinit var l: L
    @Mock lateinit var nsClientSource: NSClientSource
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var uel: UserEntryLogger

    private lateinit var nsClientMvvmRepository: NSClientRepositoryImpl
    private lateinit var nsClientV3Plugin: NSClientV3Plugin
    private lateinit var receiverDelegate: ReceiverDelegate
    private lateinit var sut: LoadStatusWorker
    private val clientTokenNotice = mock<ClientTokenNotice>()
    private val text = generatedTextResolver("sync" to SyncStringsValues::textOf)

    private fun buildSut(): LoadStatusWorker =
        TestListenableWorkerBuilder<LoadStatusWorker>(context)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                    LoadStatusWorker(appContext, workerParameters, aapsLogger, fabricPrivacy, LoadStatusRunner(aapsLogger, config, text, notificationManager, nsClientV3Plugin, nsClientMvvmRepository, clientTokenNotice))
            })
            .build()

    @BeforeEach
    fun setUp() {
        nsClientMvvmRepository = NSClientRepositoryImpl(rxBus, aapsLogger)
        whenever(persistenceLayer.observeChanges(anyOrNull<KClass<*>>())).thenReturn(emptyFlow())
        whenever(persistenceLayer.observeAnyChange()).thenReturn(emptyFlow())
        whenever(receiverStatusStore.networkStatusFlow).thenReturn(MutableStateFlow(null))
        whenever(receiverStatusStore.chargingStatusFlow).thenReturn(MutableStateFlow(null))
        receiverDelegate = ReceiverDelegate(aapsLogger, rh, preferences, receiverStatusStore)
        nsClientV3Plugin = NSClientV3Plugin(
            aapsLogger, rh, preferences, rxBus,
            receiverDelegate, config, dateUtil, dataSyncSelectorV3, persistenceLayer,
            nsClientSource, storeDataForDb, decimalFormatter, l, nsClientMvvmRepository, uel, mock(), mock(), mock(), mock(), mock(), mock(), profileRepository, mock(), mock(), mock(), mock(), mock()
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
    fun `successful load returns success`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        sut = buildSut()

        val status = Status(
            version = "15.0.0",
            apiVersion = "1.0",
            srvDate = now,
            storage = Storage(storage = "storage", version = "1.0"),
            apiPermissions = ApiPermissions(
                deviceStatus = ApiPermission(create = true, read = true, update = true, delete = true),
                entries = ApiPermission(create = true, read = true, update = true, delete = true),
                food = ApiPermission(create = true, read = true, update = true, delete = true),
                profile = ApiPermission(create = true, read = true, update = true, delete = true),
                settings = ApiPermission(create = true, read = true, update = true, delete = true),
                treatments = ApiPermission(create = true, read = true, update = true, delete = true)
            )
        )
        whenever(nsAndroidClient.getStatus()).thenReturn(status)

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
    }

    @Test
    fun `error handling returns failure and sets lastOperationError`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        sut = buildSut()
        val errorMessage = "Network error"
        whenever(nsAndroidClient.getStatus())
            .thenThrow(RuntimeException(errorMessage))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Failure>(result)
        assertThat(result.outputData.getString("Error")).isEqualTo(errorMessage)
        assertThat(nsClientV3Plugin.lastOperationError).isEqualTo(errorMessage)
    }

    @Test
    fun `successful load clears lastOperationError`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastOperationError = "Previous error"
        sut = buildSut()

        val status = Status(
            version = "15.0.0",
            apiVersion = "1.0",
            srvDate = now,
            storage = Storage(storage = "storage", version = "1.0"),
            apiPermissions = ApiPermissions(
                deviceStatus = ApiPermission(create = true, read = true, update = true, delete = true),
                entries = ApiPermission(create = true, read = true, update = true, delete = true),
                food = ApiPermission(create = true, read = true, update = true, delete = true),
                profile = ApiPermission(create = true, read = true, update = true, delete = true),
                settings = ApiPermission(create = true, read = true, update = true, delete = true),
                treatments = ApiPermission(create = true, read = true, update = true, delete = true)
            )
        )
        whenever(nsAndroidClient.getStatus()).thenReturn(status)

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        assertThat(nsClientV3Plugin.lastOperationError).isNull()
    }

    @Test
    fun `sends error log event on failure`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        sut = buildSut()

        val errorMessage = "Connection timeout"
        whenever(nsAndroidClient.getStatus())
            .thenThrow(RuntimeException(errorMessage))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Failure>(result)
        val logs = nsClientMvvmRepository.logList.value
        assertThat(logs.any { it.action == "◄ ERROR" && it.text == errorMessage }).isTrue()
    }

    @Test
    fun `handles different status responses`() = runTest(timeout = 30.seconds) {
        whenever(workManager.beginUniqueWork(anyString(), anyOrNull(), anyOrNull<OneTimeWorkRequest>())).thenReturn(workContinuation)
        whenever(workContinuation.then(org.mockito.kotlin.any<OneTimeWorkRequest>())).thenReturn(workContinuation)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        sut = buildSut()

        whenever(nsAndroidClient.getStatus()).thenReturn(statusOf("14.2.6"))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
    }

    /** An older Nightscout gets the notice, but the sync goes on: most of it still works. */
    @Test
    fun `an older Nightscout gets the unsupported version notice`() = runTest(timeout = 30.seconds) {
        whenever(config.SUPPORTED_NS_VERSION).thenReturn(150009)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        sut = buildSut()
        whenever(nsAndroidClient.getStatus()).thenReturn(statusOf("15.0.8"))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verify(notificationManager).post(eq(NotificationId.OLD_NS), eq("Nightscout 15.0.8 is not supported. Update Nightscout to 15.0.9 or newer."), any<NotificationLevel>(), any<Int>(), anyOrNull<AlarmSound>(), any<List<NotificationAction>>(), anyOrNull<() -> Boolean>())
        verify(notificationManager, never()).dismiss(NotificationId.OLD_NS)
    }

    /** A supported version removes a notice that an older Nightscout left. */
    @Test
    fun `a supported Nightscout removes the notice`() = runTest(timeout = 30.seconds) {
        whenever(config.SUPPORTED_NS_VERSION).thenReturn(150009)
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        sut = buildSut()
        whenever(nsAndroidClient.getStatus()).thenReturn(statusOf("15.0.9"))

        sut.doWorkAndLog()

        verify(notificationManager).dismiss(NotificationId.OLD_NS)
    }

    /** A client whose token Nightscout does not accept gets nothing any more: the user must see it, not only the log. */
    @Test
    fun `a client tells the user that Nightscout does not accept its token`() = runTest(timeout = 30.seconds) {
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        sut = buildSut()
        whenever(nsAndroidClient.getStatus()).thenAnswer { throw InvalidAccessTokenException("Invalid access token") }

        sut.doWorkAndLog()

        verify(clientTokenNotice).refused()
    }

    /** No answer from Nightscout says nothing about the token. */
    @Test
    fun `a network error says nothing about the token`() = runTest(timeout = 30.seconds) {
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        sut = buildSut()
        whenever(nsAndroidClient.getStatus()).thenThrow(RuntimeException("Network error"))

        sut.doWorkAndLog()

        verifyNoInteractions(clientTokenNotice)
    }

    @Test
    fun `the status says whether the token may write to settings`() = runTest(timeout = 30.seconds) {
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        sut = buildSut()
        val status = statusOf("15.0.9")
        val readOnly = ApiPermission(create = false, read = true, update = false, delete = false)
        whenever(nsAndroidClient.getStatus()).thenReturn(status, status.copy(apiPermissions = status.apiPermissions.copy(settings = readOnly)))

        sut.doWorkAndLog()
        verify(clientTokenNotice).accepted(mayWrite = true)

        buildSut().doWorkAndLog()
        verify(clientTokenNotice).accepted(mayWrite = false)
    }

    private fun statusOf(version: String) = Status(
        version = version,
        apiVersion = "1.0",
        srvDate = now,
        storage = Storage(storage = "storage", version = "1.0"),
        apiPermissions = ApiPermissions(
            deviceStatus = ApiPermission(create = true, read = true, update = true, delete = true),
            entries = ApiPermission(create = true, read = true, update = true, delete = true),
            food = ApiPermission(create = true, read = true, update = true, delete = true),
            profile = ApiPermission(create = true, read = true, update = true, delete = true),
            settings = ApiPermission(create = true, read = true, update = true, delete = true),
            treatments = ApiPermission(create = true, read = true, update = true, delete = true)
        )
    )
}
