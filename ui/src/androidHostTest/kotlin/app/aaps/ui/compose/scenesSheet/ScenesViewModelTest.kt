package app.aaps.ui.compose.scenesSheet

import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneAction
import app.aaps.core.data.model.TT
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.automation.Automation
import app.aaps.core.interfaces.automation.AutomationEvent
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.EffectiveProfile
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
import app.aaps.core.interfaces.scenes.SceneStore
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
    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var profile: EffectiveProfile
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
        whenever(profile.percentage).thenReturn(100)
        whenever(profile.getTargetMgdl()).thenReturn(100.0)
        whenever(profileUtil.units).thenReturn(GlucoseUnit.MGDL)
        whenever(smbSwitch.inForce()).thenReturn(SmbSwitch.State(isOn = true, sceneName = null))
        whenever(rh.gs(CoreUiStrings.scene_ongoing)).thenReturn("Ongoing")
        sut = ScenesViewModel(
            automation, activePlugin, loop, profileFunction, config, rxBus,
            sceneRepository, sceneActions, rh, nsClient, activeSceneSync, smbSwitch, profileUtil, persistenceLayer, dateUtil
        )
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private suspend fun refreshed(): SceneCardState? {
        sut.refreshState()
        dispatcher.scheduler.advanceUntilIdle()
        return sut.uiState.value.sceneCard
    }

    private fun running(scene: Scene, durationMs: Long = T.hours(1).msecs()) {
        whenever(activeSceneSync.getActiveState()).thenReturn(ActiveSceneState(scene = scene, activatedAt = now - T.mins(10).msecs(), durationMs = durationMs))
    }

    @Test
    fun `default uiState has no items and no scene items`() {
        val state = sut.uiState.value
        assertThat(state.items).isEmpty()
        assertThat(state.sceneItems).isEmpty()
        assertThat(state.sceneCard).isNull()
    }

    @Test
    fun `no card before there is a profile`() = runTest(dispatcher) {
        whenever(profileFunction.getProfile()).thenReturn(null)

        assertThat(refreshed()).isNull()
    }

    /** The card shows what the running scene sets */
    @Test
    fun `the card of a running scene shows its values`() = runTest(dispatcher) {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        running(
            Scene(
                id = "s1", name = "Sport", icon = "exercise", actions = listOf(
                    SceneAction.ProfileSwitch(profileName = "", percentage = 80),
                    SceneAction.TempTarget(reason = TT.Reason.ACTIVITY, targetMgdl = 140.0),
                    SceneAction.SmbToggle(enabled = false)
                )
            )
        )

        val card = refreshed()!!

        assertThat(card.ongoing).isFalse()
        assertThat(card.name).isEqualTo("Sport")
        assertThat(card.base).isEqualTo(SceneValues(endsAt = now + T.mins(50).msecs(), percentage = 80, targetMgdl = 140.0, smb = false))
        assertThat(card.disabledReason).isNull()
    }

    /** What the scene does not set shows what applies now; a target it does not set shows none */
    @Test
    fun `a value the scene does not set shows what applies now`() = runTest(dispatcher) {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        running(Scene(id = "s1", name = "Sport", actions = listOf(SceneAction.LoopModeChange(mode = RM.Mode.OPEN_LOOP))), durationMs = 0)

        assertThat(refreshed()!!.base).isEqualTo(SceneValues(endsAt = null, percentage = 100, targetMgdl = null, smb = true))
    }

    /** With no scene running, the card starts the Ongoing scene from what the phone has now */
    @Test
    fun `with no scene running the card starts the ongoing scene`() = runTest(dispatcher) {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        whenever(activeSceneSync.getActiveState()).thenReturn(null)
        val tempTarget = TT(timestamp = now - 1, duration = T.hours(1).msecs(), reason = TT.Reason.EATING_SOON, lowTarget = 90.0, highTarget = 90.0)
        whenever(persistenceLayer.getTemporaryTargetActiveAt(now)).thenReturn(tempTarget)

        val card = refreshed()!!

        assertThat(card.ongoing).isTrue()
        assertThat(card.name).isEqualTo("Ongoing")
        assertThat(card.iconKey).isEqualTo(Scene.ONGOING_ICON)
        assertThat(card.base).isEqualTo(SceneValues(endsAt = null, percentage = 100, targetMgdl = 90.0, smb = true))
    }

    @Test
    fun `an ended scene is not running, so the card starts the ongoing scene`() = runTest(dispatcher) {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        whenever(activeSceneSync.getActiveState())
            .thenReturn(ActiveSceneState(scene = Scene(id = "s1", name = "Sport"), activatedAt = now - T.hours(2).msecs(), durationMs = T.hours(1).msecs()))

        assertThat(refreshed()!!.ongoing).isTrue()
    }

    /** On a client the master must be reachable: the card says why it cannot apply */
    @Test
    fun `with the master offline nothing can be applied`() = runTest(dispatcher) {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        running(Scene(id = "s1", name = "Sport", actions = listOf(SceneAction.SmbToggle(enabled = false))))
        whenever(rh.gs(CoreUiStrings.scene_lock_reason_master_offline)).thenReturn("Master offline")
        masterReachable.value = false

        assertThat(refreshed()!!.disabledReason).isEqualTo("Master offline")
    }

    @Test
    fun `the ongoing scene cannot start while the pump is disconnected`() = runTest(dispatcher) {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        whenever(activeSceneSync.getActiveState()).thenReturn(null)
        whenever(loop.runningMode()).thenReturn(RM.Mode.DISCONNECTED_PUMP)
        whenever(rh.gs(InterfacesStrings.pump_disconnected)).thenReturn("Pump disconnected")

        assertThat(refreshed()!!.disabledReason).isEqualTo("Pump disconnected")
    }
}
