package app.aaps.implementation.scenes

import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneAction
import app.aaps.core.data.model.SceneLifecycle
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * The SMB switch in force: a running scene that sets SMB decides, on or off, and the "Enable SMB" checkbox
 * otherwise. The scene never writes the checkbox.
 */
class SmbSwitchImplTest {

    private val now = T.hours(1000).msecs()

    private fun scene(vararg actions: SceneAction, lifecycle: SceneLifecycle = SceneLifecycle.ACTIVE, durationMs: Long = T.mins(60).msecs()) =
        ActiveSceneState(
            scene = Scene(id = "s1", name = "Sport", actions = actions.toList()),
            activatedAt = now - T.mins(10).msecs(),
            durationMs = durationMs,
            lifecycle = lifecycle
        )

    @Test fun `with no scene the checkbox decides`() {
        assertThat(smbSwitchState(null, checkbox = true, now)).isEqualTo(SmbSwitch.State(isOn = true, sceneName = null))
        assertThat(smbSwitchState(null, checkbox = false, now)).isEqualTo(SmbSwitch.State(isOn = false, sceneName = null))
    }

    @Test fun `a running scene can turn SMB off`() {
        assertThat(smbSwitchState(scene(SceneAction.SmbToggle(enabled = false)), checkbox = true, now))
            .isEqualTo(SmbSwitch.State(isOn = false, sceneName = "Sport"))
    }

    @Test fun `a running scene can turn SMB on when the checkbox is off`() {
        assertThat(smbSwitchState(scene(SceneAction.SmbToggle(enabled = true)), checkbox = false, now))
            .isEqualTo(SmbSwitch.State(isOn = true, sceneName = "Sport"))
    }

    @Test fun `a scene that does not set SMB leaves it to the checkbox`() {
        assertThat(smbSwitchState(scene(SceneAction.LoopModeChange(RM.Mode.CLOSED_LOOP)), checkbox = true, now))
            .isEqualTo(SmbSwitch.State(isOn = true, sceneName = null))
    }

    @Test fun `an ended scene does not decide any more`() {
        assertThat(smbSwitchState(scene(SceneAction.SmbToggle(enabled = false), lifecycle = SceneLifecycle.EXPIRED), checkbox = true, now))
            .isEqualTo(SmbSwitch.State(isOn = true, sceneName = null))
    }

    /** The master marks the end a moment later: until then the scene must not keep SMB off. */
    @Test fun `a scene whose time is over does not decide, even before it is marked ended`() {
        assertThat(smbSwitchState(scene(SceneAction.SmbToggle(enabled = false), durationMs = T.mins(5).msecs()), checkbox = true, now))
            .isEqualTo(SmbSwitch.State(isOn = true, sceneName = null))
    }

    @Test fun `a scene with no end decides until it is ended`() {
        assertThat(smbSwitchState(scene(SceneAction.SmbToggle(enabled = false), durationMs = 0), checkbox = true, now))
            .isEqualTo(SmbSwitch.State(isOn = false, sceneName = "Sport"))
    }

    @Test fun `the switch reads the running scene and the checkbox`() {
        val preferences = mock<Preferences>()
        whenever(preferences.get(BooleanKey.ApsUseSmb)).thenReturn(true)
        val activeScene = mock<ActiveSceneSync>()
        whenever(activeScene.getActiveState()).thenReturn(scene(SceneAction.SmbToggle(enabled = false)))
        val dateUtil = mock<DateUtil>()
        whenever(dateUtil.now()).thenReturn(now)

        assertThat(SmbSwitchImpl(preferences, activeScene, dateUtil).inForce()).isEqualTo(SmbSwitch.State(isOn = false, sceneName = "Sport"))
    }
}
