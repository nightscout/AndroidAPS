package app.aaps.implementation.scenes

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
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.interfaces.scenes.SceneValues
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.CoreUiStrings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.whenever

internal class SceneCardSourceImplTest {

    @Mock private lateinit var profileFunction: ProfileFunction
    @Mock private lateinit var activeSceneSync: ActiveSceneSync
    @Mock private lateinit var smbSwitch: SmbSwitch
    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var profileUtil: ProfileUtil
    @Mock private lateinit var loop: Loop
    @Mock private lateinit var activePlugin: ActivePlugin
    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var profile: EffectiveProfile
    @Mock private lateinit var pump: PumpWithConcentration

    private val now = 1_000_000_000L
    private lateinit var sut: SceneCardSourceImpl

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        whenever(dateUtil.now()).thenReturn(now)
        runBlocking { whenever(loop.runningMode()).thenReturn(RM.Mode.CLOSED_LOOP) }
        whenever(activePlugin.activePump).thenReturn(pump)
        whenever(pump.isInitialized()).thenReturn(true)
        whenever(profile.percentage).thenReturn(100)
        whenever(profile.getTargetMgdl()).thenReturn(100.0)
        whenever(profileUtil.units).thenReturn(GlucoseUnit.MGDL)
        whenever(smbSwitch.inForce()).thenReturn(SmbSwitch.State(isOn = true, sceneName = null))
        whenever(rh.gs(CoreUiStrings.scene_ongoing)).thenReturn("Ongoing")
        sut = SceneCardSourceImpl(profileFunction, activeSceneSync, smbSwitch, persistenceLayer, profileUtil, loop, activePlugin, rh, dateUtil)
    }

    private fun running(scene: Scene, durationMs: Long = T.hours(1).msecs()) {
        whenever(activeSceneSync.getActiveState()).thenReturn(ActiveSceneState(scene = scene, activatedAt = now - T.mins(10).msecs(), durationMs = durationMs))
    }

    @Test
    fun `no card before there is a profile`() = runTest {
        whenever(profileFunction.getProfile()).thenReturn(null)

        assertThat(sut.card()).isNull()
    }

    /** The card shows what the running scene sets */
    @Test
    fun `the card of a running scene shows its values`() = runTest {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        running(
            Scene(
                id = "s1", name = "Sport", icon = "exercise", actions = listOf(
                    SceneAction.ProfileSwitch(profileName = "", percentage = 80),
                    SceneAction.TempTarget(targetMgdl = 140.0),
                    SceneAction.SmbToggle(enabled = false)
                )
            )
        )

        val card = sut.card()!!

        assertThat(card.ongoing).isFalse()
        assertThat(card.name).isEqualTo("Sport")
        assertThat(card.iconKey).isEqualTo("exercise")
        assertThat(card.base).isEqualTo(SceneValues(endsAt = now + T.mins(50).msecs(), percentage = 80, targetMgdl = 140.0, smb = false))
        assertThat(card.units).isEqualTo(GlucoseUnit.MGDL)
        assertThat(card.startTargetMgdl).isEqualTo(100.0)
        assertThat(card.disabledReason).isNull()
    }

    /** What the scene does not set shows what applies now; a target it does not set shows none */
    @Test
    fun `a value the scene does not set shows what applies now`() = runTest {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        running(Scene(id = "s1", name = "Sport", actions = listOf(SceneAction.LoopModeChange(mode = RM.Mode.OPEN_LOOP))), durationMs = 0)

        assertThat(sut.card()!!.base).isEqualTo(SceneValues(endsAt = null, percentage = 100, targetMgdl = null, smb = true))
    }

    /** With no scene running, the card starts the Ongoing scene from what the phone has now */
    @Test
    fun `with no scene running the card starts the ongoing scene`() = runTest {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        whenever(activeSceneSync.getActiveState()).thenReturn(null)
        val tempTarget = TT(timestamp = now - 1, duration = T.hours(1).msecs(), reason = TT.Reason.EATING_SOON, lowTarget = 90.0, highTarget = 90.0)
        whenever(persistenceLayer.getTemporaryTargetActiveAt(now)).thenReturn(tempTarget)

        val card = sut.card()!!

        assertThat(card.ongoing).isTrue()
        assertThat(card.name).isEqualTo("Ongoing")
        assertThat(card.iconKey).isEqualTo(Scene.ONGOING_ICON)
        assertThat(card.base).isEqualTo(SceneValues(endsAt = null, percentage = 100, targetMgdl = 90.0, smb = true))
        assertThat(card.disabledReason).isNull()
    }

    @Test
    fun `an ended scene is not running, so the card starts the ongoing scene`() = runTest {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        whenever(activeSceneSync.getActiveState())
            .thenReturn(ActiveSceneState(scene = Scene(id = "s1", name = "Sport"), activatedAt = now - T.hours(2).msecs(), durationMs = T.hours(1).msecs()))

        assertThat(sut.card()!!.ongoing).isTrue()
    }

    @Test
    fun `the ongoing scene cannot start while the pump is disconnected`() = runTest {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        whenever(activeSceneSync.getActiveState()).thenReturn(null)
        whenever(loop.runningMode()).thenReturn(RM.Mode.DISCONNECTED_PUMP)
        whenever(rh.gs(InterfacesStrings.pump_disconnected)).thenReturn("Pump disconnected")

        assertThat(sut.card()!!.disabledReason).isEqualTo("Pump disconnected")
    }

    @Test
    fun `the ongoing scene cannot start before the pump is set up`() = runTest {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        whenever(activeSceneSync.getActiveState()).thenReturn(null)
        whenever(pump.isInitialized()).thenReturn(false)
        whenever(rh.gs(CoreUiStrings.pump_not_initialized_profile_not_set)).thenReturn("Pump not set up")

        assertThat(sut.card()!!.disabledReason).isEqualTo("Pump not set up")
    }

    /** A running scene is changed, not started: the state of the pump does not stop the card */
    @Test
    fun `the card of a running scene has no reason while the pump is disconnected`() = runTest {
        whenever(profileFunction.getProfile()).thenReturn(profile)
        running(Scene(id = "s1", name = "Sport", actions = listOf(SceneAction.SmbToggle(enabled = false))))
        whenever(loop.runningMode()).thenReturn(RM.Mode.DISCONNECTED_PUMP)

        assertThat(sut.card()!!.disabledReason).isNull()
    }
}
