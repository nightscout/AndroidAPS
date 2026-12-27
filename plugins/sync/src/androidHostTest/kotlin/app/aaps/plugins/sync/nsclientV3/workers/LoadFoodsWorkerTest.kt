package app.aaps.plugins.sync.nsclientV3.workers

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import app.aaps.core.data.model.FD
import app.aaps.core.data.model.IDs
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.L
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.nsclient.StoreDataForDb
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.food.NSFood
import app.aaps.core.nssdk.remotemodel.LastModified
import app.aaps.plugins.sync.nsclientV3.DataSyncSelectorV3
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import app.aaps.plugins.sync.nsclientV3.NsIncomingDataProcessor
import app.aaps.plugins.sync.nsclientV3.ReceiverDelegate
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argThat
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.reflect.KClass
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

internal class LoadFoodsWorkerTest : TestBaseWithProfile() {

    @Mock lateinit var nsAndroidClient: NSAndroidClient
    @Mock lateinit var dataSyncSelectorV3: DataSyncSelectorV3
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var receiverStatusStore: ReceiverStatusStore
    @Mock lateinit var storeDataForDb: StoreDataForDb
    @Mock lateinit var nsIncomingDataProcessor: NsIncomingDataProcessor
    @Mock lateinit var l: L
    @Mock lateinit var nsClientSource: NSClientSource
    @Mock lateinit var nsClientRepository: NSClientRepository
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var uel: UserEntryLogger

    private lateinit var nsClientV3Plugin: NSClientV3Plugin
    private lateinit var receiverDelegate: ReceiverDelegate
    private lateinit var sut: LoadFoodsWorker

    private fun buildSut(): LoadFoodsWorker =
        TestListenableWorkerBuilder<LoadFoodsWorker>(context)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                    LoadFoodsWorker(appContext, workerParameters, aapsLogger, fabricPrivacy, LoadFoodsRunner(aapsLogger, config, persistenceLayer, nsClientV3Plugin, dateUtil, storeDataForDb, nsIncomingDataProcessor, nsClientRepository))
            })
            .build()

    private fun food(name: String) = NSFood(
        name = name,
        category = "Fruit",
        subCategory = "Fresh",
        portion = 100.0,
        carbs = BigDecimal.fromInt(13),
        fat = BigDecimal.fromInt(0),
        protein = BigDecimal.fromInt(0),
        energy = 52,
        unit = "g",
        gi = null,
        date = now,
        identifier = "id-$name",
        isValid = true
    )

    /** What the plugin knows: [loaded] is the time of the last food load, [onServer] that of the newest change in Nightscout. */
    private fun state(loaded: Long, onServer: Long?) {
        nsClientV3Plugin.nsAndroidClient = nsAndroidClient
        nsClientV3Plugin.lastLoadedSrvModified.collections.food = loaded
        nsClientV3Plugin.newestDataOnServer = onServer?.let { LastModified(LastModified.Collections(food = it)) }
        sut = buildSut()
    }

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
    fun `the first load reads the whole list and keeps the time of the server`() = runTest(timeout = 30.seconds) {
        state(loaded = 0, onServer = 7000)
        whenever(nsAndroidClient.getFoods(anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, listOf(food("Apple"))))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verify(nsAndroidClient).getFoods(1000)
        verify(nsIncomingDataProcessor).processFood(any())
        verify(storeDataForDb).storeFoodsToDb()
        assertThat(nsClientV3Plugin.lastLoadedSrvModified.collections.food).isEqualTo(7000)
    }

    /** It used to read the whole list on every 5th round, and counted the rounds in this time (#5675). */
    @Test
    fun `nothing is read when the food in Nightscout did not change`() = runTest(timeout = 30.seconds) {
        state(loaded = 5000, onServer = 5000)

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verify(nsAndroidClient, never()).getFoods(anyInt())
        assertThat(nsClientV3Plugin.lastLoadedSrvModified.collections.food).isEqualTo(5000)
    }

    /**
     * A change reads the whole list, not only the changes from `/history`. Before Nightscout 15.0.9 the food editor
     * saved no `srvModified`: `/lastModified` showed the change, but `/history` did not return it.
     */
    @Test
    fun `a change in Nightscout reads the whole list again`() = runTest(timeout = 30.seconds) {
        state(loaded = 5000, onServer = 6000)
        whenever(nsAndroidClient.getFoods(anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, listOf(food("Apple"), food("Banana"))))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verify(nsAndroidClient).getFoods(1000)
        verify(nsIncomingDataProcessor).processFood(argThat { (this as List<*>).size == 2 })
        verify(storeDataForDb).storeFoodsToDb()
        assertThat(nsClientV3Plugin.lastLoadedSrvModified.collections.food).isEqualTo(6000)
    }

    @Test
    fun `without the time of the server the list is read, and the saved time stays`() = runTest(timeout = 30.seconds) {
        state(loaded = 5000, onServer = null)
        whenever(nsAndroidClient.getFoods(anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, emptyList()))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verify(nsAndroidClient).getFoods(1000)
        assertThat(nsClientV3Plugin.lastLoadedSrvModified.collections.food).isEqualTo(5000)
    }

    @Test
    fun `a Full sync reads the whole list`() = runTest(timeout = 30.seconds) {
        state(loaded = 5000, onServer = 5000)
        nsClientV3Plugin.doingFullSync = true
        whenever(nsAndroidClient.getFoods(anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, listOf(food("Apple"), food("Banana"))))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        verify(nsAndroidClient).getFoods(1000)
        verify(nsIncomingDataProcessor).processFood(argThat { (this as List<*>).size == 2 })
    }

    @Test
    fun `error handling returns failure and sets lastOperationError`() = runTest(timeout = 30.seconds) {
        state(loaded = 0, onServer = 7000)
        val errorMessage = "Network error"
        whenever(nsAndroidClient.getFoods(anyInt())).thenThrow(RuntimeException(errorMessage))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Failure>(result)
        assertThat(result.outputData.getString("Error")).isEqualTo(errorMessage)
        assertThat(nsClientV3Plugin.lastOperationError).isEqualTo(errorMessage)
        assertThat(nsClientV3Plugin.lastLoadedSrvModified.collections.food).isEqualTo(0)
    }

    @Test
    fun `successful load clears lastOperationError`() = runTest(timeout = 30.seconds) {
        state(loaded = 0, onServer = 7000)
        nsClientV3Plugin.lastOperationError = "Previous error"
        whenever(nsAndroidClient.getFoods(anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, emptyList()))

        val result = sut.doWorkAndLog()

        assertIs<ListenableWorker.Result.Success>(result)
        assertThat(nsClientV3Plugin.lastOperationError).isNull()
    }

    /** The foods stored on this phone: one from Nightscout per Nightscout id, and one made here without one. */
    private suspend fun storedFoods(vararg nsIds: String) {
        whenever(persistenceLayer.getFoods()).thenReturn(
            nsIds.map { FD(name = it, portion = 100.0, carbs = BigDecimal.fromInt(10), ids = IDs(nightscoutId = it)) } +
                FD(name = "local", portion = 100.0, carbs = BigDecimal.fromInt(10))
        )
    }

    /** Nightscout lists no removed food: a food the master removed while this client was away is only missing. */
    @Test
    fun `a client removes the foods that Nightscout no longer lists`() = runTest(timeout = 30.seconds) {
        whenever(config.AAPSCLIENT).thenReturn(true)
        state(loaded = 5000, onServer = 6000)
        storedFoods("id-Apple", "id-Gone")
        whenever(nsAndroidClient.getFoods(anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, listOf(food("Apple")), documents = 1))

        sut.doWorkAndLog()

        verify(storeDataForDb).addToDeleteFood("id-Gone")
        verify(storeDataForDb, never()).addToDeleteFood("id-Apple")
        verify(storeDataForDb).updateDeletedFoodsInDb()
    }

    /** The master owns the food: it must not lose it when a Nightscout is empty or new. */
    @Test
    fun `the master keeps foods that Nightscout does not list`() = runTest(timeout = 30.seconds) {
        whenever(config.AAPSCLIENT).thenReturn(false)
        state(loaded = 5000, onServer = 6000)
        storedFoods("id-Apple", "id-Gone")
        whenever(nsAndroidClient.getFoods(anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, listOf(food("Apple")), documents = 1))

        sut.doWorkAndLog()

        verify(storeDataForDb, never()).addToDeleteFood(any())
        verify(storeDataForDb, never()).updateDeletedFoodsInDb()
    }

    /** A list cut at the limit can leave out foods that still exist; an empty answer is more likely a fault. */
    @Test
    fun `a client removes nothing after a cut or an empty list`() = runTest(timeout = 30.seconds) {
        whenever(config.AAPSCLIENT).thenReturn(true)
        state(loaded = 5000, onServer = 6000)
        storedFoods("id-Apple", "id-Gone")
        whenever(nsAndroidClient.getFoods(anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, listOf(food("Apple")), documents = 1000))

        sut.doWorkAndLog()

        state(loaded = 5000, onServer = 7000)
        whenever(nsAndroidClient.getFoods(anyInt())).thenReturn(NSAndroidClient.ReadResponse(200, 0, emptyList(), documents = 0))

        sut.doWorkAndLog()

        verify(storeDataForDb, never()).addToDeleteFood(any())
    }
}
