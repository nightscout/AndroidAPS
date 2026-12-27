package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.data.model.BCR
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.CA
import app.aaps.core.data.model.DS
import app.aaps.core.data.model.EB
import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.FD
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.IDs
import app.aaps.core.data.model.PS
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TB
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.data.model.TrendArrow
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.L
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.nsclient.NSAlarm
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.interfaces.sync.DataSyncSelector
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.treatment.CreateUpdateResponse
import app.aaps.core.nssdk.remotemodel.LastModified
import app.aaps.plugins.sync.SyncStrings
import app.aaps.plugins.sync.SyncStringsValues
import app.aaps.plugins.sync.nsclientV3.clientcontrol.OrphanDetector
import app.aaps.plugins.sync.nsclientV3.keys.NsclientStringKey
import app.aaps.plugins.sync.nsclientV3.ws.NsConnection
import app.aaps.plugins.sync.nsclientV3.ws.NsLoadExecutor
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.reflect.KClass

@Suppress("SpellCheckingInspection")
@OptIn(ExperimentalAtomicApi::class)
internal class NSClientV3PluginTest : TestBaseWithProfile() {

    /** Real English; the sync owner is not one of the five :shared:tests can see. */
    private val text = generatedTextResolver("sync" to SyncStringsValues::textOf)

    @Mock lateinit var receiverDelegate: ReceiverDelegate
    @Mock lateinit var dataSyncSelectorV3: DataSyncSelectorV3
    @Mock lateinit var nsAndroidClient: NSAndroidClient
    @Mock lateinit var nsClientSource: NSClientSource
    @Mock lateinit var mockedProfileFunction: ProfileFunction
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var l: L
    @Mock lateinit var nsConnection: NsConnection
    @Mock lateinit var nsLoadExecutor: NsLoadExecutor

    /** Backs nsConnection.connected so tests can drive the websocket state. */
    private val wsConnectedState = MutableStateFlow(false)
    @Mock lateinit var nsClientRepository: NSClientRepository
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var uel: UserEntryLogger

    private lateinit var storeDataForDb: StoreDataForDbImpl
    private lateinit var sut: NSClientV3Plugin

    // Every extra plugin a test builds through [buildPlugin]. The plugin starts a coroutine scope on
    // the IO dispatcher the moment it is constructed, so one built inside a test keeps background
    // work alive after the method ends. Mockito then disables the mocks, the leftover coroutine
    // touches one, and the throw lands on whatever test runs next as UncaughtExceptionsBeforeTest.
    private val extraPlugins = mutableListOf<NSClientV3Plugin>()

    @AfterEach
    fun stopPlugins() {
        runBlocking {
            if (::sut.isInitialized) sut.shutdownForTest()
            extraPlugins.forEach { it.shutdownForTest() }
        }
        extraPlugins.clear()
    }

    private var insulinConfiguration: ICfg = ICfg("Insulin", 360 * 60 * 1000, 60 * 60 * 1000)

    @BeforeEach
    fun prepare() {
        whenever(persistenceLayer.observeChanges(anyOrNull<KClass<*>>())).thenReturn(emptyFlow())
        whenever(persistenceLayer.observeAnyChange()).thenReturn(emptyFlow())
        whenever(receiverDelegate.connectivityStatusFlow).thenReturn(MutableStateFlow(ConnectivityGate.ConnectivityStatus("", allowed = false, connected = false)))
        storeDataForDb = StoreDataForDbImpl(aapsLogger, persistenceLayer, preferences, config, nsClientRepository, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        sut =
            NSClientV3Plugin(
                aapsLogger, text, preferences, rxBus,
                receiverDelegate, config, dateUtil, dataSyncSelectorV3, persistenceLayer,
                nsClientSource, storeDataForDb, decimalFormatter, l, nsClientRepository, uel,
                mock(), mock(), mock(), mock(), mock(), mock(), profileRepository, nsConnection, nsLoadExecutor, mock(), mock(), mock()
            )
        whenever(nsConnection.connected).thenReturn(wsConnectedState)
        // idle is collected in onStart; a mock would hand back null and NPE there.
        whenever(nsLoadExecutor.idle).thenReturn(emptyFlow())
        sut.nsAndroidClient = nsAndroidClient
        runBlocking { whenever(mockedProfileFunction.getProfile(anyLong())).thenReturn(effectiveProfile) }
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddDeviceStatus() = runTest {
        val deviceStatus = DS(
            timestamp = 10000,
            suggested = "{\"temp\":\"absolute\",\"bg\":133,\"tick\":-6,\"eventualBG\":67,\"targetBG\":99,\"insulinReq\":0,\"deliverAt\":\"2023-01-02T15:29:33.374Z\",\"sensitivityRatio\":1,\"variable_sens\":97.5,\"predBGs\":{\"IOB\":[133,127,121,116,111,106,101,97,93,89,85,81,78,75,72,69,67,65,62,60,58,57,55,54,52,51,50,49,48,47,46,45,45,44,43,43,42,42,41,41,41,41,40,40,40,40,39],\"ZT\":[133,127,121,115,110,105,101,96,92,88,84,81,77,74,71,69,66,64,62,59,58,56,54,53,51,50,49,48,47,46,45,44,44,43,42,42,41,41,40,40,40,39,39,39,39,39,39,39],\"UAM\":[133,127,121,115,110,105,101,96,92,88,84,81,77,74,71,69,66,64,62,59,58,56,54,53,51,50,49,48,47,46,45,44,44,43,42,42,41,41,40,40,40,39]},\"reason\":\"COB: 0, Dev: 0.1, BGI: -0.3, ISF: 5.4, CR: 13, Target: 5.5, minPredBG 2.2, minGuardBG 2.1, IOBpredBG 2.2, UAMpredBG 2.2; minGuardBG 2.1<4.0\",\"COB\":0,\"IOB\":0.692,\"duration\":90,\"rate\":0,\"timestamp\":\"2023-01-02T15:29:39.460Z\"}",
            iob = "{\"iob\":0.692,\"basaliob\":-0.411,\"activity\":0.0126,\"time\":\"2023-01-02T15:29:39.460Z\"}",
            enacted = "{\"temp\":\"absolute\",\"bg\":133,\"tick\":-6,\"eventualBG\":67,\"targetBG\":99,\"insulinReq\":0,\"deliverAt\":\"2023-01-02T15:29:33.374Z\",\"sensitivityRatio\":1,\"variable_sens\":97.5,\"predBGs\":{\"IOB\":[133,127,121,116,111,106,101,97,93,89,85,81,78,75,72,69,67,65,62,60,58,57,55,54,52,51,50,49,48,47,46,45,45,44,43,43,42,42,41,41,41,41,40,40,40,40,39],\"ZT\":[133,127,121,115,110,105,101,96,92,88,84,81,77,74,71,69,66,64,62,59,58,56,54,53,51,50,49,48,47,46,45,44,44,43,42,42,41,41,40,40,40,39,39,39,39,39,39,39],\"UAM\":[133,127,121,115,110,105,101,96,92,88,84,81,77,74,71,69,66,64,62,59,58,56,54,53,51,50,49,48,47,46,45,44,44,43,42,42,41,41,40,40,40,39]},\"reason\":\"COB: 0, Dev: 0.1, BGI: -0.3, ISF: 5.4, CR: 13, Target: 5.5, minPredBG 2.2, minGuardBG 2.1, IOBpredBG 2.2, UAMpredBG 2.2; minGuardBG 2.1<4.0\",\"COB\":0,\"IOB\":0.692,\"duration\":90,\"rate\":0,\"timestamp\":\"2023-01-02T15:29:39.460Z\"}",
            device = "openaps://samsung SM-G970F",
            pump = "{\"battery\":{\"percent\":75},\"status\":{\"status\":\"normal\",\"timestamp\":\"2023-01-02T15:20:20.656Z\"},\"extended\":{\"Version\":\"3.1.0.3-dev-e-295e1ad18f-2022.12.24\"," +
                "\"LastBolus\":\"02.01.23 15:24\",\"LastBolusAmount\":\"1\",\"TempBasalAbsoluteRate\":\"0\",\"TempBasalStart\":\"02.01.23 16:20\",\"TempBasalRemaining\":\"55\",\"BaseBasalRate\":\"0" +
                ".41\",\"ActiveProfile\":\"L29_U200 IC\"},\"reservoir\":\"133\",\"clock\":\"2023-01-02T15:25:05.826Z\"}",
            uploaderBattery = 60,
            isCharging = false,
            configuration = "{\"insulin\":5,\"insulinConfiguration\":{},\"sensitivity\":2,\"sensitivityConfiguration\":{\"openapsama_min_5m_carbimpact\":8,\"absorption_cutoff\":4,\"autosens_max\":1.2,\"autosens_min\":0.7},\"overviewConfiguration\":{\"units\":\"mmol\",\"QuickWizard\":\"[]\",\"eatingsoon_duration\":60,\"eatingsoon_target\":4,\"activity_duration\":180,\"activity_target\":7.5,\"hypo_duration\":90,\"hypo_target\":8,\"low_mark\":3.9,\"high_mark\":10,\"statuslights_cage_warning\":72,\"statuslights_cage_critical\":96,\"statuslights_iage_warning\":120,\"statuslights_iage_critical\":150,\"statuslights_sage_warning\":168,\"statuslights_sage_critical\":336,\"statuslights_sbat_warning\":25,\"statuslights_sbat_critical\":5,\"statuslights_bage_warning\":720,\"statuslights_bage_critical\":800,\"statuslights_res_warning\":30,\"statuslights_res_critical\":10,\"statuslights_bat_warning\":50,\"statuslights_bat_critical\":25,\"boluswizard_percentage\":70},\"safetyConfiguration\":{\"age\":\"resistantadult\",\"treatmentssafety_maxbolus\":10,\"treatmentssafety_maxcarbs\":70}}"
        )
        val dataPair = DataSyncSelector.PairDeviceStatus(deviceStatus, 1000)
        // create
        whenever(nsAndroidClient.createDeviceStatus(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("devicestatus", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdDeviceStatuses.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.createDeviceStatus(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsAdd("devicestatus", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdDeviceStatuses.snapshot()).hasSize(2) // still only 1
    }

    // ---- masterReachable (client→master edit/control gating) ----

    private fun buildPlugin(orphanDetector: OrphanDetector): NSClientV3Plugin =
        NSClientV3Plugin(
            aapsLogger, text, preferences, rxBus,
            receiverDelegate, config, dateUtil, dataSyncSelectorV3, persistenceLayer,
            nsClientSource, storeDataForDb, decimalFormatter, l, nsClientRepository, uel,
            mock(), mock(), mock(), orphanDetector, mock(), mock(), profileRepository, nsConnection, nsLoadExecutor, mock(), mock(), mock()
        ).also { extraPlugins += it }

    /** Poll the (WhileSubscribed) flow's value until it settles to [expected]; a live collector keeps it computing. */
    private suspend fun awaitValue(flow: StateFlow<Boolean>, expected: Boolean) =
        withTimeout(2_000) { while (flow.value != expected) delay(10) }

    /** A master device is always reachable for control — the four client-side terms are short-circuited. */
    @Test
    fun masterReachableAlwaysReachableOnMaster() {
        whenever(config.AAPSCLIENT).thenReturn(false)
        val master = buildPlugin(orphanDetector = mock())
        assertThat(master.masterReachable.value).isTrue()
    }

    /**
     * On a client, masterReachable requires ALL of: live WS, a fresh master heartbeat, a current
     * pairing, and not being orphaned. It FAILS CLOSED before the first heartbeat (no optimistic
     * enable at boot) and times out to stale if heartbeats later stop.
     */
    @Test
    fun masterReachableGatedByPairingAuthorizationAndFreshnessOnClient() {
        val fixedNow = 1_700_000_000_000L
        whenever(dateUtil.now()).thenReturn(fixedNow)
        whenever(config.AAPSCLIENT).thenReturn(true)
        val pairedFlow = MutableStateFlow("")            // start UNPAIRED
        val authorizedFlow = MutableStateFlow(true)
        val orphanDetector = mock<OrphanDetector>()
        whenever(orphanDetector.authorized).thenReturn(authorizedFlow)
        whenever(preferences.observe(StringNonKey.NsClientControlClientId)).thenReturn(pairedFlow)
        // pairedFlow (NsClient.pairedFlow) is seeded synchronously from this at construction — start unpaired.
        whenever(preferences.get(StringNonKey.NsClientControlClientId)).thenReturn("")
        // Master's allow-client-control switch, synced master→client — the 5th masterReachable term. Default ON.
        // It is followed through get(), the value in use, so the stub reads the same flow.
        val controlFlow = MutableStateFlow(true)
        whenever(preferences.observe(BooleanKey.AllowClientControl)).thenReturn(controlFlow)
        whenever(preferences.get(BooleanKey.AllowClientControl)).thenAnswer { controlFlow.value }
        whenever(preferences.observe(BooleanKey.GeneralSimpleMode)).thenReturn(MutableStateFlow(false))
        // The client's role (clientRole) is read from the store at construction too.
        whenever(preferences.observe(StringNonKey.NsClientControlRole)).thenReturn(MutableStateFlow(""))
        whenever(preferences.get(StringNonKey.NsClientControlRole)).thenReturn("")

        val client = buildPlugin(orphanDetector)
        // Heartbeat stays 0L until the first batch — the gate FAILS CLOSED at boot (no optimistic enable).
        assertThat(client.lastDevicestatusReceivedAt.value).isEqualTo(0L)
        wsConnectedState.value = true                      // ws term true

        runBlocking {
            val collector = launch(Dispatchers.Default) { client.masterReachable.collect { } }
            try {
                awaitValue(client.masterReachable, false)                         // unpaired + no heartbeat → gated
                pairedFlow.value = "client-id"
                awaitValue(client.masterReachable, false)                         // paired but NO heartbeat yet → stays gated (fail-closed)
                client.bumpDevicestatusHeartbeat(fixedNow - 10 * 60_000L)         // catch-up pulls a STALE historical devicestatus (created 10 min ago)
                awaitValue(client.masterReachable, false)                         // stale heartbeat must NOT unlock (the app-restart-with-offline-master bug)
                client.bumpDevicestatusHeartbeat(fixedNow)                        // a genuinely fresh master heartbeat confirms it alive
                awaitValue(client.masterReachable, true)                          // ws + fresh + paired + authorized
                authorizedFlow.value = false
                awaitValue(client.masterReachable, false)                         // revoked / orphaned → gated
                authorizedFlow.value = true
                awaitValue(client.masterReachable, true)
                controlFlow.value = false
                awaitValue(client.masterReachable, false)                         // master switched OFF client control → gated
                controlFlow.value = true
                awaitValue(client.masterReachable, true)
            } finally {
                collector.cancel()
            }
        }
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddEntries() = runTest {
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
        val dataPair = DataSyncSelector.PairGlucoseValue(glucoseValue, 1000)
        // create
        whenever(nsAndroidClient.createSgv(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("entries", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdGlucoseValues.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateSvg(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("entries", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdGlucoseValues.snapshot()).hasSize(2)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddFood() = runTest {
        val food = FD(
            isValid = true,
            name = "name",
            category = "category",
            subCategory = "subcategory",
            portion = 2.0,
            carbs = BigDecimal.parseString("20.3"),
            fat = BigDecimal.parseString("21.4"),
            protein = BigDecimal.parseString("22.5"),
            energy = 23,
            unit = "g",
            gi = 25,
            ids = IDs(
                nightscoutId = "nightscoutId"
            )
        )
        val dataPair = DataSyncSelector.PairFood(food, 1000)
        // create
        whenever(nsAndroidClient.createFood(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("food", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdFoods.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateFood(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("food", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdFoods.snapshot()).hasSize(2)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddBolus() = runTest {
        val bolus = BS(
            timestamp = 10000,
            isValid = true,
            amount = 1.0,
            type = BS.Type.SMB,
            notes = "aaaa",
            isBasalInsulin = false,
            ids = IDs(
                nightscoutId = "nightscoutId",
                pumpId = 11000,
                pumpType = PumpType.DANA_I,
                pumpSerial = "bbbb"
            ),
            iCfg = someICfg
        )
        val dataPair = DataSyncSelector.PairBolus(bolus, 1000)
        // create
        whenever(nsAndroidClient.createTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdBoluses.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdBoluses.snapshot()).hasSize(2)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddCarbs() = runTest {
        val carbs = CA(
            timestamp = 10000,
            isValid = true,
            amount = 1.0,
            duration = 0,
            notes = "aaaa",
            ids = IDs(
                nightscoutId = "nightscoutId",
                pumpId = 11000,
                pumpType = PumpType.DANA_I,
                pumpSerial = "bbbb"
            )
        )
        val dataPair = DataSyncSelector.PairCarbs(carbs, 1000)
        // create
        whenever(nsAndroidClient.createTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdCarbs.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdCarbs.snapshot()).hasSize(2)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddBolusCalculatorResult() = runTest {
        val bolus = BCR(
            timestamp = 10000,
            isValid = true,
            targetBGLow = 110.0,
            targetBGHigh = 120.0,
            isf = 30.0,
            ic = 2.0,
            bolusIOB = 1.1,
            wasBolusIOBUsed = true,
            basalIOB = 1.2,
            wasBasalIOBUsed = true,
            glucoseValue = 150.0,
            wasGlucoseUsed = true,
            glucoseDifference = 30.0,
            glucoseInsulin = 1.3,
            glucoseTrend = 15.0,
            wasTrendUsed = true,
            trendInsulin = 1.4,
            cob = 24.0,
            wasCOBUsed = true,
            cobInsulin = 1.5,
            carbs = 36.0,
            wereCarbsUsed = true,
            carbsInsulin = 1.6,
            otherCorrection = 1.7,
            wasSuperbolusUsed = true,
            superbolusInsulin = 0.3,
            wasTempTargetUsed = false,
            totalInsulin = 9.1,
            percentageCorrection = 70,
            profileName = " sss",
            note = "ddd",
            ids = IDs(
                nightscoutId = "nightscoutId",
                pumpId = 11000,
                pumpType = PumpType.DANA_I,
                pumpSerial = "bbbb"
            )
        )
        val dataPair = DataSyncSelector.PairBolusCalculatorResult(bolus, 1000)
        // create
        whenever(nsAndroidClient.createTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdBolusCalculatorResults.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdBolusCalculatorResults.snapshot()).hasSize(2)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddEffectiveProfileSwitch() = runTest {
        val profileSwitch = EPS(
            timestamp = 10000,
            isValid = true,
            basalBlocks = effectiveProfile.basalBlocks,
            isfBlocks = effectiveProfile.isfBlocks,
            icBlocks = effectiveProfile.icBlocks,
            targetBlocks = effectiveProfile.targetBlocks,
            glucoseUnit = effectiveProfile.units,
            originalProfileName = "SomeProfile",
            originalCustomizedName = "SomeProfile (150%, 1h)",
            originalTimeshift = 3600000,
            originalPercentage = 150,
            iCfg = someICfg.also {
                it.insulinEndTime = (effectiveProfile.iCfg.dia * 3600 * 1000).toLong()
            },
            ids = IDs(
                nightscoutId = "nightscoutId",
                pumpId = 11000,
                pumpType = PumpType.DANA_I,
                pumpSerial = "bbbb"
            )
        )
        val dataPair = DataSyncSelector.PairEffectiveProfileSwitch(profileSwitch, 1000)
        // create
        whenever(nsAndroidClient.createTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdEffectiveProfileSwitches.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdEffectiveProfileSwitches.snapshot()).hasSize(2)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddProfileSwitch() = runTest {
        val profileSwitch = PS(
            timestamp = 10000,
            isValid = true,
            basalBlocks = effectiveProfile.basalBlocks,
            isfBlocks = effectiveProfile.isfBlocks,
            icBlocks = effectiveProfile.icBlocks,
            targetBlocks = effectiveProfile.targetBlocks,
            glucoseUnit = effectiveProfile.units,
            profileName = "SomeProfile",
            timeshift = 0,
            percentage = 100,
            duration = 0,
            iCfg = someICfg.also {
                it.insulinEndTime = (effectiveProfile.iCfg.dia * 3600 * 1000).toLong()
            },
            ids = IDs(
                nightscoutId = "nightscoutId",
                pumpId = 11000,
                pumpType = PumpType.DANA_I,
                pumpSerial = "bbbb"
            )
        )
        val dataPair = DataSyncSelector.PairProfileSwitch(profileSwitch, 1000)
        // create
        whenever(nsAndroidClient.createTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdProfileSwitches.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdProfileSwitches.snapshot()).hasSize(2)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddExtendedBolus() = runTest {
        val extendedBolus = EB(
            timestamp = 10000,
            isValid = true,
            amount = 2.0,
            isEmulatingTempBasal = false,
            duration = 3600000,
            ids = IDs(
                nightscoutId = "nightscoutId",
                pumpId = 11000,
                pumpType = PumpType.DANA_I,
                pumpSerial = "bbbb"
            )
        )
        val dataPair = DataSyncSelector.PairExtendedBolus(extendedBolus, 1000)
        // create
        whenever(nsAndroidClient.createTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("treatments", dataPair, "1/3", validProfile)
        assertThat(storeDataForDb.nsIdExtendedBoluses.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("treatments", dataPair, "1/3", validProfile)
        assertThat(storeDataForDb.nsIdExtendedBoluses.snapshot()).hasSize(2)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddRunningModeTest() = runTest {
        val runningMode = RM(
            timestamp = 10000,
            isValid = true,
            mode = RM.Mode.DISCONNECTED_PUMP,
            duration = 30000,
            ids = IDs(
                nightscoutId = "nightscoutId",
                pumpId = 11000,
                pumpType = PumpType.DANA_I,
                pumpSerial = "bbbb"
            )
        )
        val dataPair = DataSyncSelector.PairRunningMode(runningMode, 1000)
        // create
        whenever(nsAndroidClient.createTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdRunningModes.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdRunningModes.snapshot()).hasSize(2)
    }

    // ---- 404/400-on-UPDATE bounded retry (NS read-after-write race fix) ----
    // nsUpdate()'s Boolean return is what DataSyncSelectorV3 uses to advance the cursor:
    // false = held (retry next round, cursor NOT advanced), true = advance.

    private fun runningModePair(nsId: String, valid: Boolean = true, syncId: Long = 1000) =
        DataSyncSelector.PairRunningMode(
            RM(timestamp = 10000, isValid = valid, mode = RM.Mode.SUSPENDED_BY_PUMP, duration = 30000, ids = IDs(nightscoutId = nsId)),
            syncId
        )

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `404 on UPDATE of a valid record is retried (cursor held) up to the cap then gives up`() = runTest {
        val dataPair = runningModePair("rm-retry")
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(404, null))
        // first (maxUpdateRetries - 1) attempts -> retry -> false -> cursor NOT advanced
        repeat(4) { assertThat(sut.nsUpdate("treatments", dataPair, "1/3")).isFalse() }
        // cap reached -> give up -> true -> cursor advances (queue not wedged)
        assertThat(sut.nsUpdate("treatments", dataPair, "1/3")).isTrue()
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `two different records 404ing on UPDATE do not thrash the per-id retry counter`() = runTest {
        val a = runningModePair("rm-A", syncId = 1000)
        val b = runningModePair("rm-B", syncId = 1001)
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(404, null))
        // interleaved, as in a single doUpload pass — each id is counted independently
        repeat(4) {
            assertThat(sut.nsUpdate("treatments", a, "1/3")).isFalse()
            assertThat(sut.nsUpdate("treatments", b, "1/3")).isFalse()
        }
        // both reach the cap and give up independently (a single shared slot never would)
        assertThat(sut.nsUpdate("treatments", a, "1/3")).isTrue()
        assertThat(sut.nsUpdate("treatments", b, "1/3")).isTrue()
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `404 on a deletion (invalid record) is not retried`() = runTest {
        val dataPair = runningModePair("rm-del", valid = false)
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(404, null))
        // a successful idempotent delete surfaces as 404 -> must advance immediately, not retry
        assertThat(sut.nsUpdate("treatments", dataPair, "1/3")).isTrue()
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `400 on UPDATE is not retried`() = runTest {
        val dataPair = runningModePair("rm-400")
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(400, null))
        // deterministic bad request -> advance immediately, no pointless retries
        assertThat(sut.nsUpdate("treatments", dataPair, "1/3")).isTrue()
    }

    // NS answers 410 (Gone) to an update of a document that was deleted on NS, and it never takes that update. Held, the
    // same PATCH went out on every sync cycle and nothing after it in the collection was uploaded.
    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `410 on UPDATE of a treatment moves on at once`() = runTest {
        val dataPair = runningModePair("rm-gone")
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(410, null))
        assertThat(sut.nsUpdate("treatments", dataPair, "1/3")).isTrue()
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `410 on UPDATE of a glucose value or a food moves on at once`() = runTest {
        val glucoseValue = GV(
            timestamp = 10000,
            isValid = true,
            raw = 101.0,
            value = 99.0,
            trendArrow = TrendArrow.DOUBLE_UP,
            noise = 1.0,
            sourceSensor = SourceSensor.DEXCOM_G6,
            ids = IDs(nightscoutId = "gv-gone")
        )
        val food = FD(
            isValid = true,
            name = "name",
            category = "category",
            subCategory = "subcategory",
            portion = 2.0,
            carbs = BigDecimal.parseString("20.3"),
            fat = BigDecimal.parseString("21.4"),
            protein = BigDecimal.parseString("22.5"),
            energy = 23,
            unit = "g",
            gi = 25,
            ids = IDs(nightscoutId = "food-gone")
        )
        whenever(nsAndroidClient.updateSvg(anyOrNull())).thenReturn(CreateUpdateResponse(410, null))
        whenever(nsAndroidClient.updateFood(anyOrNull())).thenReturn(CreateUpdateResponse(410, null))
        assertThat(sut.nsUpdate("entries", DataSyncSelector.PairGlucoseValue(glucoseValue, 1000), "1/3")).isTrue()
        assertThat(sut.nsUpdate("food", DataSyncSelector.PairFood(food, 1000), "1/3")).isTrue()
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `a successful UPDATE clears the retry counter and restores the full budget`() = runTest {
        val dataPair = runningModePair("rm-clear")
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(404, null))
        repeat(3) { assertThat(sut.nsUpdate("treatments", dataPair, "1/3")).isFalse() } // count = 3
        // a success resets the per-id counter
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, null))
        assertThat(sut.nsUpdate("treatments", dataPair, "1/3")).isTrue()
        // failing again gets the full budget back: 4 more held attempts, then give up
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(404, null))
        repeat(4) { assertThat(sut.nsUpdate("treatments", dataPair, "1/3")).isFalse() }
        assertThat(sut.nsUpdate("treatments", dataPair, "1/3")).isTrue()
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddTemporaryBasal() = runTest {
        val temporaryBasal = TB(
            timestamp = 10000,
            isValid = true,
            type = TB.Type.NORMAL,
            rate = 2.0,
            isAbsolute = true,
            duration = 3600000,
            ids = IDs(
                nightscoutId = "nightscoutId",
                pumpId = 11000,
                pumpType = PumpType.DANA_I,
                pumpSerial = "bbbb"
            )
        )
        val dataPair = DataSyncSelector.PairTemporaryBasal(temporaryBasal, 1000)
        // create
        whenever(nsAndroidClient.createTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("treatments", dataPair, "1/3", validProfile)
        assertThat(storeDataForDb.nsIdTemporaryBasals.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("treatments", dataPair, "1/3", validProfile)
        assertThat(storeDataForDb.nsIdTemporaryBasals.snapshot()).hasSize(2)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddTemporaryTarget() = runTest {
        val temporaryTarget = TT(
            timestamp = 10000,
            isValid = true,
            reason = TT.Reason.ACTIVITY,
            highTarget = 100.0,
            lowTarget = 99.0,
            duration = 3600000,
            ids = IDs(
                nightscoutId = "nightscoutId",
                pumpId = 11000,
                pumpType = PumpType.DANA_I,
                pumpSerial = "bbbb"
            )
        )
        val dataPair = DataSyncSelector.PairTemporaryTarget(temporaryTarget, 1000)
        // create
        whenever(nsAndroidClient.createTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdTemporaryTargets.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdTemporaryTargets.snapshot()).hasSize(2)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddTherapyEvent() = runTest {
        val therapyEvent = TE(
            timestamp = 10000,
            isValid = true,
            type = TE.Type.ANNOUNCEMENT,
            note = "ccccc",
            enteredBy = "dddd",
            glucose = 101.0,
            glucoseType = TE.MeterType.FINGER,
            glucoseUnit = GlucoseUnit.MGDL,
            duration = 3600000,
            ids = IDs(
                nightscoutId = "nightscoutId",
                pumpId = 11000,
                pumpType = PumpType.DANA_I,
                pumpSerial = "bbbb"
            )
        )
        val dataPair = DataSyncSelector.PairTherapyEvent(therapyEvent, 1000)
        // create
        whenever(nsAndroidClient.createTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdTherapyEvents.snapshot()).hasSize(1)
        // update
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("treatments", dataPair, "1/3")
        assertThat(storeDataForDb.nsIdTherapyEvents.snapshot()).hasSize(2)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun nsAddProfile() = runTest {

        val dataPair = DataSyncSelector.PairProfileStore(getValidProfileStore().getData(), 1000)
        // create
        whenever(nsAndroidClient.createProfileStore(anyOrNull())).thenReturn(CreateUpdateResponse(201, "aaa"))
        sut.nsAdd("profile", dataPair, "1/3")
        // verify(dataSyncSelectorV3, Times(1)).confirmLastProfileStore(1000)
        // verify(dataSyncSelectorV3, Times(1)).processChangedProfileStore()
        // update
        whenever(nsAndroidClient.updateTreatment(anyOrNull())).thenReturn(CreateUpdateResponse(200, "aaa"))
        sut.nsUpdate("profile", dataPair, "1/3")
        // verify(dataSyncSelectorV3, Times(2)).confirmLastProfileStore(1000)
        // verify(dataSyncSelectorV3, Times(2)).processChangedProfileStore()
    }

    @Test
    fun `resetToFullSync should clear sync timestamps and reset initialLoadFinished flag`() = runTest {
        // Arrange
        // 1. Set the plugin's state to a "synced" status to ensure the reset works.
        sut.initialLoadFinished = true
        sut.lastLoadedSrvModified = LastModified(
            LastModified.Collections().apply {
                treatments = 1672531200000L // Jan 1, 2023
                devicestatus = 1672531200000L
                profile = 1672531200000L
                food = 1672531200000L
                entries = 1672531200000L
            }
        )
        sut.firstLoadContinueTimestamp = sut.lastLoadedSrvModified

        // 2. Define the expected state after reset (an empty LastModified object as a JSON string).
        val expectedEmptyLastModifiedJson = "{\"collections\":{}}"

        // Act
        sut.resetToFullSync()

        // Assert
        // 1. Verify the in-memory flags and objects are reset to their default states.
        assertThat(sut.initialLoadFinished).isFalse()
        assertThat(sut.fullSyncRequested.load()).isTrue()
        assertThat(sut.lastLoadedSrvModified.collections.treatments).isEqualTo(0L)
        assertThat(sut.firstLoadContinueTimestamp.collections.treatments).isEqualTo(0L)

        // 2. Verify that the empty state was written to preferences to make the reset persistent.
        verify(preferences).put(NsclientStringKey.V3LastModified, expectedEmptyLastModifiedJson)
        verify(dataSyncSelectorV3).resetToNextFullSync()
    }

    @Test
    fun `isFirstLoad returns true when collection timestamp is 0`() {
        // Arrange
        // The plugin is initialized with lastLoadedSrvModified where all timestamps are 0L by default.
        // So, no extra arrangement is needed.

        // Act & Assert
        // Verify that isFirstLoad returns true for all collections in the initial state.
        assertThat(sut.isFirstLoad(NsClient.Collection.ENTRIES)).isTrue()
        assertThat(sut.isFirstLoad(NsClient.Collection.TREATMENTS)).isTrue()
        assertThat(sut.isFirstLoad(NsClient.Collection.FOODS)).isTrue()
        assertThat(sut.isFirstLoad(NsClient.Collection.PROFILE)).isTrue()
    }

    @Test
    fun `isFirstLoad returns false when collection timestamp is greater than 0`() {
        // Arrange
        // Set a "synced" state where all collection timestamps are non-zero.
        val collectionsWithData =
            LastModified.Collections().apply {
                treatments = 1672531200000L // Jan 1, 2023
                devicestatus = 1672531200000L
                profile = 1672531200000L
                food = 1672531200000L
                entries = 1672531200000L
            }

        sut.lastLoadedSrvModified = LastModified(collectionsWithData)

        // Act & Assert
        // Verify that isFirstLoad now returns false for all collections.
        assertThat(sut.isFirstLoad(NsClient.Collection.ENTRIES)).isFalse()
        assertThat(sut.isFirstLoad(NsClient.Collection.TREATMENTS)).isFalse()
        assertThat(sut.isFirstLoad(NsClient.Collection.FOODS)).isFalse()
        assertThat(sut.isFirstLoad(NsClient.Collection.PROFILE)).isFalse()
    }

    @Test
    fun `isFirstLoad returns correct value for mixed state`() {
        // Arrange
        // Set a state where only Treatments and Profile have been synced. Entries and Foods have not.
        val collectionsWithData = LastModified.Collections(
            entries = 0L, // Not synced
            treatments = 1672531200001L, // Synced
            food = 0L, // Not synced
            profile = 1672531200003L // Synced
        )
        sut.lastLoadedSrvModified = LastModified(collectionsWithData)

        // Act & Assert
        // Verify the result for each collection individually.
        assertThat(sut.isFirstLoad(NsClient.Collection.ENTRIES)).isTrue()
        assertThat(sut.isFirstLoad(NsClient.Collection.TREATMENTS)).isFalse()
        assertThat(sut.isFirstLoad(NsClient.Collection.FOODS)).isTrue()
        assertThat(sut.isFirstLoad(NsClient.Collection.PROFILE)).isFalse()
    }

    /**
     * A phone saved the food time as "foods" before #5675. A strict read of that text failed, and the plugin did not
     * start at all. The old value was a counter, not a time, so it is dropped and the food is loaded again.
     */
    @Test
    fun `saved load times with the old foods key are read, the food time starts from zero`() {
        whenever(preferences.get(NsclientStringKey.V3LastModified))
            .thenReturn("""{"collections":{"devicestatus":4,"entries":1,"profile":3,"treatments":2,"foods":98,"settings":5}}""")

        val read = sut.readLastLoadedSrvModified()

        assertThat(read.collections.entries).isEqualTo(1)
        assertThat(read.collections.treatments).isEqualTo(2)
        assertThat(read.collections.profile).isEqualTo(3)
        assertThat(read.collections.devicestatus).isEqualTo(4)
        assertThat(read.collections.settings).isEqualTo(5)
        assertThat(read.collections.food).isEqualTo(0)
    }

    @Test
    fun `saved load times that cannot be read give zero times, not a crash`() {
        whenever(preferences.get(NsclientStringKey.V3LastModified)).thenReturn("not json")

        assertThat(sut.readLastLoadedSrvModified()).isEqualTo(LastModified(LastModified.Collections()))
    }

    @Test
    fun `updateLatestBgReceivedIfNewer SETS timestamp during a first load`() {
        // Arrange
        // 1. Ensure isFirstLoad(ENTRIES) will return true. The default initial state is 0L, so no setup is needed.
        val latestReceivedTimestamp = 1672531200000L // Jan 1, 2023
        assertThat(sut.isFirstLoad(NsClient.Collection.ENTRIES)).isTrue()
        assertThat(sut.firstLoadContinueTimestamp.collections.entries).isEqualTo(0L)

        // Act
        sut.updateLatestBgReceivedIfNewer(latestReceivedTimestamp)

        // Assert
        // Verify that the firstLoadContinueTimestamp for entries was updated.
        assertThat(sut.firstLoadContinueTimestamp.collections.entries).isEqualTo(latestReceivedTimestamp)
    }

    @Test
    fun `updateLatestBgReceivedIfNewer IGNORES timestamp after a first load`() {
        // Arrange
        // 1. Set a state where ENTRIES have already been synced.
        val initialTimestamp = 1672531200000L
        sut.lastLoadedSrvModified = LastModified(
            LastModified.Collections(entries = initialTimestamp)
        )
        val newTimestamp = initialTimestamp + 1000L
        assertThat(sut.isFirstLoad(NsClient.Collection.ENTRIES)).isFalse()

        // Act
        sut.updateLatestBgReceivedIfNewer(newTimestamp)

        // Assert
        // Verify that the firstLoadContinueTimestamp for entries remains unchanged (at its default 0L).
        assertThat(sut.firstLoadContinueTimestamp.collections.entries).isEqualTo(0L)
    }

    @Test
    fun `updateLatestTreatmentReceivedIfNewer SETS timestamp during a first load`() {
        // Arrange
        // 1. Ensure isFirstLoad(TREATMENTS) will return true.
        val latestReceivedTimestamp = 1672541200000L
        assertThat(sut.isFirstLoad(NsClient.Collection.TREATMENTS)).isTrue()
        assertThat(sut.firstLoadContinueTimestamp.collections.treatments).isEqualTo(0L)

        // Act
        sut.updateLatestTreatmentReceivedIfNewer(latestReceivedTimestamp)

        // Assert
        // Verify that the firstLoadContinueTimestamp for treatments was updated.
        assertThat(sut.firstLoadContinueTimestamp.collections.treatments).isEqualTo(latestReceivedTimestamp)
    }

    @Test
    fun `updateLatestTreatmentReceivedIfNewer IGNORES timestamp after a first load`() {
        // Arrange
        // 1. Set a state where TREATMENTS have already been synced.
        val initialTimestamp = 1672541200000L
        sut.lastLoadedSrvModified = LastModified(
            LastModified.Collections(treatments = initialTimestamp)
        )
        val newTimestamp = initialTimestamp + 1000L
        assertThat(sut.isFirstLoad(NsClient.Collection.TREATMENTS)).isFalse()

        // Act
        sut.updateLatestTreatmentReceivedIfNewer(newTimestamp)

        // Assert
        // Verify that the firstLoadContinueTimestamp for treatments remains unchanged (at its default 0L).
        assertThat(sut.firstLoadContinueTimestamp.collections.treatments).isEqualTo(0L)
    }

    /** There is no upload switch any more: an enabled plugin always passes the acknowledgement on, also on a master. */
    /**
     * A round that WorkManager kept from a killed process ran on in the new one. It marked the first load as done, and
     * the start round queued behind it was skipped, so nothing missed while the app was down was loaded.
     */
    @Test
    fun `start cancels a round left by an earlier process before it connects`() {
        whenever(preferences.get(NsclientStringKey.V3LastModified))
            .thenReturn(Json.encodeToString(LastModified.serializer(), LastModified(LastModified.Collections())))
        whenever(receiverDelegate.blockingReason).thenReturn("Block")

        sut.setPluginEnabledBlocking(PluginType.SYNC, true)

        val order = inOrder(nsLoadExecutor, nsConnection)
        order.verify(nsLoadExecutor).cancel()
        order.verify(nsConnection).start(any())
    }

    @Test
    fun `handleClearAlarm always delegates to the connection when the plugin is enabled`() {
        // Arrange
        //1. Mock the original alarm object
        val mockAlarm: NSAlarm = mock()
        val silenceDuration = T.mins(15).msecs()
        val lastModified = Json.encodeToString(LastModified.serializer(), LastModified(LastModified.Collections()))

        // 2. Ensure the plugin is enabled, on a master.
        whenever(config.AAPSCLIENT).thenReturn(false)
        whenever(preferences.get(NsclientStringKey.V3LastModified)).thenReturn(lastModified)
        whenever(receiverDelegate.blockingReason).thenReturn("Block")
        sut.setPluginEnabledBlocking(PluginType.SYNC, true)

        // Act
        sut.handleClearAlarm(mockAlarm, silenceDuration)

        // Assert
        // Verify that the call was passed through to the connection with the correct parameters.
        verify(nsConnection).acknowledgeAlarm(mockAlarm, silenceDuration)
    }

    @Test
    fun `handleClearAlarm does nothing when plugin is disabled`() {
        // Arrange
        val mockAlarm: NSAlarm = mock()
        val silenceDuration = T.mins(15).msecs()
        val lastModified = Json.encodeToString(LastModified.serializer(), LastModified(LastModified.Collections()))

        // 2. Ensure the plugin is disabled.
        whenever(preferences.get(NsclientStringKey.V3LastModified)).thenReturn(lastModified)
        whenever(receiverDelegate.blockingReason).thenReturn("Block")
        sut.setPluginEnabledBlocking(PluginType.SYNC, false)

        // Act
        sut.handleClearAlarm(mockAlarm, silenceDuration)

        // Assert
        // Verify that the service was never called.
        verify(nsConnection, never()).acknowledgeAlarm(any(), any())
    }

    // ---- websocketNeeded: which phone keeps a websocket to Nightscout ----

    /** Sets the three things websocketNeeded is made of. */
    private fun websocketInputs(client: Boolean, clientControl: Boolean, nsIsBgSource: Boolean) {
        whenever(config.AAPSCLIENT).thenReturn(client)
        whenever(preferences.get(BooleanKey.AllowClientControl)).thenReturn(clientControl)
        whenever(nsClientSource.isEnabled()).thenReturn(nsIsBgSource)
    }

    @Test
    fun `a client always needs a websocket`() {
        websocketInputs(client = true, clientControl = false, nsIsBgSource = false)

        assertThat(sut.websocketNeeded).isTrue()
    }

    @Test
    fun `a master with client control needs a websocket`() {
        websocketInputs(client = false, clientControl = true, nsIsBgSource = false)

        assertThat(sut.websocketNeeded).isTrue()
    }

    @Test
    fun `a master with Nightscout as BG source needs a websocket`() {
        websocketInputs(client = false, clientControl = false, nsIsBgSource = true)

        assertThat(sut.websocketNeeded).isTrue()
    }

    @Test
    fun `a master without client control and with another BG source needs no websocket`() {
        websocketInputs(client = false, clientControl = false, nsIsBgSource = false)

        assertThat(sut.websocketNeeded).isFalse()
    }

    // ---- needsPolling ----

    /** Without a needed websocket the master polls, also when a socket still reports itself connected. */
    @Test
    fun `needsPolling is true when no websocket is needed`() {
        websocketInputs(client = false, clientControl = false, nsIsBgSource = false)
        whenever(nsConnection.supportsWebsocket).thenReturn(true)
        wsConnectedState.value = true

        assertThat(sut.needsPolling()).isTrue()
    }

    @Test
    fun `needsPolling follows the socket when a websocket is needed`() {
        websocketInputs(client = false, clientControl = true, nsIsBgSource = false)
        whenever(nsConnection.supportsWebsocket).thenReturn(true)

        wsConnectedState.value = true
        assertThat(sut.needsPolling()).isFalse()

        wsConnectedState.value = false
        assertThat(sut.needsPolling()).isTrue()
    }

    /** A platform without websockets would otherwise wait for pushes that never come. */
    @Test
    fun `needsPolling is true on a platform without websockets`() {
        websocketInputs(client = true, clientControl = false, nsIsBgSource = false)
        whenever(nsConnection.supportsWebsocket).thenReturn(false)
        wsConnectedState.value = true

        assertThat(sut.needsPolling()).isTrue()
    }

    // ---- status line ----

    @Test
    fun `status shows the websocket state when a websocket is needed`() {
        websocketInputs(client = true, clientControl = false, nsIsBgSource = false)
        whenever(receiverDelegate.allowed).thenReturn(true)

        whenever(nsConnection.socketConnected).thenReturn(true)
        assertThat(sut.status).isEqualTo(text.gs(InterfacesStrings.confirmation_line, "WS", text.gs(InterfacesStrings.connected)))

        whenever(nsConnection.socketConnected).thenReturn(false)
        assertThat(sut.status).isEqualTo(text.gs(InterfacesStrings.confirmation_line, "WS", text.gs(SyncStrings.not_connected)))
    }

    @Test
    fun `status does not show the websocket when none is needed`() {
        websocketInputs(client = false, clientControl = false, nsIsBgSource = false)
        whenever(receiverDelegate.allowed).thenReturn(true)
        whenever(nsConnection.socketConnected).thenReturn(true)

        assertThat(sut.status).doesNotContain("WS")
    }
}
