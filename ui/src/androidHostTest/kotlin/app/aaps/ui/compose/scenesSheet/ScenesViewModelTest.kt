package app.aaps.ui.compose.scenesSheet

import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.RM
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.automation.Automation
import app.aaps.core.interfaces.automation.AutomationEvent
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.rx.events.EventLoopUpdateGui
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.interfaces.scenes.SceneActions
import app.aaps.core.interfaces.scenes.SceneCardSource
import app.aaps.core.interfaces.scenes.SceneCardState
import app.aaps.core.interfaces.scenes.SceneStore
import app.aaps.core.interfaces.scenes.SceneValues
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.CoreUiStrings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.whenever

/** What the card shows is tested with its source, in `SceneCardSourceImplTest`. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ScenesViewModelTest {

    @Mock private lateinit var automation: Automation
    @Mock private lateinit var activePlugin: ActivePlugin
    @Mock private lateinit var loop: Loop
    @Mock private lateinit var profileFunction: ProfileFunction
    @Mock private lateinit var config: Config
    @Mock private lateinit var rxBus: RxBus
    @Mock private lateinit var sceneRepository: SceneStore
    @Mock private lateinit var sceneActions: SceneActions
    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var nsClient: NsClient
    @Mock private lateinit var activeSceneSync: ActiveSceneSync
    @Mock private lateinit var smbSwitch: SmbSwitch
    @Mock private lateinit var profileUtil: ProfileUtil
    @Mock private lateinit var sceneCardSource: SceneCardSource
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var pump: PumpWithConcentration

    private val dispatcher = StandardTestDispatcher()
    private val now = 1_000_000_000L
    private val masterReachable = MutableStateFlow(true)
    private lateinit var sut: ScenesViewModel

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        // StandardTestDispatcher does NOT run the init{}-launched refreshState() coroutine (no advanceUntilIdle),
        // so construction stays clean and we assert the default uiState. The cold flow chains built by
        // setupEventListeners() are, however, wired synchronously and must be stubbed to non-null flows.
        Dispatchers.setMain(dispatcher)
        whenever(nsClient.masterReachable).thenReturn(masterReachable)
        whenever(nsClient.masterControlAllowed).thenReturn(MutableStateFlow(true))
        whenever(automation.events).thenReturn(MutableStateFlow<List<AutomationEvent>>(emptyList()))
        whenever(sceneRepository.scenesFlow).thenReturn(MutableStateFlow(""))
        whenever(rxBus.toFlow(EventRefreshOverview::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventPumpStatusChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventLoopUpdateGui::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventInitializationChanged::class)).thenReturn(emptyFlow())
        whenever(activeSceneSync.activeSceneState).thenReturn(MutableStateFlow(null))
        whenever(smbSwitch.observe()).thenReturn(emptyFlow())
        // What a refresh reads
        whenever(dateUtil.now()).thenReturn(now)
        runBlocking { whenever(loop.runningMode()).thenReturn(RM.Mode.CLOSED_LOOP) }
        whenever(activePlugin.activePump).thenReturn(pump)
        whenever(pump.isInitialized()).thenReturn(true)
        sut = ScenesViewModel(
            automation, activePlugin, loop, profileFunction, config, rxBus,
            sceneRepository, sceneActions, rh, nsClient, activeSceneSync, smbSwitch, profileUtil, sceneCardSource, dateUtil
        )
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private suspend fun refreshed(): SceneCardState? {
        sut.refreshState()
        dispatcher.scheduler.advanceUntilIdle()
        return sut.uiState.value.sceneCard
    }

    private fun card(disabledReason: String? = null) = SceneCardState(
        ongoing = true,
        name = "Ongoing",
        iconKey = "icon",
        base = SceneValues(endsAt = null, percentage = 100, targetMgdl = null, smb = true),
        units = GlucoseUnit.MGDL,
        startTargetMgdl = 100.0,
        disabledReason = disabledReason
    )

    @Test
    fun `default uiState has no items and no scene items`() {
        val state = sut.uiState.value
        assertThat(state.items).isEmpty()
        assertThat(state.sceneItems).isEmpty()
        assertThat(state.sceneCard).isNull()
    }

    @Test
    fun `no card when the source has none`() = runTest(dispatcher) {
        whenever(sceneCardSource.card()).thenReturn(null)

        assertThat(refreshed()).isNull()
    }

    @Test
    fun `the card is the card of the source`() = runTest(dispatcher) {
        whenever(sceneCardSource.card()).thenReturn(card())

        assertThat(refreshed()).isEqualTo(card())
    }

    /** On a client the master must be reachable: the card says why it cannot apply */
    @Test
    fun `with the master offline nothing can be applied`() = runTest(dispatcher) {
        whenever(sceneCardSource.card()).thenReturn(card())
        whenever(rh.gs(CoreUiStrings.scene_lock_reason_master_offline)).thenReturn("Master offline")
        masterReachable.value = false

        assertThat(refreshed()!!.disabledReason).isEqualTo("Master offline")
    }

    @Test
    fun `the master offline comes before the reason of the source`() = runTest(dispatcher) {
        whenever(sceneCardSource.card()).thenReturn(card(disabledReason = "Pump disconnected"))
        whenever(rh.gs(CoreUiStrings.scene_lock_reason_master_offline)).thenReturn("Master offline")
        masterReachable.value = false

        assertThat(refreshed()!!.disabledReason).isEqualTo("Master offline")
    }

    @Test
    fun `the reason of the source stays while the master is reachable`() = runTest(dispatcher) {
        whenever(sceneCardSource.card()).thenReturn(card(disabledReason = "Pump disconnected"))

        assertThat(refreshed()!!.disabledReason).isEqualTo("Pump disconnected")
    }
}
