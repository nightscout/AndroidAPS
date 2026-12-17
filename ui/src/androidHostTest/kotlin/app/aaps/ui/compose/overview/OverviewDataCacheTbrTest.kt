package app.aaps.ui.compose.overview

import app.aaps.core.data.aps.BasalData
import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.TB
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.aps.AutosensDataStore
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.InitProgress
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.graph.GraphConfig
import app.aaps.core.interfaces.overview.graph.GraphConfigRepository
import app.aaps.core.interfaces.overview.graph.TbrDisplayData
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.interfaces.rx.events.EventBucketedDataCreated
import app.aaps.core.interfaces.ui.UiRestartImpl
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.interfaces.utils.TrendCalculator
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.interfaces.workflow.CalculationSignals
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.reflect.KClass

/**
 * When the TBR chip is read again without a write of a TBR row (#5744).
 *
 * The chip shows the TBR as a share of the profile basal, so the share changes also when only the
 * profile basal changes. No test here emits a TB change: each one proves that another trigger is enough.
 *
 * runBlocking, not runTest: the cache works on the real IO dispatcher, which virtual time cannot reach.
 */
internal class OverviewDataCacheTbrTest {

    private val persistenceLayer: PersistenceLayer = mock()
    private val profileFunction: ProfileFunction = mock()
    private val iobCobCalculator: IobCobCalculator = mock()

    private val epsChanges = MutableSharedFlow<List<EPS>>()
    private val bucketedDataCreated = MutableSharedFlow<EventBucketedDataCreated>()

    // What the next read of the chip finds. Volatile: the cache reads them on another thread.
    @Volatile private var basalData = BasalData()
    @Volatile private var activeTb: TB? = null

    private lateinit var sut: OverviewDataCacheImpl

    @BeforeEach
    fun setUp(): Unit = runBlocking {
        val dateUtil: DateUtil = mock()
        whenever(dateUtil.now()).thenReturn(NOW)
        val config: Config = mock()
        whenever(config.initProgressFlow).thenReturn(MutableStateFlow(InitProgress(done = true)))
        val graphConfigRepository: GraphConfigRepository = mock()
        whenever(graphConfigRepository.graphConfigFlow).thenReturn(MutableStateFlow(GraphConfig()))
        val signals: CalculationSignals = mock()
        whenever(signals.progress).thenReturn(MutableStateFlow(100))
        val preferences: Preferences = mock()
        whenever(preferences.observe(StringKey.GeneralUnits)).thenReturn(MutableStateFlow(""))
        whenever(preferences.observe(UnitDoubleKey.OverviewHighMark)).thenReturn(MutableStateFlow(180.0))
        whenever(preferences.observe(UnitDoubleKey.OverviewLowMark)).thenReturn(MutableStateFlow(72.0))
        val profileUtil: ProfileUtil = mock()
        whenever(profileUtil.toTargetRangeString(any(), any(), any(), any())).thenReturn("100")
        val rxBus: RxBus = mock()
        whenever(rxBus.toFlow(any<KClass<Event>>())).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventBucketedDataCreated::class)).thenReturn(bucketedDataCreated)

        whenever(persistenceLayer.observeChanges(any<KClass<*>>())).thenReturn(emptyFlow())
        whenever(persistenceLayer.observeChanges(EPS::class)).thenReturn(epsChanges)
        whenever(persistenceLayer.databaseClearedFlow).thenReturn(emptyFlow())
        whenever(persistenceLayer.getTemporaryBasalActiveAt(any())).thenAnswer { activeTb }
        whenever(profileFunction.getProfile()).thenReturn(mock<EffectiveProfile>())
        whenever(profileFunction.getProfileName()).thenReturn("Test")
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MGDL)
        whenever(iobCobCalculator.ads).thenReturn(mock<AutosensDataStore>())
        whenever(iobCobCalculator.getBasalData(any(), any())).thenAnswer { basalData }

        basalData = running(tbr = 0.6, profile = 0.4)
        activeTb = tb(start = NOW - T.mins(5).msecs())
        sut = OverviewDataCacheImpl(
            aapsLogger = mock<AAPSLogger>(),
            persistenceLayer = persistenceLayer,
            processedTbrEbData = mock<ProcessedTbrEbData>(),
            profileUtil = profileUtil,
            profileFunction = profileFunction,
            preferences = preferences,
            graphConfigRepository = graphConfigRepository,
            dateUtil = dateUtil,
            trendCalculator = mock<TrendCalculator>(),
            iobCobCalculatorProvider = { iobCobCalculator },
            glucoseStatusProvider = mock<GlucoseStatusProvider>(),
            loop = mock<Loop>(),
            config = config,
            processedDeviceStatusData = mock<ProcessedDeviceStatusData>(),
            rxBus = rxBus,
            activePlugin = mock<ActivePlugin>(),
            decimalFormatter = mock<DecimalFormatter>(),
            translator = mock<Translator>(),
            rh = mock<TextResolver>(),
            uiRestart = UiRestartImpl(),
            fabricPrivacy = mock<FabricPrivacy>(),
            signals = signals,
            observeDatabase = true
        )
        // The first read is done, and the observers under test listen. An emission before that is lost.
        assertThat(awaitTbr { true }.percent).isEqualTo(150)
        withTimeout(TIMEOUT) {
            epsChanges.subscriptionCount.first { it > 0 }
            bucketedDataCreated.subscriptionCount.first { it > 0 }
        }
    }

    @Test
    fun `a profile switch gives the percent of the new profile`() = runBlocking<Unit> {
        // The switch to 50 percent halves the profile basal. The TBR in U per hour stays.
        basalData = running(tbr = 0.6, profile = 0.2)

        epsChanges.emit(listOf(mock<EPS>()))

        assertThat(awaitTbr { it.percent != 150 }.percent).isEqualTo(300)
    }

    @Test
    fun `a new BG gives the percent of the scheduled basal that is valid now`() = runBlocking<Unit> {
        // The schedule went from 0.4 to 0.8 U per hour, so the same TBR is now below the profile.
        basalData = running(tbr = 0.6, profile = 0.8)

        bucketedDataCreated.emit(EventBucketedDataCreated())

        val shown = awaitTbr { it.percent != 150 }
        assertThat(shown.percent).isEqualTo(75)
        assertThat(shown.state).isEqualTo(TbrState.LOW)
    }

    @Test
    fun `a new BG finds the TBR that started after the last read`() = runBlocking<Unit> {
        // The pump clock is ahead of the phone: at the read after the write no TBR runs yet.
        basalData = BasalData().apply { basal = 0.4; tempBasalAbsolute = 0.4 }
        activeTb = null
        sut.refreshTbr()
        assertThat(awaitTbr { it.percent != 150 }.state).isEqualTo(TbrState.NONE)

        // Then the TBR starts. Nothing is written at that moment.
        basalData = running(tbr = 0.0, profile = 0.4)
        activeTb = tb(start = NOW)
        bucketedDataCreated.emit(EventBucketedDataCreated())

        val shown = awaitTbr { it.state != TbrState.NONE }
        assertThat(shown).isEqualTo(TbrDisplayData(state = TbrState.LOW, timestamp = NOW, duration = T.mins(30).msecs(), percent = 0))
    }

    private suspend fun awaitTbr(condition: (TbrDisplayData) -> Boolean): TbrDisplayData =
        withTimeout(TIMEOUT) { sut.tbrFlow.filterNotNull().first(condition) }

    private fun running(tbr: Double, profile: Double) = BasalData().apply {
        isTempBasalRunning = true
        tempBasalAbsolute = tbr
        basal = profile
    }

    private fun tb(start: Long) =
        TB(timestamp = start, type = TB.Type.NORMAL, isAbsolute = true, rate = 0.6, duration = T.mins(30).msecs())

    private companion object {

        const val NOW = 1_000_000_000L
        /** Only a failing test waits this long. The first mocks of a run alone can take several seconds. */
        const val TIMEOUT = 30_000L
    }
}
